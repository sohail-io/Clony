package com.clony

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.clony.signalcheck.fixture.BatteryFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.core.env.BEnvironment
import java.io.IOException

@Composable
internal fun SignalCheckSimulationSettings(packageName: String, userId: Int) {
    key(packageName, userId) {
        val directory = remember { BEnvironment.getVirtualRoot() }
        var saved by remember { mutableStateOf<BatteryFixture?>(null) }
        var ready by remember { mutableStateOf(false) }
        var open by rememberSaveable { mutableStateOf(false) }
        var saving by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        LaunchedEffect(directory) {
            try { saved = withContext(Dispatchers.IO) { BatteryFixture.read(directory) } }
            catch (_: IOException) { error = "Could not read the saved simulation." }
            ready = true
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("Battery & thermal simulation", style = MaterialTheme.typography.titleMedium)
                Text(saved?.let { "${it.percent}% · ${it.batteryCelsius} °C · ${it.throttling}" }
                    ?: if (ready) "Off" else "Loading…")
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                TextButton(enabled = ready, onClick = { open = true }) { Text("Edit simulation") }
            }
        }
        if (open && ready) {
            var fluctuate by rememberSaveable { mutableStateOf(saved?.fluctuate == true) }
            var enabled by rememberSaveable { mutableStateOf(saved != null) }
            var level by rememberSaveable { mutableStateOf((saved?.percent ?: 75).toString()) }
            var battery by rememberSaveable { mutableStateOf((saved?.batteryCelsius ?: 30.0).toString()) }
            var counter by rememberSaveable { mutableStateOf((saved?.chargeMicroAh ?: 3000000).toString()) }
            var sensor by rememberSaveable { mutableStateOf((saved?.sensorCelsius ?: 35.0).toString()) }
            var charge by rememberSaveable { mutableStateOf(saved?.charging ?: BatteryFixture.Charge.DISCHARGING) }
            var thermal by rememberSaveable { mutableStateOf(saved?.throttling ?: BatteryFixture.Thermal.NONE) }
            val fixture = runCatching { BatteryFixture(level.toInt(), battery.toDouble(), counter.toInt(),
                charge, sensor.toDouble(), thermal, fluctuate) }.getOrNull()
            AlertDialog(onDismissRequest = { if (!saving) open = false }, title = { Text("Battery & thermal simulation") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Enable shared battery profile", Modifier.weight(1f))
                            Switch(checked = enabled, onCheckedChange = { enabled = it })
                        }
                        if (enabled) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Fluctuate while open", Modifier.weight(1f))
                                Switch(checked = fluctuate, onCheckedChange = { fluctuate = it })
                            }
                            if (fluctuate) Text("In supported apps, battery level and temperature vary every 10 seconds, staying within 2 percentage points and 2 °C of the shared values.", style = MaterialTheme.typography.bodySmall)
                            SimulationField("Battery level (%)", level) { level = it }
                            SimulationField("Battery temperature (°C)", battery) { battery = it }
                            SimulationField("Charge counter (µAh)", counter) { counter = it }
                            SimulationSelection("Charging state", charge, BatteryFixture.Charge.values()) { charge = it }
                            SimulationField("Thermal sensor (°C)", sensor) { sensor = it }
                            SimulationSelection("Thermal throttling", thermal, BatteryFixture.Thermal.values()) { thermal = it }
                            if (fixture == null) Text("Enter a level from 0 to 100, a nonnegative whole charge counter, and valid temperatures in °C.")
                        }
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
                confirmButton = { TextButton(enabled = !saving && (!enabled || fixture != null), onClick = {
                    val next = if (enabled) fixture else null
                    saving = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { BatteryFixture.save(directory, next) }
                            saved = next
                            error = null
                            open = false
                        } catch (_: IOException) { error = "Could not save the shared battery profile." }
                        finally { saving = false }
                    }
                }) { Text("Save") } },
                dismissButton = { TextButton(enabled = !saving, onClick = { open = false }) { Text("Cancel") } })
        }
    }
}

@Composable
private fun SimulationField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true)
}

@Composable
private fun <T : Enum<T>> SimulationSelection(label: String, selected: T, values: Array<T>, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text("$label: ${selected.name.lowercase()}") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            values.forEach { option -> DropdownMenuItem(text = { Text(option.name.lowercase()) },
                onClick = { onSelect(option); expanded = false }) }
        }
    }
}

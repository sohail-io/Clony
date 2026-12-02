package com.clony

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

@Composable
internal fun MockGpsControl(region: SimRegionLocation?, activeGps: String = "", onSave: (String) -> Unit = {}) {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    val saved = TestCoordinates.fromSetting(activeGps, region)
    val automaticEnabled = activeGps.isNotBlank() && !activeGps.equals("off", ignoreCase = true)
    var latitude by rememberSaveable(region, activeGps) { mutableStateOf((saved?.latitude ?: region?.latitude)?.toString().orEmpty()) }
    var longitude by rememberSaveable(region, activeGps) { mutableStateOf((saved?.longitude ?: region?.longitude)?.toString().orEmpty()) }
    DetailActionCard("Mock GPS", MockGpsService.status.ifEmpty {
        if (automaticEnabled) "This copy returns its configured coordinates to location requests."
        else "Configure the location returned to this copy."
    },
        if (MockGpsService.active) "Manage" else "Open", onClick = { open = true })
    if (!open) return
    val point = TestCoordinates.parse(latitude, longitude)
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Mock GPS") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Saved coordinates are returned inside this copy. The 2-minute test below publishes a device-wide location and requires Clony to be selected in Android Developer options.")
                if (region != null) Text("SIM region preset · ${region.city} (GeoNames)")
                OutlinedTextField(latitude, { latitude = it }, singleLine = true,
                    label = { Text("Latitude (−90 to 90)") })
                OutlinedTextField(longitude, { longitude = it }, singleLine = true,
                    label = { Text("Longitude (−180 to 180)") })
                TextButton(enabled = point != null, onClick = {
                    point?.let { onSave(it.settingFor(region)) }
                    open = false
                }) { Text("Use in this copy") }
                if (automaticEnabled || region != null) TextButton(onClick = {
                    onSave("off")
                    open = false
                }) { Text("Turn off mock GPS for this copy") }
                if (MockGpsService.status.isNotEmpty()) Text(MockGpsService.status)
                if (MockGpsService.active) TextButton(onClick = { MockGpsService.stop(context) }) { Text("Stop test") }
            }
        },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Close") } },
        confirmButton = {
            TextButton(enabled = point != null && !MockGpsService.active, onClick = {
                point?.let { MockGpsService.start(context, it) }
            }) { Text("Start 2-minute test") }
        }
    )
}

package com.clony

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.clony.ui.theme.ClonyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private const val SAMPLE_MS = 15_000L
private const val MAX_SAMPLES = 120
private const val UNKNOWN = "Unavailable"

private fun temperature(value: Double) = String.format(Locale.getDefault(), "%.1f °C", value)
private fun time(ms: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(ms))

private fun health(value: Int?) = when (value) {
    BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
    BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheating"
    BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
    BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Overvoltage"
    BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "Unspecified failure"
    BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
    else -> UNKNOWN
}

private fun status(value: Int?) = when (value) {
    BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
    BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
    BatteryManager.BATTERY_STATUS_FULL -> "Full"
    BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not charging"
    else -> UNKNOWN
}

private fun powerSource(value: Int?): String {
    if (value == null || value < 0) return UNKNOWN
    if (value == 0) return "Battery"
    return buildList {
        if (value and BatteryManager.BATTERY_PLUGGED_AC != 0) add("AC")
        if (value and BatteryManager.BATTERY_PLUGGED_USB != 0) add("USB")
        if (value and BatteryManager.BATTERY_PLUGGED_WIRELESS != 0) add("Wireless")
        if (value and BatteryManager.BATTERY_PLUGGED_DOCK != 0) add("Dock")
    }.joinToString(" + ").ifEmpty { UNKNOWN }
}

private data class Zone(val name: String, val celsius: Double)
private data class Zones(val readings: List<Zone>, val total: Int)
private fun firstLine(file: File): String? = try {
    file.bufferedReader().use { it.readLine()?.trim() }
} catch (_: IOException) { null } catch (_: SecurityException) { null }

private fun readZones(): Zones {
    val root = File("/sys/class/thermal")
    val dirs = try { root.listFiles() } catch (_: SecurityException) { null }
    val zoneDirs = dirs.orEmpty().mapNotNull { dir ->
        dir.name.removePrefix("thermal_zone").takeIf { dir.name.startsWith("thermal_zone") }
            ?.toIntOrNull()?.let { it to dir }
    }.sortedBy { it.first }
    val values = zoneDirs.mapNotNull { (_, dir) ->
        val milli = firstLine(File(dir, "temp"))?.toLongOrNull() ?: return@mapNotNull null
        if (milli < -273150) return@mapNotNull null
        val type = firstLine(File(dir, "type"))
        Zone(if (type.isNullOrBlank()) dir.name else "${dir.name} · $type", milli / 1000.0)
    }
    return Zones(values, zoneDirs.size)
}

private fun thermalState(context: Context): String {
    if (Build.VERSION.SDK_INT < 29) return "Requires Android 10 or newer"
    val pm = context.getSystemService(PowerManager::class.java) ?: return UNKNOWN
    return when (pm.currentThermalStatus) {
        PowerManager.THERMAL_STATUS_NONE -> "None reported"
        PowerManager.THERMAL_STATUS_LIGHT -> "Light"
        PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
        else -> UNKNOWN
    }
}

private data class Snapshot(val updated: Long, val level: String, val status: String, val temp: String,
    val voltage: String, val health: String, val power: String, val zones: Zones, val thermal: String,
    val history: List<String>)

private fun readSnapshot(context: Context): Snapshot {
    val now = System.currentTimeMillis()
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    fun extra(key: String) = battery?.takeIf { it.hasExtra(key) }?.getIntExtra(key, 0)
    val rawLevel = extra(BatteryManager.EXTRA_LEVEL)
    val scale = extra(BatteryManager.EXTRA_SCALE)
    val level = if (scale != null && scale > 0 && rawLevel != null && rawLevel in 0..scale)
        "${rawLevel * 100L / scale}%" else UNKNOWN
    val temp = extra(BatteryManager.EXTRA_TEMPERATURE)
    val healthCode = extra(BatteryManager.EXTRA_HEALTH)
    val prefs = context.getSharedPreferences("host_battery_history_v1", Context.MODE_PRIVATE)
    val stored = runCatching { JSONArray(prefs.getString("samples", "[]")) }.getOrElse { JSONArray() }
    val rows = (0 until stored.length()).mapNotNull { stored.optJSONArray(it) }.toMutableList()
    val previous = rows.lastOrNull()?.optLong(0) ?: 0
    if ((temp != null || healthCode != null) && (now < previous || now - previous >= SAMPLE_MS)) {
        rows.add(JSONArray().put(now).put(temp ?: org.json.JSONObject.NULL).put(healthCode ?: org.json.JSONObject.NULL))
        if (rows.size > MAX_SAMPLES) rows.removeAt(0)
        prefs.edit().putString("samples", JSONArray(rows).toString()).apply()
    }
    val samples = rows.asReversed().map { row ->
        val t = if (row.isNull(1)) UNKNOWN else temperature(row.getInt(1) / 10.0)
        "${time(row.getLong(0))}   ·   $t   ·   ${health(if (row.isNull(2)) null else row.optInt(2))}"
    }
    return Snapshot(now, level, status(extra(BatteryManager.EXTRA_STATUS)), temp?.let { temperature(it / 10.0) } ?: UNKNOWN,
        extra(BatteryManager.EXTRA_VOLTAGE)?.takeIf { it > 0 }?.let { "$it mV" } ?: UNKNOWN,
        health(healthCode), powerSource(extra(BatteryManager.EXTRA_PLUGGED)), readZones(), thermalState(context), samples)
}

class BatteryDiagnosticsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ClonyTheme {
                var sample by remember { mutableStateOf<Snapshot?>(null) }
                LaunchedEffect(Unit) {
                    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (true) {
                            sample = withContext(Dispatchers.IO) { readSnapshot(applicationContext) }
                            delay(SAMPLE_MS)
                        }
                    }
                }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.safeDrawingPadding()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { finish() }) { Text("Back") }
                            Text("Battery & thermal", style = MaterialTheme.typography.titleLarge)
                        }
                        val data = sample
                        if (data == null) Text("Reading phone sensors…", Modifier.padding(16.dp))
                        else DiagnosticsReadings(data)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticsReadings(s: Snapshot) {
    var allZones by rememberSaveable { mutableStateOf(false) }
    var allHistory by rememberSaveable { mutableStateOf(false) }
    LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Phone readings · ${time(s.updated)}", style = MaterialTheme.typography.bodySmall) }
        item { ReadingsCard("Battery status") { Text("${s.level} · ${s.status}\nTemperature: ${s.temp}\nVoltage: ${s.voltage}\nHealth: ${s.health}") } }
        item { ReadingsCard("Thermal zones") {
            if (s.zones.readings.isEmpty()) Text("Android exposed no readable thermal zone temperatures to Clony.")
            else {
                Text("${s.zones.readings.size} of ${s.zones.total} zones readable")
                val zones = if (allZones) s.zones.readings else s.zones.readings.take(2)
                zones.forEach { Text("${it.name}: ${temperature(it.celsius)}") }
                if (s.zones.readings.size > 2) TextButton(onClick = { allZones = !allZones }) {
                    Text(if (allZones) "Show fewer zones" else "Show all zones")
                }
            }
        } }
        item { ReadingsCard("Battery health & temperature history") {
            Text("Clony keeps the last $MAX_SAMPLES samples, taken every 15 seconds while this screen is open.", style = MaterialTheme.typography.bodySmall)
            if (s.history.isEmpty()) Text("No samples yet.")
            val history = if (allHistory) s.history else s.history.take(2)
            history.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            if (s.history.size > 2) TextButton(onClick = { allHistory = !allHistory }) {
                Text(if (allHistory) "Show fewer samples" else "Show all ${s.history.size} samples")
            }
        } }
        item { ReadingsCard("Power source & charging") { Text("Power source: ${s.power}\nStatus: ${s.status}\nLevel: ${s.level}\nBattery health: ${s.health}") } }
        item { ReadingsCard("Thermal throttling") { Text("Android thermal status: ${s.thermal}") } }
    }
}

@Composable
private fun ReadingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

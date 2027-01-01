package com.clony

import android.content.Context
import android.location.Geocoder
import android.os.Build
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.core.CloneBuildPropsStore
import top.niunaijun.blackbox.core.CloneDeviceModelStore
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore
import top.niunaijun.blackbox.fake.service.VirtualDeviceIdentity

@Composable
internal fun CloneInfoRows(pkg: String, userId: Int, busy: Boolean) {
    val context = LocalContext.current.applicationContext
    val rows by produceState<List<Pair<String, Color>>>(emptyList(), pkg, userId, busy) {
        if (busy) return@produceState
        val settings = withContext(Dispatchers.IO) {
            CloneNetworkIdentityStore.read(context, pkg, userId)
        }
        val sim = when {
            settings.simulateSimProfile -> country(settings.simCountryIso)
            settings.matchProxyRegion -> country(settings.proxyCountryIso)
            else -> "Off"
        }
        val carrier = settings.simulateSimProfile && settings.simCountryIso.matches(Regex("[a-zA-Z]{2}")) &&
            settings.simCarrierName.isNotBlank() && settings.simOperatorCode.matches(Regex("[0-9]{5,6}"))
        val details = withContext(Dispatchers.IO) {
            val props = CloneBuildProps.fromValues(CloneBuildPropsStore.read(context, pkg, userId))
            val model = props.model.ifBlank { CloneDeviceModelStore.read(context, pkg, userId).orEmpty() }
                .ifBlank { Build.MODEL }.trim()
            val phone = cloneBuildProfiles.firstOrNull { it.props.model.equals(model, ignoreCase = true) }
                ?.props?.deviceName?.takeIf { it.isNotBlank() }
                ?: props.deviceName.trim().ifBlank { model }
            val imei = if (settings.changeTelephonyIds || carrier) {
                VirtualDeviceIdentity.getTelephonyId(context, pkg, userId, "imei") ?: "Unavailable"
            } else "Hidden"
            listOf(
                "SIM region: $sim" to Color(0xFFC084FC),
                "Phone: $phone" to Color(0xFFFF8AC5),
                "IMEI: $imei" to Color.Yellow
            )
        }
        val lime = Color(0xFFBFFF00)
        value = details + ("Mock GPS: …" to lime)
        val gps = withContext(Dispatchers.IO) {
            gpsCountry(context, settings.activeGps, settings.simCountryIso.trim().lowercase(Locale.ROOT))
        }
        value = details + ("Mock GPS: $gps" to lime)
    }
    rows.forEach { (row, color) ->
        BasicText(
            text = row,
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall.copy(
                color = color,
                textAlign = TextAlign.Center
            ),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(9.sp, 12.sp, 0.5.sp)
        )
    }
}

private fun country(iso: String) = Locale.Builder().setRegion(
    iso.takeIf { it.matches(Regex("[a-zA-Z]{2}")) } ?: ""
).build().getDisplayCountry(Locale.ENGLISH).ifBlank { "Unknown" }

@Suppress("DEPRECATION")
private fun gpsCountry(context: Context, setting: String, iso: String): String {
    if (setting.isBlank() || setting.equals("off", true)) return "Off"
    val point = TestCoordinates.fromSetting(setting, simRegionLocations[iso]) ?: return "Unknown"
    simRegionLocations.entries.firstOrNull { (_, preset) ->
        point.latitude == preset.latitude && point.longitude == preset.longitude
    }?.let { return country(it.key) }
    return runCatching {
        Geocoder(context, Locale.ENGLISH).getFromLocation(point.latitude, point.longitude, 1)
            ?.firstOrNull()?.countryName
    }.getOrNull() ?: "Unknown"
}

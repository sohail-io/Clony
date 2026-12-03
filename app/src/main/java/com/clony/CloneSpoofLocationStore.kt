package com.clony

import android.content.Context
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore
import top.niunaijun.blackbox.entity.location.BLocation
import top.niunaijun.blackbox.fake.frameworks.BLocationManager
import java.util.Locale

/** Stores the location coordinates served by each virtual clone. */
internal data class CloneSpoofLocationSettings(
    val enabled: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null
) {
    val hasValidCoordinates: Boolean
        get() = latitude?.isFinite() == true && longitude?.isFinite() == true &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0

    fun normalized(): CloneSpoofLocationSettings {
        val validLatitude = latitude?.takeIf { it.isFinite() && it in -90.0..90.0 }
        val validLongitude = longitude?.takeIf { it.isFinite() && it in -180.0..180.0 }
        return if (validLatitude == null || validLongitude == null) {
            copy(latitude = null, longitude = null)
        } else {
            copy(latitude = validLatitude, longitude = validLongitude)
        }
    }
}

internal object CloneSpoofLocationStore {
    private const val PREFERENCES = "clone_spoof_location_v1"
    private const val KEY_PREFIX = "spoof_location:"

    fun read(context: Context, packageName: String, userId: Int): CloneSpoofLocationSettings {
        if (!isValid(packageName) || userId < 0) return CloneSpoofLocationSettings()
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val key = cloneKey(packageName, userId)
        if (!preferences.contains("$key:enabled")) return CloneSpoofLocationSettings()
        return read(context, key)
    }

    fun write(
        context: Context,
        packageName: String,
        userId: Int,
        settings: CloneSpoofLocationSettings
    ): Boolean {
        if (!isValid(packageName) || userId < 0) return false
        return write(context, cloneKey(packageName, userId), packageName, settings)
    }

    fun delete(context: Context, packageName: String, userId: Int): Boolean {
        if (!isValid(packageName) || userId < 0) return false
        val key = cloneKey(packageName, userId)
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .remove("$key:enabled")
            .remove("$key:latitude")
            .remove("$key:longitude")
            .commit()
    }

    fun resolveForIdentity(
        identity: CloneNetworkIdentityStore.Options,
        previous: CloneSpoofLocationSettings = CloneSpoofLocationSettings()
    ): CloneSpoofLocationSettings {
        val activeGps = identity.activeGps.trim()
        if (activeGps.equals("off", ignoreCase = true)) return CloneSpoofLocationSettings()

        val simRegion = simRegionLocations[identity.simCountryIso.trim().lowercase(Locale.ROOT)]
        val proxyRegion = simRegionLocations[identity.proxyCountryIso.trim().lowercase(Locale.ROOT)]
        val explicitRegion = simRegion ?: proxyRegion
        if (activeGps.isNotEmpty()) {
            val point = TestCoordinates.fromSetting(activeGps, explicitRegion)
                ?: return CloneSpoofLocationSettings(enabled = true)
            return CloneSpoofLocationSettings(enabled = true, latitude = point.latitude, longitude = point.longitude)
        }

        previous.normalized().takeIf { it.enabled }?.let { return it }

        val region = when {
            identity.matchProxyRegion -> proxyRegion
            identity.simulateSimProfile -> simRegion
            else -> null
        } ?: return CloneSpoofLocationSettings()
        return CloneSpoofLocationSettings(enabled = true, latitude = region.latitude, longitude = region.longitude)
    }

    fun apply(packageName: String, userId: Int, settings: CloneSpoofLocationSettings) {
        val normalized = settings.normalized()
        val locationManager = BLocationManager.get()
        if (normalized.enabled) {
            val location = if (normalized.hasValidCoordinates) {
                BLocation(normalized.latitude!!, normalized.longitude!!)
            } else {
                null
            }
            locationManager.setLocation(userId, packageName, location)
            locationManager.setPattern(userId, packageName, BLocationManager.OWN_MODE)
        } else {
            locationManager.setPattern(userId, packageName, BLocationManager.CLOSE_MODE)
        }
    }

    private fun read(context: Context, key: String): CloneSpoofLocationSettings {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        return CloneSpoofLocationSettings(
            enabled = preferences.getBoolean("$key:enabled", false),
            latitude = preferences.getString("$key:latitude", null)?.toDoubleOrNull(),
            longitude = preferences.getString("$key:longitude", null)?.toDoubleOrNull()
        ).normalized()
    }

    private fun write(
        context: Context,
        key: String,
        packageName: String,
        settings: CloneSpoofLocationSettings
    ): Boolean {
        if (!isValid(packageName)) return false
        val normalized = settings.normalized()
        val editor = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putBoolean("$key:enabled", normalized.enabled)
        if (normalized.hasValidCoordinates) {
            editor.putString("$key:latitude", normalized.latitude.toString())
            editor.putString("$key:longitude", normalized.longitude.toString())
        } else {
            editor.remove("$key:latitude")
            editor.remove("$key:longitude")
        }
        return editor.commit()
    }

    private fun cloneKey(packageName: String, userId: Int) = "${KEY_PREFIX}clone:$packageName:$userId"
    private fun isValid(packageName: String) = packageName.matches(Regex("[A-Za-z0-9_.]+"))
}

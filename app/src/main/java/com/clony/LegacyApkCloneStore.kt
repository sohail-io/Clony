package com.clony

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject

/** Hides separately installed TikViral clones created by older app versions. */
internal object LegacyApkCloneStore {
    private const val PREFERENCES = "installable_apk_clones_v1"

    fun containsInstalledLegacyClone(context: Context, packageName: String): Boolean {
        val record = runCatching {
            JSONObject(context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                .getString("records", "{}") ?: "{}").optJSONObject(packageName)
        }.getOrNull() ?: return false
        if (record.optString("status") != "installed") return false
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)
    }
}

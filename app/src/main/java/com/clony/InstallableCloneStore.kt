package com.clony

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONObject

/** Metadata for APK copies installed by Android's package manager. */
internal object InstallableCloneStore {
    private const val PREFERENCES = "installable_apk_clones_v1"
    private const val RECORDS = "records"
    private const val LAST_RESULT = "last_result"

    data class Record(
        val clonePackage: String,
        val sourcePackage: String,
        val label: String,
        val copyNumber: Int,
        val sourceVersionCode: Long
    )

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    @Synchronized
    private fun records(context: Context) =
        JSONObject(preferences(context).getString(RECORDS, "{}") ?: "{}")

    @Synchronized
    fun countForSource(context: Context, sourcePackage: String): Int {
        val all = records(context)
        val keys = all.keys()
        var count = 0
        while (keys.hasNext()) {
            val packageName = keys.next()
            val entry = all.optJSONObject(packageName) ?: continue
            if (entry.optString("sourcePackage") == sourcePackage &&
                (entry.optString("status") == "pending" || isPackageInstalled(context, packageName))
            ) count++
        }
        return count
    }

    @Synchronized
    fun nextCopyNumber(context: Context, sourcePackage: String): Int {
        val all = records(context)
        val keys = all.keys()
        var maximum = 0
        while (keys.hasNext()) {
            val entry = all.optJSONObject(keys.next()) ?: continue
            if (entry.optString("sourcePackage") == sourcePackage) {
                maximum = maxOf(maximum, entry.optInt("copyNumber", 0))
            }
        }
        return maximum + 1
    }

    @Synchronized
    fun writePending(context: Context, record: Record): Boolean {
        val all = records(context)
        all.put(record.clonePackage, JSONObject().apply {
            put("sourcePackage", record.sourcePackage)
            put("label", record.label)
            put("copyNumber", record.copyNumber)
            put("sourceVersionCode", record.sourceVersionCode)
            put("status", "pending")
        })
        return preferences(context).edit().putString(RECORDS, all.toString()).commit()
    }

    @Synchronized
    fun markInstalled(context: Context, clonePackage: String): Boolean {
        val all = records(context)
        val entry = all.optJSONObject(clonePackage) ?: return false
        entry.put("status", "installed")
        return preferences(context).edit().putString(RECORDS, all.toString()).commit()
    }

    @Synchronized
    fun remove(context: Context, clonePackage: String): Boolean {
        val all = records(context)
        all.remove(clonePackage)
        return preferences(context).edit().putString(RECORDS, all.toString()).commit()
    }

    fun isInstallableClonePackage(context: Context, packageName: String): Boolean {
        val record = records(context).optJSONObject(packageName) ?: return false
        if (record.optString("status") != "installed") return false
        return isPackageInstalled(context, packageName)
    }

    private fun isPackageInstalled(context: Context, packageName: String): Boolean =
        runCatching {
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

    fun recordFor(context: Context, clonePackage: String): Record? {
        val entry = records(context).optJSONObject(clonePackage) ?: return null
        return Record(
            clonePackage = clonePackage,
            sourcePackage = entry.optString("sourcePackage"),
            label = entry.optString("label"),
            copyNumber = entry.optInt("copyNumber", 0),
            sourceVersionCode = entry.optLong("sourceVersionCode", 0)
        ).takeIf { it.sourcePackage.isNotBlank() }
    }

    fun saveResult(context: Context, message: String) {
        preferences(context).edit().putString(LAST_RESULT, message).apply()
    }

    fun consumeResult(context: Context): String? {
        val prefs = preferences(context)
        val message = prefs.getString(LAST_RESULT, null)
        if (message != null) prefs.edit().remove(LAST_RESULT).apply()
        return message
    }
}

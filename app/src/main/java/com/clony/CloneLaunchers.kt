package com.clony

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File

internal object CloneLaunchers {
    private fun preferences(context: Context) =
        context.getSharedPreferences("automation_launchers_v1", Context.MODE_PRIVATE)

    private fun read(context: Context): LauncherRegistry {
        val prefs = preferences(context)
        val entries = JSONObject(prefs.getString("assignments", "{}")!!)
        val assignments = linkedMapOf<String, Int>()
        entries.keys().forEach { assignments[it] = entries.getInt(it) }
        return LauncherRegistry(assignments, prefs.getInt("next_slot", 1))
    }

    private fun save(context: Context, registry: LauncherRegistry) {
        check(preferences(context).edit()
            .putString("assignments", JSONObject(registry.assignments.toMap()).toString())
            .putInt("next_slot", registry.nextSlot)
            .commit()) { "Couldn't save the launcher assignment." }
    }

    @Synchronized
    fun assign(context: Context, packageName: String, userId: Int): String? {
        val key = "$packageName:$userId"
        val registry = read(context)
        val existing = registry.assignments[key]
        val slot = registry.assign(key) ?: return null
        if (existing == null) save(context, registry)
        return LauncherRegistry.packageName(slot)
    }

    @Synchronized
    fun existing(context: Context, packageName: String, userId: Int): String? {
        ClonePackageNameStore.read(context, packageName, userId)?.let { return it }
        val slot = read(context).assignments["$packageName:$userId"] ?: return null
        return LauncherRegistry.packageName(slot)
    }

    @Synchronized
    fun remove(context: Context, packageName: String, userId: Int) {
        val registry = read(context)
        registry.remove("$packageName:$userId")
        save(context, registry)
    }

    @Synchronized
    fun resolve(context: Context, launcherPackage: String): Pair<String, Int>? {
        ClonePackageNameStore.resolve(context, launcherPackage)?.let { return it }
        val slot = LauncherRegistry.slot(launcherPackage) ?: return null
        val key = read(context).resolve(slot) ?: return null
        val split = key.lastIndexOf(':')
        if (split < 1) return null
        return key.substring(0, split) to (key.substring(split + 1).toIntOrNull() ?: return null)
    }

    fun isInstalled(context: Context, packageName: String): Boolean = runCatching {
        val packageInfo = getPackageInfo(context.packageManager, packageName)
        if (context.packageManager.checkSignatures(context.packageName, packageName) ==
            PackageManager.SIGNATURE_MATCH) return true
        val installedSigners = if (Build.VERSION.SDK_INT >= 28) {
            packageInfo.signingInfo?.apkContentsSigners.orEmpty()
        } else {
            @Suppress("DEPRECATION")
            packageInfo.signatures.orEmpty()
        }
        val generatedCert = CloneApkSigner.signingCertificate().encoded
        installedSigners.any { it.toByteArray().contentEquals(generatedCert) }
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun installIntent(activity: Activity, launcherPackage: String): Intent {
        val directory = File(activity.cacheDir, "automation-launchers").apply { mkdirs() }
        val aliasTarget = ClonePackageNameStore.resolve(activity, launcherPackage)
        val apk = if (aliasTarget != null) {
            CloneLauncherApkBuilder.build(activity, aliasTarget.first, aliasTarget.second, launcherPackage)
        } else {
            val slot = requireNotNull(LauncherRegistry.slot(launcherPackage))
            File(directory, "copy$slot.apk").also { target ->
                activity.assets.open("launchers/copy$slot.apk").use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
            }
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.launcherfiles", apk)
        return Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_RETURN_RESULT, true)
        }
    }

    fun deletePendingArtifact(context: Context, launcherPackage: String) {
        val safeName = launcherPackage.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        File(context.cacheDir, "automation-launchers/$safeName.apk").delete()
    }

    @Suppress("DEPRECATION")
    private fun getPackageInfo(packageManager: PackageManager, packageName: String): PackageInfo =
        if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(
                packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else if (Build.VERSION.SDK_INT >= 28) {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        } else {
            packageManager.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
        }
}

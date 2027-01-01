package com.clony

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.GmsCore

internal data class ClonePackageUpdate(
    val packageName: String,
    val label: String,
    val userIds: List<Int>,
    val updatedVersionCode: Long,
    val updatedVersionName: String?,
    val updatedSplitNames: List<String>
)

internal data class ClonePackageUpdateOutcome(
    val updated: Boolean = false,
    val label: String? = null,
    val copyCount: Int = 0,
    val versionName: String? = null,
    val error: String? = null
)

@Suppress("DEPRECATION")
private fun packageVersionCode(info: PackageInfo): Long =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

private fun packageSplitNames(info: PackageInfo): List<String> =
    (info.applicationInfo?.splitNames ?: info.splitNames)
        .orEmpty()
        .filterNotNull()
        .distinct()
        .sorted()

internal object ClonePackageUpdater {
    private const val TAG = "ClonyCloneUpdate"
    private const val RUNTIME_USER_ID_START = 1
    private val mutex = Mutex()

    fun findOutdatedClones(context: Context, packageFilter: String?): List<ClonePackageUpdate> {
        Log.d(TAG, "scan start packageFilter=" + packageFilter)
        val runtime = BlackBoxCore.get()
        val packageManager = context.packageManager
        val launchableHostPackages = runCatching {
            context.getSystemService(LauncherApps::class.java)
                .getActivityList(null, Process.myUserHandle())
                .map { it.applicationInfo.packageName }
                .toSet()
        }.onFailure { Log.e(TAG, "scan failed to read host launchable apps", it) }.getOrDefault(emptySet())
        val cloneUsersByPackage = runtime.getUsers().orEmpty()
            .asSequence()
            .filter {
                it.id >= RUNTIME_USER_ID_START && it.id != GmsCore.GOOGLE_RUNTIME_USER_ID
            }
            .flatMap { user ->
                runCatching { runtime.getInstalledPackages(0, user.id).orEmpty() }
                    .onFailure { Log.e(TAG, "scan failed to read virtual packages userId=" + user.id, it) }
                    .getOrDefault(emptyList())
                    .asSequence()
                    .map { it.packageName to user.id }
            }
            .groupBy({ it.first }, { it.second })

        return cloneUsersByPackage.mapNotNull { (clonedPackage, userIds) ->
            if (clonedPackage == context.packageName || clonedPackage !in launchableHostPackages ||
                (packageFilter != null && clonedPackage != packageFilter)
            ) {
                return@mapNotNull null
            }
            val installedUsers = userIds.distinct().sorted()
            val sampleUser = installedUsers.firstOrNull() ?: return@mapNotNull null
            runCatching {
                val packageFlags = PackageManager.GET_SHARED_LIBRARY_FILES
                val hostInfo = packageManager.getPackageInfo(clonedPackage, packageFlags)
                val cloneInfo = BlackBoxCore.getBPackageManager()
                    .getPackageInfo(clonedPackage, packageFlags, sampleUser)
                    ?: return@mapNotNull null
                val hostVersionCode = packageVersionCode(hostInfo)
                val cloneVersionCode = packageVersionCode(cloneInfo)
                val hostSplitNames = packageSplitNames(hostInfo)
                val cloneSplitNames = packageSplitNames(cloneInfo)
                val hostSharedLibraryApks = hostInfo.applicationInfo?.sharedLibraryFiles
                    .orEmpty()
                    .filter { it.endsWith(".apk", ignoreCase = true) }
                    .toSet()
                val cloneSharedLibraryApks = cloneInfo.applicationInfo?.sharedLibraryFiles
                    .orEmpty()
                    .toSet()
                val missingSharedLibraryApks = hostSharedLibraryApks - cloneSharedLibraryApks
                val packageVersionChanged = hostVersionCode > cloneVersionCode
                val splitSetChanged = hostSplitNames != cloneSplitNames
                val sharedLibraryMetadataMissing =
                    hostVersionCode == cloneVersionCode && missingSharedLibraryApks.isNotEmpty()
                if (!packageVersionChanged && !splitSetChanged && !sharedLibraryMetadataMissing) {
                    Log.v(TAG, "clone current package=" + clonedPackage +
                        " hostVersion=" + hostVersionCode +
                        " cloneVersion=" + cloneVersionCode +
                        " splitNames=" + cloneSplitNames +
                        " users=" + installedUsers)
                    return@mapNotNull null
                }
                Log.w(TAG, "clone outdated package=" + clonedPackage +
                    " hostVersion=" + hostVersionCode +
                    " cloneVersion=" + cloneVersionCode +
                    " hostSplitNames=" + hostSplitNames +
                    " cloneSplitNames=" + cloneSplitNames +
                    " splitSetChanged=" + splitSetChanged +
                    " users=" + installedUsers +
                    " missingSharedLibraryApks=" + missingSharedLibraryApks)
                val label = hostInfo.applicationInfo?.loadLabel(packageManager)?.toString()
                    ?.takeIf(String::isNotBlank) ?: clonedPackage
                ClonePackageUpdate(
                    packageName = clonedPackage,
                    label = label,
                    userIds = installedUsers,
                    updatedVersionCode = hostVersionCode,
                    updatedVersionName = hostInfo.versionName,
                    updatedSplitNames = hostSplitNames
                )
            }.onFailure {
                Log.e(TAG, "scan failed for cloned package=" + clonedPackage + " users=" + installedUsers, it)
            }.getOrNull()
        }
    }

    fun isLaunchableClone(context: Context, packageName: String, userId: Int): Boolean {
        if (userId < RUNTIME_USER_ID_START || userId == GmsCore.GOOGLE_RUNTIME_USER_ID ||
            packageName == context.packageName
        ) return false
        val hasHostLauncherActivity = runCatching {
            context.getSystemService(LauncherApps::class.java)
                .getActivityList(packageName, Process.myUserHandle())
                .isNotEmpty()
        }.onFailure { error ->
            Log.w(TAG, "launch validation could not query host launcher package=" + packageName, error)
        }.getOrDefault(false)
        val isInstalledInClone = runCatching {
            BlackBoxCore.get().isInstalled(packageName, userId)
        }.onFailure { error ->
            Log.w(TAG, "launch validation could not query virtual install package=" + packageName +
                " userId=" + userId, error)
        }.getOrDefault(false)
        Log.i(TAG, "launch validation package=" + packageName + " userId=" + userId +
            " hostLauncher=" + hasHostLauncherActivity + " virtualInstalled=" + isInstalledInClone)
        return hasHostLauncherActivity && isInstalledInClone
    }

    suspend fun updateIfNeeded(context: Context, packageName: String): ClonePackageUpdateOutcome =
        mutex.withLock {
            val update = withContext(Dispatchers.IO) {
                findOutdatedClones(context, packageName).firstOrNull()
            } ?: run {
                Log.d(TAG, "update not needed package=" + packageName)
                return@withLock ClonePackageUpdateOutcome()
            }

            Log.w(TAG, "update start package=" + packageName +
                " targetVersion=" + update.updatedVersionCode + " users=" + update.userIds)
            try {
                withContext(Dispatchers.IO) {
                    val runtime = BlackBoxCore.get()
                    update.userIds.forEach { userId ->
                        Log.w(TAG, "update stopping clone package=" + packageName +
                            " userId=" + userId + " reason=host_version_or_split_set_changed")
                        runtime.stopPackage(packageName, userId)
                    }

                    // The APK and split set are shared by package; each virtual user's data stays separate.
                    val result = runtime.installInstalledPackageAsUser(packageName, update.userIds.first())
                        ?: error("The virtual package service did not return an update result.")
                    if (!result.success) {
                        error(result.msg?.takeIf(String::isNotBlank) ?: "The runtime rejected the updated APK.")
                    }
                    Log.i(TAG, "update install returned success package=" + packageName +
                        " userId=" + update.userIds.first() + " message=" + result.msg)

                    val installedInfo = BlackBoxCore.getBPackageManager()
                        .getPackageInfo(packageName, 0, update.userIds.first())
                    val installedVersion = installedInfo?.let(::packageVersionCode)
                    Log.i(TAG, "update verify package=" + packageName +
                        " expectedVersion=" + update.updatedVersionCode + " actualVersion=" + installedVersion +
                        " expectedSplits=" + update.updatedSplitNames +
                        " actualSplits=" + installedInfo?.let(::packageSplitNames))
                    if (installedVersion != update.updatedVersionCode) {
                        error("The runtime still reports version $installedVersion after the update.")
                    }
                    val installedSplits = installedInfo?.let(::packageSplitNames).orEmpty()
                    if (installedSplits != update.updatedSplitNames) {
                        error("The runtime still reports split APKs $installedSplits after the update; expected ${update.updatedSplitNames}.")
                    }
                }
                ClonePackageUpdateOutcome(
                    updated = true,
                    label = update.label,
                    copyCount = update.userIds.size,
                    versionName = update.updatedVersionName
                )
            } catch (error: Throwable) {
                Log.e(TAG, "update failed package=" + packageName +
                    " targetVersion=" + update.updatedVersionCode + " users=" + update.userIds, error)
                ClonePackageUpdateOutcome(
                    error = error.message?.takeIf(String::isNotBlank)
                        ?: "the runtime rejected the update."
                )
            }
        }
}

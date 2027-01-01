package com.clony

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.niunaijun.blackbox.BlackBoxCore
import top.niunaijun.blackbox.core.NativeCore
import top.niunaijun.blackbox.core.network.CloneProxyStore

private const val SHORTCUT_TRACE_TAG = "ClonyTrace"
private const val REQUEST_CODE_CAMERA_PERMISSION = 1003
private const val REQUEST_CODE_SMS_PERMISSION = 1004

class CloneShortcutActivity : ComponentActivity() {
    private var launchStartedAtMs = 0L
    private var removeShortcutTaskOnFinish = false
    private var isPinnedShortcutLaunch = false
    private var cloneRequestsCamera = false
    private var cloneRequestsMedia = false
    private var cloneRequestsStorageWrite = false
    private var storagePermissionRequestRequiresWrite = false
    private var cloneSmsPermissions = emptyArray<String>()
    private var googleServicesPreflightDone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        isPinnedShortcutLaunch = intent.flags and Intent.FLAG_ACTIVITY_MULTIPLE_TASK != 0
        super.onCreate(savedInstanceState)

        val packageName = intent.getStringExtra(EXTRA_CLONE_PACKAGE)
        val userId = intent.getIntExtra(EXTRA_CLONE_USER_ID, -1)
        removeShortcutTaskOnFinish = isPinnedShortcutLaunch
        launchStartedAtMs = SystemClock.elapsedRealtime()
        traceShortcut("onCreate", packageName, userId)
        if (intent.action != ACTION_OPEN_CLONE || packageName.isNullOrBlank()) {
            traceShortcut("invalid_intent_finish", packageName, userId)
            finishShortcutActivity()
            return
        }

        lifecycleScope.launch {
            try {
                val isValidClone = withContext(Dispatchers.IO) {
                    ClonePackageUpdater.isLaunchableClone(this@CloneShortcutActivity, packageName, userId)
                }
                traceShortcut("validation_result valid=" + isValidClone, packageName, userId)
                if (!isValidClone) {
                    toast("This copy is no longer available.")
                    finishShortcutActivity()
                    return@launch
                }

                // Check before permission prompts, service installation or worker startup.
                val proxyError = withContext(Dispatchers.IO) {
                    val config = CloneProxyStore.read(applicationContext, packageName, userId)
                    if (config.type == 0) 0 else NativeCore.cloneProxySupportError()
                }
                if (proxyError != 0) {
                    traceShortcut("launch_result launched=false reason=proxy_unsupported native_error=$proxyError", packageName, userId)
                    toast("This copy requires a proxy. This build can't route it, so the copy stayed closed.")
                    finishShortcutActivity()
                    return@launch
                }

                // TikTok asks Google Play services to read the verification SMS. Make
                // sure that virtual GMS is installed before collecting its declared
                // permissions, then request the host permissions with this visible
                // activity instead of leaving GMS to show its Settings-only warning.
                val tikTokSmsFlow = packageName == "com.zhiliaoapp.musically" ||
                    packageName == "com.ss.android.ugc.trill"
                if (tikTokSmsFlow) {
                    val googleServices = withContext(Dispatchers.IO) {
                        runCatching {
                            BlackBoxCore.get().installGoogleSignInServices(userId, packageName)
                        }
                            .getOrNull()
                    }
                    googleServicesPreflightDone = googleServices?.success == true
                    if (googleServices != null) {
                        traceShortcut(
                            "google_services_permission_preflight success=${googleServices.success} " +
                                "message=${googleServices.msg}",
                            packageName,
                            userId
                        )
                        if (!googleServices.success) {
                            Log.w(
                                SHORTCUT_TRACE_TAG,
                                "Google services permission preflight unavailable package=$packageName " +
                                    "userId=$userId reason=${googleServices.msg}"
                            )
                        }
                    } else {
                        Log.w(
                            SHORTCUT_TRACE_TAG,
                            "Google services permission preflight failed package=$packageName userId=$userId"
                        )
                    }
                }

                val requestedPermissions = withContext(Dispatchers.IO) {
                    val packageManager = BlackBoxCore.getBPackageManager()
                    val clonePermissions: List<String> = packageManager
                        .getPackageInfo(packageName, PackageManager.GET_PERMISSIONS, userId)
                        ?.requestedPermissions?.toList().orEmpty()
                    val googleSmsPermissions: List<String> = if (tikTokSmsFlow) {
                        packageManager
                            .getPackageInfo(
                                "com.google.android.gms",
                                PackageManager.GET_PERMISSIONS,
                                userId
                            )
                            ?.requestedPermissions?.toList().orEmpty()
                            .filter { permission ->
                                permission == Manifest.permission.READ_SMS ||
                                    permission == Manifest.permission.RECEIVE_SMS
                            }
                    } else {
                        emptyList()
                    }
                    clonePermissions + googleSmsPermissions
                }
                cloneRequestsCamera = requestedPermissions.contains(Manifest.permission.CAMERA)
                cloneSmsPermissions = requestedPermissions.filter { permission ->
                    permission == Manifest.permission.READ_SMS ||
                        permission == Manifest.permission.RECEIVE_SMS ||
                        permission == Manifest.permission.SEND_SMS
                }.toTypedArray()
                cloneRequestsMedia = requestedPermissions.any { permission ->
                    permission == Manifest.permission.READ_EXTERNAL_STORAGE ||
                        permission == Manifest.permission.READ_MEDIA_IMAGES ||
                        permission == Manifest.permission.READ_MEDIA_VIDEO ||
                        permission == Manifest.permission.READ_MEDIA_AUDIO ||
                        permission == "android.permission.READ_MEDIA_VISUAL_USER_SELECTED"
                }
                val requestsVideoMedia = requestedPermissions.any { permission ->
                    permission == Manifest.permission.READ_EXTERNAL_STORAGE ||
                        permission == Manifest.permission.READ_MEDIA_VIDEO
                }
                // Some modern camera apps omit WRITE_EXTERNAL_STORAGE from their
                // virtual package metadata. The host still runs at API 28, so
                // camera apps that can read video need the host's legacy write
                // grant when they create a recording in shared storage.
                cloneRequestsStorageWrite = requestedPermissions.contains(Manifest.permission.WRITE_EXTERNAL_STORAGE) ||
                    (cloneRequestsCamera && requestsVideoMedia)
                traceShortcut(
                    "permission_preflight media=$cloneRequestsMedia storageWrite=$cloneRequestsStorageWrite",
                    packageName,
                    userId
                )
                requestStoragePermissionOrContinue(packageName, userId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.e(SHORTCUT_TRACE_TAG, "shortcut stage=permission_preflight_failed package=" +
                    packageName + " userId=" + userId, error)
                toast(error.message?.takeIf(String::isNotBlank) ?: "TikViral couldn't open this copy.")
                finishShortcutActivity()
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val packageName = intent.getStringExtra(EXTRA_CLONE_PACKAGE)
        val userId = intent.getIntExtra(EXTRA_CLONE_USER_ID, -1)

        if (requestCode == REQUEST_CODE_CAMERA_PERMISSION) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
            traceShortcut("camera_permission_result granted=" + granted, packageName, userId)
            if (!granted) {
                toast("Camera access is off; camera features may not work in this copy.")
            }
            if (!packageName.isNullOrBlank() && userId >= 1) {
                startCloneLaunch(packageName, userId)
            } else {
                finishShortcutActivity()
            }
            return
        }

        if (requestCode == REQUEST_CODE_SMS_PERMISSION) {
            val denied = cloneSmsPermissions.any { permission ->
                ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED
            }
            traceShortcut("sms_permission_result granted=" + !denied, packageName, userId)
            if (denied) {
                toast("SMS access is off; SMS features may not work in this copy.")
            }
            if (!packageName.isNullOrBlank() && userId >= 1) {
                requestCameraPermissionOrLaunch(packageName, userId)
            } else {
                finishShortcutActivity()
            }
            return
        }

        if (requestCode != BlackBoxCore.getStoragePermissionRequestCode()) return
        val granted = BlackBoxCore.get().hasStoragePermission(cloneRequestsStorageWrite)
        traceShortcut("storage_permission_result granted=" + granted, packageName, userId)
        if (!granted) {
            val writeDenied = storagePermissionRequestRequiresWrite &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                    PackageManager.PERMISSION_GRANTED
            val message = if (writeDenied) {
                "Storage write access is off; camera recording may not work in this copy."
            } else {
                "Media access is off; uploads may not show your photos or videos."
            }
            toast(message)
        }
        storagePermissionRequestRequiresWrite = false
        if (!packageName.isNullOrBlank() && userId >= 1) {
            if (granted) {
                requestStoragePermissionOrContinue(packageName, userId)
            } else {
                requestSmsPermissionOrCamera(packageName, userId)
            }
        } else {
            finishShortcutActivity()
        }
    }

    private fun requestStoragePermissionOrContinue(packageName: String, userId: Int) {
        val runtime = BlackBoxCore.get()
        if (cloneRequestsMedia && !runtime.hasStoragePermission()) {
            storagePermissionRequestRequiresWrite = false
            traceShortcut("storage_permission_request write=false", packageName, userId)
            runtime.requestStoragePermission(this, false)
            return
        }
        if (cloneRequestsStorageWrite && !runtime.hasStoragePermission(true)) {
            storagePermissionRequestRequiresWrite = true
            traceShortcut("storage_permission_request write=true", packageName, userId)
            runtime.requestStoragePermission(this, true)
            return
        }
        requestSmsPermissionOrCamera(packageName, userId)
    }

    private fun requestSmsPermissionOrCamera(packageName: String, userId: Int) {
        val missingSmsPermissions = cloneSmsPermissions.filter { permission ->
            ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED
        }
        if (missingSmsPermissions.isNotEmpty()) {
            traceShortcut("sms_permission_request", packageName, userId)
            ActivityCompat.requestPermissions(
                this,
                missingSmsPermissions.toTypedArray(),
                REQUEST_CODE_SMS_PERMISSION
            )
            return
        }
        requestCameraPermissionOrLaunch(packageName, userId)
    }

    private fun requestCameraPermissionOrLaunch(packageName: String, userId: Int) {
        val hasCameraPermission = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (cloneRequestsCamera && !hasCameraPermission) {
            traceShortcut("camera_permission_request", packageName, userId)
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.CAMERA),
                REQUEST_CODE_CAMERA_PERMISSION
            )

            return
        }
        startCloneLaunch(packageName, userId)
    }

    private fun startCloneLaunch(packageName: String, userId: Int) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val disabledLocation = CloneSpoofLocationSettings()
                    if (!CloneSpoofLocationStore.write(
                            this@CloneShortcutActivity, packageName, userId, disabledLocation
                        )
                    ) {
                        error("Couldn't reset this copy's virtual location override.")
                    }
                    CloneSpoofLocationStore.disableVirtualOverride(packageName, userId)
                }
                traceShortcut(
                    "location_mock_ready mode=device_provider coordinates_logged=false",
                    packageName,
                    userId
                )

                // Existing clones should resume immediately. Starting the app's
                // launch activity first would briefly flash its splash before
                // the existing task comes forward.
                val resumedExistingTask = withContext(Dispatchers.IO) {
                    BlackBoxCore.getBActivityManager().moveTaskToFront(packageName, userId)
                }
                traceShortcut("existing_task_foregrounded=" + resumedExistingTask, packageName, userId)
                if (resumedExistingTask) {
                    return@launch
                }

                val update = ClonePackageUpdater.updateIfNeeded(this@CloneShortcutActivity, packageName)
                traceShortcut("update_result updated=" + update.updated + " error=" + update.error, packageName, userId)
                if (update.error != null) {
                    toast("Couldn't update ${update.label ?: packageName}: ${update.error}")
                    return@launch
                }

                if (!googleServicesPreflightDone) {
                    val googleServices = withContext(Dispatchers.IO) {
                        BlackBoxCore.get().installGoogleSignInServices(userId, packageName)
                    }
                    traceShortcut(
                        "google_services_preflight success=${googleServices.success} message=${googleServices.msg}",
                        packageName,
                        userId
                    )
                    if (!googleServices.success) {
                        Log.w(
                            SHORTCUT_TRACE_TAG,
                            "Google sign-in runtime unavailable for clone; continuing app launch package=" +
                                packageName + " userId=" + userId + " reason=" + googleServices.msg
                        )
                    }
                }

                // Keep this bridge visually quiet so the clone's own launcher
                // screen (TikTok's SplashActivity for TikTok) is visible during
                // the foreground handoff below.
                val requestAccepted = withContext(Dispatchers.IO) {
                    runCatching {
                        val runtime = BlackBoxCore.get()
                        val installed = runtime.isInstalled(packageName, userId)
                        traceShortcut("installed_check installed=" + installed, packageName, userId)
                        if (!installed) return@runCatching false
                        traceShortcut("runtime_launch_call", packageName, userId)
                        val accepted = runtime.launchApkWithoutSplash(packageName, userId)
                        traceShortcut("runtime_launch_return accepted=" + accepted, packageName, userId)
                        accepted
                    }.onFailure { error ->
                        Log.e(SHORTCUT_TRACE_TAG, "shortcut stage=launch_exception package=" +
                            packageName + " userId=" + userId, error)
                    }.getOrDefault(false)
                }
                // A successful binder request does not establish that a task opened.
                if (!requestAccepted) {
                    traceShortcut("launch_result launched=false reason=request_rejected", packageName, userId)
                    toast("TikViral couldn't start this copy of $packageName.")
                } else {
                    val cloneTaskForegrounded = withContext(Dispatchers.IO) {
                        val activityManager = BlackBoxCore.getBActivityManager()
                        repeat(200) {
                            if (activityManager.moveTaskToFront(packageName, userId)) {
                                return@withContext true
                            }
                            Thread.sleep(100)
                        }
                        false
                    }
                    traceShortcut("clone_task_foregrounded=" + cloneTaskForegrounded, packageName, userId)
                    if (cloneTaskForegrounded) {
                        traceShortcut("launch_result launched=true", packageName, userId)
                    } else {
                        traceShortcut("launch_result launched=false reason=foreground_timeout", packageName, userId)
                        toast("This copy did not open in time. Check TikViral diagnostics.")
                        Log.w(SHORTCUT_TRACE_TAG, "shortcut stage=foreground_timeout package=$packageName userId=$userId")
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                traceShortcut("launch_result launched=false reason=exception", packageName, userId)
                Log.e(SHORTCUT_TRACE_TAG, "shortcut stage=exception package=" + packageName +
                    " userId=" + userId, error)
                toast(error.message?.takeIf(String::isNotBlank) ?: "TikViral couldn't open this copy.")
            } finally {
                traceShortcut("finish", packageName, userId)
                finishShortcutActivity()
                overridePendingTransition(0, 0)
            }
        }
    }

    private fun traceShortcut(stage: String, packageName: String?, userId: Int) {
        Log.i(
            SHORTCUT_TRACE_TAG,
            "shortcut stage=" + stage +
                " package=" + packageName +
                " userId=" + userId +
                " taskId=" + taskId +
                " finishing=" + isFinishing +
                " intentAction=" + intent?.action +
                " intentFlags=0x" + Integer.toHexString(intent?.flags ?: 0) +
                " launchElapsedMs=" + (if (launchStartedAtMs == 0L) -1L else SystemClock.elapsedRealtime() - launchStartedAtMs) +
                " elapsedMs=" + SystemClock.elapsedRealtime()
        )
    }

    override fun onStart() {
        super.onStart()
        traceShortcut("activity_onStart", intent.getStringExtra(EXTRA_CLONE_PACKAGE), intent.getIntExtra(EXTRA_CLONE_USER_ID, -1))
    }

    override fun onResume() {
        super.onResume()
        traceShortcut("activity_onResume", intent.getStringExtra(EXTRA_CLONE_PACKAGE), intent.getIntExtra(EXTRA_CLONE_USER_ID, -1))
    }

    override fun onPause() {
        traceShortcut("activity_onPause", intent.getStringExtra(EXTRA_CLONE_PACKAGE), intent.getIntExtra(EXTRA_CLONE_USER_ID, -1))
        super.onPause()
    }

    override fun onStop() {
        traceShortcut("activity_onStop", intent.getStringExtra(EXTRA_CLONE_PACKAGE), intent.getIntExtra(EXTRA_CLONE_USER_ID, -1))
        super.onStop()
    }

    override fun onDestroy() {
        traceShortcut("activity_onDestroy", intent.getStringExtra(EXTRA_CLONE_PACKAGE), intent.getIntExtra(EXTRA_CLONE_USER_ID, -1))
        super.onDestroy()
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun finishShortcutActivity() {
        if (removeShortcutTaskOnFinish && isTaskRoot) {
            finishAndRemoveTask()
        } else {
            finish()
        }
    }
}

internal object CloneShortcutMigration {
    fun migratePinnedShortcuts(context: Context) {
        val pinnedShortcuts = runCatching {
            ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
        }.getOrDefault(emptyList())

        val updates = pinnedShortcuts.mapNotNull { shortcut ->
            // A deleted clone's pinned shortcut remains in Android's pinned list, but is
            // disabled so the launcher can show the user that it was removed. Do not
            // migrate it: the copy-number assignment was intentionally deleted along with
            // the clone, and assigning one here would resurrect the old clone's identity.
            if (!shortcut.isEnabled) {
                return@mapNotNull null
            }
            val oldIntent = shortcut.intent ?: return@mapNotNull null
            if (oldIntent.action != ACTION_OPEN_CLONE) {
                return@mapNotNull null
            }
            val packageName = oldIntent.getStringExtra(EXTRA_CLONE_PACKAGE)
                ?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val userId = oldIntent.getIntExtra(EXTRA_CLONE_USER_ID, -1)
            if (userId < 1) return@mapNotNull null
            val cloneStillInstalled = runCatching {
                BlackBoxCore.get().isInstalled(packageName, userId)
            }.getOrDefault(false)
            if (!cloneStillInstalled) return@mapNotNull null

            val newIntent = Intent(context, CloneShortcutActivity::class.java).apply {
                action = ACTION_OPEN_CLONE
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION
                putExtra(EXTRA_CLONE_PACKAGE, packageName)
                putExtra(EXTRA_CLONE_USER_ID, userId)
            }
            val sourceLabel = runCatching {
                val sourceInfo = context.packageManager.getApplicationInfo(packageName, 0)
                context.packageManager.getApplicationLabel(sourceInfo).toString()
            }.getOrNull()?.takeIf(String::isNotBlank)
            val copyNumber = CloneCopyNameStore.assign(
                context,
                packageName,
                userId,
                ClonePackageNameStore.read(context, packageName, userId)
            )
            val previousLabel = shortcut.longLabel?.toString()?.takeIf(String::isNotBlank)
                ?: shortcut.shortLabel?.toString()?.takeIf(String::isNotBlank)
                ?: packageName
            // When the source app label can't be read, the shortcut label is the only
            // available name. It may already contain one or more copy-number suffixes
            // (for example, "TikTok 1 2"), so strip them before adding the current number.
            val fallbackLabel = previousLabel
                .replace(Regex("(?:\\s+\\d+)+$"), "")
                .takeIf(String::isNotBlank)
                ?: previousLabel
            val shortcutLabel = sourceLabel ?: fallbackLabel
            val copyShortcutLabel = "$shortcutLabel $copyNumber"
            val builder = ShortcutInfoCompat.Builder(context, shortcut.id)
                .setShortLabel(copyShortcutLabel.take(25))
                .setLongLabel(copyShortcutLabel)
                .setActivity(ComponentName(context, CloneShortcutActivity::class.java))
                .setIntent(newIntent)
            shortcut.icon?.let(builder::setIcon)
            builder.build()
        }

        if (updates.isNotEmpty()) {
            runCatching { ShortcutManagerCompat.updateShortcuts(context, updates) }
        }
    }
}

/** Remove launchable dynamic entries and revoke pinned entries for a deleted clone. */
internal object CloneShortcutCleanup {
    private const val TAG = SHORTCUT_TRACE_TAG

    fun removeForClone(context: Context, packageName: String, userId: Int) {
        val preferences = context.getSharedPreferences("clone_shortcuts", Context.MODE_PRIVATE)
        val preferenceKey = "$packageName:$userId"
        val rememberedId = preferences.getString(preferenceKey, null)
        Log.i(TAG, "shortcut_cleanup stage=begin package=$packageName userId=$userId rememberedId=$rememberedId")
        val dynamicShortcuts = runCatching {
            ShortcutManagerCompat.getShortcuts(
                context,
                ShortcutManagerCompat.FLAG_MATCH_DYNAMIC
            )
        }.onFailure { Log.e(TAG, "shortcut_cleanup stage=query_dynamic_failed package=$packageName userId=$userId", it) }
            .getOrDefault(emptyList())
        val pinnedShortcuts = runCatching {
            ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
        }.onFailure { Log.e(TAG, "shortcut_cleanup stage=query_pinned_failed package=$packageName userId=$userId", it) }
            .getOrDefault(emptyList())
        fun belongsToClone(shortcut: ShortcutInfoCompat): Boolean =
            shortcut.id == rememberedId || shortcut.intent?.let { shortcutIntent ->
                shortcutIntent.action == ACTION_OPEN_CLONE &&
                    shortcutIntent.getStringExtra(EXTRA_CLONE_PACKAGE) == packageName &&
                    shortcutIntent.getIntExtra(EXTRA_CLONE_USER_ID, -1) == userId
            } == true
        val dynamicIds = dynamicShortcuts.filter(::belongsToClone).map { it.id }.distinct()
        val pinnedIds = pinnedShortcuts.filter(::belongsToClone).map { it.id }.distinct()
        Log.i(
            TAG,
            "shortcut_cleanup stage=matched package=$packageName userId=$userId " +
                "dynamicIds=$dynamicIds pinnedIds=$pinnedIds " +
                "dynamicSnapshot=${dynamicShortcuts.filter(::belongsToClone).map(::describeShortcut)} " +
                "pinnedSnapshot=${pinnedShortcuts.filter(::belongsToClone).map(::describeShortcut)}"
        )

        if (dynamicIds.isNotEmpty()) {
            runCatching { ShortcutManagerCompat.removeDynamicShortcuts(context, dynamicIds) }
                .onSuccess { Log.i(TAG, "shortcut_cleanup stage=remove_dynamic_ok package=$packageName userId=$userId ids=$dynamicIds") }
                .onFailure { Log.e(TAG, "shortcut_cleanup stage=remove_dynamic_failed package=$packageName userId=$userId ids=$dynamicIds", it) }
        } else {
            Log.i(TAG, "shortcut_cleanup stage=no_dynamic_matches package=$packageName userId=$userId")
        }
        if (pinnedIds.isNotEmpty()) {
            // Android does not let an app silently unpin a launcher-owned shortcut.
            runCatching {
                ShortcutManagerCompat.disableShortcuts(
                    context,
                    pinnedIds,
                    "This clone was deleted. Remove this shortcut from the home screen."
                )
            }.onSuccess {
                Log.i(TAG, "shortcut_cleanup stage=disable_pinned_ok package=$packageName userId=$userId ids=$pinnedIds")
            }.onFailure {
                Log.e(TAG, "shortcut_cleanup stage=disable_pinned_failed package=$packageName userId=$userId ids=$pinnedIds", it)
            }
        } else {
            Log.i(TAG, "shortcut_cleanup stage=no_pinned_matches package=$packageName userId=$userId")
        }
        val preferencesRemoved = preferences.edit().remove(preferenceKey).commit()
        val remainingDynamic = runCatching {
            ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_DYNAMIC)
                .filter(::belongsToClone).map(::describeShortcut)
        }.onFailure { Log.e(TAG, "shortcut_cleanup stage=verify_dynamic_failed package=$packageName userId=$userId", it) }
            .getOrDefault(emptyList())
        val remainingPinned = runCatching {
            ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
                .filter(::belongsToClone).map(::describeShortcut)
        }.onFailure { Log.e(TAG, "shortcut_cleanup stage=verify_pinned_failed package=$packageName userId=$userId", it) }
            .getOrDefault(emptyList())
        Log.i(
            TAG,
            "shortcut_cleanup stage=complete package=$packageName userId=$userId preferencesRemoved=$preferencesRemoved " +
                "remainingDynamic=$remainingDynamic remainingPinned=$remainingPinned"
        )
    }

    private fun describeShortcut(shortcut: ShortcutInfoCompat): String =
        "${shortcut.id}(label=${shortcut.shortLabel},action=${shortcut.intent?.action}," +
            "package=${shortcut.intent?.getStringExtra(EXTRA_CLONE_PACKAGE)}," +
            "userId=${shortcut.intent?.getIntExtra(EXTRA_CLONE_USER_ID, -1)})"
}

class CloneShortcutMigrationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            CloneShortcutMigration.migratePinnedShortcuts(context)
        }
    }
}

class ShortcutPinResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SHORTCUT_PINNED) return
        val label = intent.getStringExtra(EXTRA_SHORTCUT_LABEL) ?: "Clone shortcut"
        Log.i(SHORTCUT_TRACE_TAG, "shortcut_pin stage=callback label=$label resultCode=$resultCode")
        Toast.makeText(context, "$label added to the home screen.", Toast.LENGTH_LONG).show()
    }
}

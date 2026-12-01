package com.clony

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log

internal const val ACTION_INSTALLABLE_CLONE_RESULT = "com.clony.action.INSTALLABLE_CLONE_RESULT"
internal const val EXTRA_INSTALLABLE_CLONE_PACKAGE = "com.clony.extra.INSTALLABLE_CLONE_PACKAGE"

class InstallableCloneInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_INSTALLABLE_CLONE_RESULT) return
        val clonePackage = intent.getStringExtra(EXTRA_INSTALLABLE_CLONE_PACKAGE) ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmation = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmation == null) {
                    InstallableCloneStore.remove(context, clonePackage)
                    InstallableCloneStore.saveResult(context, "Android couldn't open the APK install prompt.")
                } else {
                    confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(confirmation) }
                        .onFailure {
                            Log.e("InstallableClone", "Could not open system install confirmation", it)
                            InstallableCloneStore.remove(context, clonePackage)
                            InstallableCloneStore.saveResult(context, "Android couldn't open the APK install prompt.")
                        }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {
                InstallableCloneStore.markInstalled(context, clonePackage)
                val label = InstallableCloneStore.recordFor(context, clonePackage)?.label ?: clonePackage
                InstallableCloneStore.saveResult(context, "$label is installed as a separate Android app.")
            }
            else -> {
                val reason = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    ?.takeIf(String::isNotBlank)
                InstallableCloneStore.remove(context, clonePackage)
                InstallableCloneStore.saveResult(
                    context,
                    reason?.let { "Android couldn't install the APK clone: $it" }
                        ?: "Android couldn't install the APK clone."
                )
            }
        }
    }
}

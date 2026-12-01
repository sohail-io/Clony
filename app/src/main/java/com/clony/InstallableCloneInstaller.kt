package com.clony

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import java.io.FileInputStream

internal object InstallableCloneInstaller {
    fun buildAndRequestInstall(
        context: Context,
        sourcePackage: String,
        clonePackage: String,
        label: String,
        copyNumber: Int,
        sourceVersionCode: Long
    ) {
        val apks = InstallableCloneApkBuilder.build(context, sourcePackage, clonePackage, label)
        var sessionId = -1
        try {
            check(InstallableCloneStore.writePending(
                context,
                InstallableCloneStore.Record(
                    clonePackage = clonePackage,
                    sourcePackage = sourcePackage,
                    label = label,
                    copyNumber = copyNumber,
                    sourceVersionCode = sourceVersionCode
                )
            )) { "Couldn't save installable-copy details." }

            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(clonePackage)
                setAppLabel(label)
                setSize(apks.sumOf { it.file.length() })
            }
            sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                apks.forEach { apk ->
                    FileInputStream(apk.file).use { input ->
                        session.openWrite(apk.installName, 0, apk.file.length()).use { output ->
                            input.copyTo(output)
                            session.fsync(output)
                        }
                    }
                }
                val callbackIntent = Intent(context, InstallableCloneInstallReceiver::class.java).apply {
                    action = ACTION_INSTALLABLE_CLONE_RESULT
                    putExtra(EXTRA_INSTALLABLE_CLONE_PACKAGE, clonePackage)
                }
                val callback = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                )
                session.commit(callback.intentSender)
            }
        } catch (error: Throwable) {
            if (sessionId >= 0) runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
            InstallableCloneStore.remove(context, clonePackage)
            throw error
        } finally {
            InstallableCloneApkBuilder.deleteArtifacts(apks)
        }
    }
}

package com.clony

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log

/** Supplies empty SetupWizard partner configuration on emulator images without SetupWizard. */
class SetupWizardPartnerProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? = when (method) {
        "getOverlayConfig" -> Bundle()
        "isSuwDayNightEnabled" -> Bundle().apply { putBoolean(method, false) }
        else -> null
    }

    companion object {
        const val AUTHORITY = "com.google.android.setupwizard.partner"
        private const val TAG = "ClonySetupWizard"

        fun ensureFallbackRegistered(context: Context) {
            val packageManager = context.packageManager
            val existing = runCatching {
                packageManager.resolveContentProvider(AUTHORITY, 0)
            }.getOrNull()
            if (existing != null) return

            val component = android.content.ComponentName(context, SetupWizardPartnerProvider::class.java)
            runCatching {
                packageManager.setComponentEnabledSetting(
                    component,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
                val registered = packageManager.resolveContentProvider(AUTHORITY, 0)
                if (registered?.packageName == context.packageName) {
                    Log.i(TAG, "Enabled empty SetupWizard partner fallback for this device")
                } else {
                    Log.w(TAG, "SetupWizard partner fallback was not registered")
                }
            }.onFailure { error ->
                Log.w(TAG, "Could not enable SetupWizard partner fallback", error)
            }
        }
    }
}

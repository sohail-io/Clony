package com.clony

// Keep incompatible copies intact and explain the Android limitation before
// starting or resuming their task. Native installs are not affected.
internal fun cloneLaunchBlockMessage(packageName: String): String? =
    when (packageName) {
        "com.google.android.gm" ->
            "Gmail copies can't sign in here because Android restricts Google account setup. Use the Gmail app to add another account."
        "com.microsoft.office.outlook" ->
            "Outlook copies can't open on this Android build. Use the installed Outlook app; your copy's data has not been deleted."
        else -> null
    }

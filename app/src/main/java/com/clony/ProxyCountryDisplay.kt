package com.clony

import java.util.Locale

internal data class ProxyDisplayExit(val ipv4: String, val countryName: String?)

internal fun isTikTokProxyCountryPackage(packageName: String): Boolean =
    packageName == "com.ss.android.ugc.trill" || packageName == "com.zhiliaoapp.musically"

private val validCountryCodes = Locale.getISOCountries().toSet()

internal fun proxyCountryDisplayName(
    countryCode: String?,
    locale: Locale = Locale.getDefault()
): String? {
    val code = countryCode?.trim()?.uppercase(Locale.ROOT) ?: return null
    if (code !in validCountryCodes && code != "XK") return null
    return Locale.Builder().setRegion(code).build().getDisplayCountry(locale)
        .takeIf { it.isNotBlank() && it != code }
}

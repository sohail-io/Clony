package com.clony

import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class ProxyCountryDisplayTest {
    @Test fun convertsCountryCodesToCountryNames() {
        assertEquals("United States", proxyCountryDisplayName(" us ", Locale.ENGLISH))
        assertEquals("Pakistan", proxyCountryDisplayName("PK", Locale.ENGLISH))
        assertEquals("Allemagne", proxyCountryDisplayName("DE", Locale.FRENCH))
    }

    @Test fun unknownCountryIsNotGuessed() {
        listOf(null, "", "ZZ", "1A", "Japan").forEach {
            assertNull(proxyCountryDisplayName(it, Locale.ENGLISH))
        }
    }

    @Test fun onlyTikTokBasePackagesGetTheCountryLabel() {
        assertTrue(isTikTokProxyCountryPackage("com.ss.android.ugc.trill"))
        assertTrue(isTikTokProxyCountryPackage("com.zhiliaoapp.musically"))
        assertFalse(isTikTokProxyCountryPackage("com.android.chrome"))
        assertFalse(isTikTokProxyCountryPackage("com.example.tiktok"))
    }
}

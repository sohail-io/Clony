package com.clony

import org.junit.Assert.assertEquals
import org.junit.Test
import top.niunaijun.blackbox.core.network.CloneProxyConfig

class ProxyProfileAssignmentsTest {
    private fun proxy(type: Int = 1, host: String = "proxy.example", password: String = "pass") =
        CloneProxyConfig(type, host, 8080, "user", password)

    @Test fun savedIdKeepsIdenticalProfilesSeparateAndShowsEveryClone() {
        val index = indexProxyProfileAssignments(
            mapOf(1L to proxy(), 2L to proxy()),
            listOf("TikTok 1" to proxy().withProfileId(2), "TikTok 2" to proxy().withProfileId(2))
        )
        assertEquals(mapOf(2L to listOf("TikTok 1", "TikTok 2")), index.namesByProfile)
        assertEquals(emptySet<Long>(), index.ambiguousProfiles)
    }

    @Test fun legacyMatchesAlternateProtocolUsingHostPortAndCredentials() {
        val index = indexProxyProfileAssignments(
            mapOf(1L to proxy(password = "other"), 2L to proxy(host = "PROXY.EXAMPLE.")),
            listOf("TikTok 1" to proxy(type = 2).withResolvedHost("192.0.2.2"))
        )
        assertEquals(mapOf(2L to listOf("TikTok 1")), index.namesByProfile)
    }

    @Test fun legacyAmbiguityIsNotShownAsAnAssignment() {
        val index = indexProxyProfileAssignments(
            mapOf(1L to proxy(), 2L to proxy(type = 2)),
            listOf("TikTok 1" to proxy())
        )
        assertEquals(emptyMap<Long, List<String>>(), index.namesByProfile)
        assertEquals(setOf(1L, 2L), index.ambiguousProfiles)
    }

    @Test fun deletedProfileAndRemovedProxyDoNotAttachToAnotherCard() {
        val index = indexProxyProfileAssignments(
            mapOf(1L to proxy()),
            listOf("TikTok 1" to proxy().withProfileId(2), "TikTok 2" to CloneProxyConfig.parse(0, ""))
        )
        assertEquals(emptyMap<Long, List<String>>(), index.namesByProfile)
    }

    @Test fun resolvedHostChangePreservesProfileId() {
        assertEquals(73L, proxy().withProfileId(73).withResolvedHost("192.0.2.2").profileId)
    }
}

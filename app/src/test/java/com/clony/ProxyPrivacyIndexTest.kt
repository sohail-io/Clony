package com.clony

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProxyPrivacyIndexTest {
    private val ip = "192.0.2.17"
    private val page = """
        IPv4: $ip
        Privacy & Security Overview
        Score : 75%
        VPN Detection
        DNS Servers in Same Country
        IP and Browser Time Match
        WebRTC IP Leak Detected
        What is IP8.com?
    """.trimIndent()

    @Test fun acceptsCompletedResultsForTheExpectedAddress() {
        assertEquals(75, completedIp8Score(page, ip))
        assertEquals(100, completedIp8Score(page.replace("75%", "100 %"), ip))
        assertEquals(0, completedIp8Score(page.replace("75%", "0%"), ip))
    }

    @Test fun rejectsUnverifiedResults() {
        assertNull(completedIp8Score(page, "192.0.2.1"))
        assertNull(completedIp8Score(page.replace("75%", "15 % Loading..."), ip))
        assertNull(completedIp8Score(page.replace("VPN Detection", "VPN checking"), ip))
        assertNull(completedIp8Score(page.replace("75%", "101%"), ip))
        assertNull(completedIp8Score("Score : 15%", ip))
    }
}

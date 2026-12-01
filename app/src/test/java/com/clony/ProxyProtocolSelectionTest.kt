package com.clony

import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import top.niunaijun.blackbox.core.network.CloneProxyConfig

class ProxyProtocolSelectionTest {
    private fun endpoint(type: Int) = CloneProxyConfig(type, "test.invalid", 1080, "user", "pass")

    @Test fun lowerMedianWinsWithTheSameCredentials() = runBlocking {
        val counts = java.util.concurrent.atomic.AtomicIntegerArray(3)
        val result = selectProxyProtocol(endpoint(1)) { config, _ ->
            assertEquals("user", config.username)
            assertEquals("pass", config.password)
            assertEquals(1080, config.port)
            assertEquals("test.invalid", config.host)
            val attempt = counts.getAndIncrement(config.type)
            if (config.type == 1) 100L else listOf(20L, 200L, 25L)[attempt]
        }
        assertEquals(2, result.config.type)
        assertTrue(result.summary.contains("HTTP CONNECT 25 ms"))
    }

    @Test fun singleSupportedProtocolCanWinFromEitherProfileType() = runBlocking {
        for (working in 1..2) {
            val result = selectProxyProtocol(endpoint(3 - working)) { config, _ ->
                if (config.type != working) throw IOException("Unsupported")
                45L
            }
            assertEquals(working, result.config.type)
            assertTrue(result.summary.contains("unavailable"))
        }
    }

    @Test fun fallbackUsesACommonDestinationAndTiesKeepTheProfileProtocol() = runBlocking {
        val result = selectProxyProtocol(endpoint(2)) { _, destination ->
            if (destination == "example.com") throw IOException("Destination unavailable")
            20L
        }
        assertEquals(2, result.config.type)
    }

    @Test(expected = IOException::class)
    fun noWorkingProtocolFails() {
        runBlocking { selectProxyProtocol(endpoint(1)) { _, _ -> throw IOException("Unreachable") } }
    }
}


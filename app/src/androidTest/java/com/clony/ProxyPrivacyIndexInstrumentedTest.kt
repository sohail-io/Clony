package com.clony

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.niunaijun.blackbox.core.network.CloneProxyConfig

class ProxyPrivacyIndexInstrumentedTest {
    // Opt in with a test proxy forwarded to the emulator. No saved profiles or VPN required.
    @Test fun disconnectedProfile() {
        val args = InstrumentationRegistry.getArguments()
        val port = args.getString("privacyTestPort")?.toIntOrNull()
        assumeTrue(port != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val profile = CloneProxyConfig(2, "127.0.0.1", port!!, "", "")
        val score = runBlocking { checkPrivacyIndex(context, profile) }
        assertTrue("No verified IP8 score", score != null && score in 0..100)
    }
}

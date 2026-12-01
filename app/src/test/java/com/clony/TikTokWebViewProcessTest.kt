package com.clony

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokWebViewProcessTest {
    @Test fun bothTikTokVariantsUseTheSharedWebViewSetupInTheirMainProcess() {
        for (pkg in listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")) {
            assertTrue(pkg, isTikTokWebViewProcess(pkg, pkg))
            assertFalse(pkg, isTikTokWebViewProcess(pkg, "$pkg:renderer"))
            assertFalse(pkg, isTikTokWebViewProcess(pkg, null))
        }
        assertFalse(isTikTokWebViewProcess("com.clony", "com.clony"))
        assertFalse(isTikTokWebViewProcess(null, null))
    }
}

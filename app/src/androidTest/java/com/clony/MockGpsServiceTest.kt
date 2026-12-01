package com.clony

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MockGpsServiceTest {
    @Suppress("DEPRECATION")
    @Test fun publishesAndExpiresOnOptedInEmulator() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(android.os.Build.FINGERPRINT.contains("emulator") ||
            android.os.Build.MODEL.contains("sdk_gphone"))
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        assumeTrue(ops.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), context.packageName)
            == AppOpsManager.MODE_ALLOWED)
        val intent = Intent(context, MockGpsService::class.java)
            .setAction("com.clony.START_GPS_TEST")
            .putExtra("lat", "35.6812").putExtra("lon", "139.7671")
            .putExtra("deadline", SystemClock.elapsedRealtime() + 8_000L)
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun gpsDump() = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("dumpsys location")
        ).bufferedReader().use { it.readText() }
        try {
            ContextCompat.startForegroundService(context, intent)
            assertTrue("The OS should record the mock GPS fix", waitUntil(6_000) {
                gpsDump().lineSequence().any { "35.6812" in it && "139.7671" in it && "mock" in it.lowercase() }
            })
            assertTrue("The service should end its timed GPS session", waitUntil(10_000) {
                !MockGpsService.active && MockGpsService.status == "GPS test finished."
            })
        } finally {
            context.stopService(intent)
        }
    }

    private fun waitUntil(timeout: Long, condition: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < end) {
            if (condition()) return true
            SystemClock.sleep(200)
        }
        return false
    }
}

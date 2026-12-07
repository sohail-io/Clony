package com.clony

import android.app.AppOpsManager
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore

class ForegroundCopyGpsTest {
    @Suppress("DEPRECATION")
    @Test fun activatesOnOpenAndStopsOnHome() {
        val args = InstrumentationRegistry.getArguments()
        val pkg = args.getString("gpsTestCopy") ?: return assumeTrue("Select a test copy", false)
        val user = args.getString("gpsTestUser")!!.toInt()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        assumeTrue(ops.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, ctx.applicationInfo.uid, ctx.packageName) ==
            AppOpsManager.MODE_ALLOWED)
        val before = CloneNetworkIdentityStore.read(ctx, pkg, user)
        val original = CloneNetworkIdentitySettings.fromStore(before)
        val point = TestCoordinates(35.6812, 139.7671)
        val coordinates = "${point.latitude},${point.longitude}"
        val launch = Intent(ctx, CloneShortcutActivity::class.java).setAction(ACTION_OPEN_CLONE)
            .putExtra(EXTRA_CLONE_PACKAGE, pkg).putExtra(EXTRA_CLONE_USER_ID, user)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun awaitGps(expected: Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 20_000
            do {
                if (MockGpsService.active == expected && (!expected ||
                    MockGpsService.status.contains("${point.latitude}, ${point.longitude}"))) return
                SystemClock.sleep(100)
            } while (SystemClock.elapsedRealtime() < deadline)
            throw AssertionError("Expected active=$expected, last status=${MockGpsService.status}")
        }

        fun goHome() {
            assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        }

        try {
            assertTrue(CloneNetworkIdentityStore.write(
                ctx, pkg, user, original.copy(activeGps = coordinates).toStoreOptions()
            ))
            repeat(2) {
                instrumentation.startActivitySync(launch)
                awaitGps(true)
                SystemClock.sleep(1_500)
                goHome()
                awaitGps(false)
            }
        } finally {
            goHome()
            assertTrue(CloneNetworkIdentityStore.write(ctx, pkg, user, before))
        }
    }
}

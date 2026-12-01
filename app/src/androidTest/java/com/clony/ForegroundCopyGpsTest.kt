package com.clony

import android.app.AppOpsManager
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import top.niunaijun.blackbox.core.CloneNetworkIdentityStore

class ForegroundCopyGpsTest {
    @Suppress("DEPRECATION")
    @Test fun activatesOnOpenAndResumeAndStopsOnHome() {
        val args = InstrumentationRegistry.getArguments()
        val pkg = args.getString("gpsTestCopy") ?: return assumeTrue("Select a test copy", false)
        val user = args.getString("gpsTestUser")!!.toInt()
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        assumeTrue(ops.checkOpNoThrow(AppOpsManager.OPSTR_MOCK_LOCATION, Process.myUid(), ctx.packageName) ==
            AppOpsManager.MODE_ALLOWED)
        val before = CloneNetworkIdentityStore.read(ctx, pkg, user)
        val original = CloneNetworkIdentitySettings.fromStore(before)
        val point = checkNotNull(simRegionLocations[original.simCountryIso])
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launch = Intent(ctx, CloneShortcutActivity::class.java).setAction(ACTION_OPEN_CLONE)
            .putExtra(EXTRA_CLONE_PACKAGE, pkg).putExtra(EXTRA_CLONE_USER_ID, user)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun awaitGps(expected: Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 20000
            do {
                if (MockGpsService.active == expected && (!expected ||
                    MockGpsService.status.contains("${point.latitude}, ${point.longitude}"))) return
                SystemClock.sleep(100)
            } while (SystemClock.elapsedRealtime() < deadline)
            throw AssertionError("Expected active=$expected, last status=${MockGpsService.status}")
        }
        try {
            assertTrue(CloneNetworkIdentityStore.write(ctx, pkg, user, original.copy(activeGps = "region").toStoreOptions()))
            repeat(2) {
                ctx.startActivity(launch)
                awaitGps(true)
                SystemClock.sleep(1500)
                ctx.startActivity(home)
                awaitGps(false)
            }
        } finally {
            ctx.startActivity(home)
            assertTrue(CloneNetworkIdentityStore.write(ctx, pkg, user, before))
        }
    }
}

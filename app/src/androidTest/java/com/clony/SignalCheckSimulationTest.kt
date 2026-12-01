package com.clony

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.clony.signalcheck.fixture.BatteryFixture
import com.clony.signalcheck.fixture.BatteryFixture.Charge
import com.clony.signalcheck.fixture.BatteryFixture.Thermal
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SignalCheckSimulationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun copiesReadTheSameSavedProfile() {
        val root = temp.newFolder("blackbox")
        fun files(user: Int) = File(root, "data/user/$user/${BatteryFixture.PACKAGE}/files")
        val first = files(1)
        val second = files(2)
        assertNull(BatteryFixture.readForCopy(first))
        BatteryFixture.save(root, BatteryFixture(82, 29.5, 3100000, Charge.CHARGING, 33.0, Thermal.NONE))
        assertTrue(File(root, "global_config/global_battery_sim.properties").isFile)
        for (copy in listOf(first, second)) {
            val profile = requireNotNull(BatteryFixture.readForCopy(copy))
            assertEquals(82, profile.percent)
            assertEquals(29.5, profile.batteryCelsius, 0.0)
            assertEquals(3100000, profile.chargeMicroAh)
            assertEquals(Charge.CHARGING, profile.charging)
            assertFalse(profile.fluctuate)
        }
        BatteryFixture.save(root, BatteryFixture(24, 41.0, 900000, Charge.DISCHARGING, 54.0, Thermal.MODERATE, true))
        for (copy in listOf(first, second)) {
            val updated = requireNotNull(BatteryFixture.readForCopy(copy))
            assertEquals(24, updated.percent)
            assertEquals(54.0, updated.sensorCelsius, 0.0)
            assertEquals(Thermal.MODERATE, updated.throttling)
            assertTrue(updated.fluctuate)
        }
        BatteryFixture.save(root, null)
        assertNull(BatteryFixture.readForCopy(first))
        assertNull(BatteryFixture.readForCopy(second))
    }
}

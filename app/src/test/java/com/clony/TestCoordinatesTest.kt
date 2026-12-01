package com.clony

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class TestCoordinatesTest {
    @Test fun acceptsBoundariesAndSignedDecimalDegrees() {
        assertEquals(TestCoordinates(0.0, 0.0), TestCoordinates.parse("0", "0"))
        assertEquals(TestCoordinates(-90.0, 180.0), TestCoordinates.parse(" -90 ", "180"))
        assertEquals(TestCoordinates(35.6812, 139.7671), TestCoordinates.parse("35.6812", "139.7671"))
    }

    @Test fun everySelectableRegionHasAValidGpsPreset() {
        assertEquals(SimProfileDirectory.pickerCountries.map { it.iso }.toSet(), simRegionLocations.keys)
        for ((iso, place) in simRegionLocations) {
            assertTrue(iso, place.city.isNotBlank())
            assertEquals(iso, TestCoordinates(place.latitude, place.longitude),
                TestCoordinates.parse(place.latitude.toString(), place.longitude.toString()))
        }
        assertEquals(SimRegionLocation("Tokyo", 35.6895, 139.69171), simRegionLocations["jp"])
        assertNull(simRegionLocations[""])
    }

    @Test fun rejectsMissingNonFiniteAndOutOfRangeCoordinates() {
        for (invalid in listOf("", "-", "NaN", "Infinity", "-90.1", "91")) {
            assertNull(TestCoordinates.parse(invalid, "0"))
        }
        for (invalid in listOf("", "NaN", "-181", "180.1")) {
            assertNull(TestCoordinates.parse("0", invalid))
        }
    }
}

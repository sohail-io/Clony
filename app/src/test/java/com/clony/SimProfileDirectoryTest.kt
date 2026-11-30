package com.clony

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimProfileDirectoryTest {
    @Test
    fun everyBundledProfileHasValidAndReviewableMetadata() {
        val profiles = SimProfileDirectory.allProfiles()

        assertTrue(profiles.isNotEmpty())
        assertEquals(profiles.size, profiles.map(SimCarrierProfile::countryIso).distinct().size)
        profiles.forEach { profile ->
            assertTrue("Invalid catalog entry for ${profile.countryIso}", SimProfileDirectory.isComplete(profile))
        }
    }

    @Test
    fun catalogIncludesAllCountriesAndPickerOffersOnlyCarrierProfiles() {
        val countries = SimProfileDirectory.countries
        val expected = java.util.Locale.getISOCountries().map { it.lowercase(java.util.Locale.ROOT) }.toSet() + "xk"
        assertEquals(expected, countries.map { it.iso }.toSet())
        assertEquals(expected.size, countries.size)
        assertEquals(countries.sortedBy { it.name }, countries)
        assertEquals(SimProfileDirectory.allProfiles().toSet(), countries.mapNotNull { it.carrier }.toSet())
        assertEquals("Singapore", countries.single { it.iso == "sg" }.name)
        assertEquals("Singtel", countries.single { it.iso == "sg" }.carrier?.carrierName)
        assertEquals("Swisscom · MCC/MNC 22801", countries.single { it.iso == "ch" }.details)
        assertEquals("Orange · MCC/MNC 34001", countries.single { it.iso == "gf" }.details)
        assertEquals("Vala · MCC/MNC 22101", countries.single { it.iso == "xk" }.details)
        val unverified = setOf("aq", "bv", "cc", "gs", "hm", "io", "pn", "tf", "um")
        assertEquals(unverified, countries.filter { it.carrier == null }.map { it.iso }.toSet())
        assertTrue(countries.filter { it.carrier == null }.all { it.details == "No verified carrier" })
        val picker = SimProfileDirectory.pickerCountries
        assertEquals(countries.filter { it.iso !in unverified }, picker)
        assertTrue(picker.all {
            val carrier = it.carrier
            carrier != null && carrier.carrierName.isNotBlank() && carrier.operatorCode.matches(Regex("[0-9]{5,6}"))
        })
        for (profile in registryCarrierProfiles) {
            val groups = countryNetworkCodes.getValue(profile.countryIso)
            val mcc = profile.operatorCode.take(3)
            val mnc = profile.operatorCode.drop(3)
            assertTrue("Missing ${profile.countryIso} ${profile.operatorCode}", groups.any {
                it.mcc == mcc && mnc in it.mncs.split(", ")
            })
        }
    }

    @Test
    fun referencePreservesNetworkCodeWidthsAndCountryGroupings() {
        val pickerCodes = SimProfileDirectory.countries.map { it.iso }.toSet()
        assertTrue(pickerCodes.containsAll(countryNetworkCodes.keys))
        countryNetworkCodes.values.forEach { groups ->
            assertEquals(groups.size, groups.distinctBy { it.mcc }.size)
            groups.forEach { group ->
                assertTrue(group.mcc.matches(Regex("[0-9]{3}")))
                val mncs = group.mncs.split(", ")
                assertTrue(mncs.all { it.matches(Regex("[0-9]{2,3}")) })
                assertEquals(mncs.size, mncs.distinct().size)
            }
        }
        assertTrue("05" in countryNetworkCodes.getValue("kr").single { it.mcc == "450" }.mncs.split(", "))
        assertTrue("004" in countryNetworkCodes.getValue("us").single { it.mcc == "310" }.mncs.split(", "))
        assertNull(countryNetworkCodes["aq"])
    }

    @Test
    fun countryLookupIsCaseInsensitiveAndDoesNotInventUnsupportedEntries() {
        val unitedArabEmirates = SimProfileDirectory.findByIso("AE")

        assertNotNull(unitedArabEmirates)
        assertEquals("Etisalat", unitedArabEmirates?.carrierName)
        assertEquals("42402", unitedArabEmirates?.operatorCode)
        assertNull(SimProfileDirectory.findByIso("ZZ"))
    }
}

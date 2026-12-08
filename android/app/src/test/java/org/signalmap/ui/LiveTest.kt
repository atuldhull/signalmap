package org.signalmap.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.signalmap.core.CellSample
import java.io.File

class LiveTest {
    private val profile = Profile.parse(File("../../contracts/profiles_v1.json").readText())
    private fun cell(mode: String, rsrp: Int?, ss: Int?, nr: Boolean) = CellSample(0, null, 2, "40410", "Airtel", "LTE", mode, true,
        rsrp, null, null, ss, null, null, null, null, null, nr, emptyList())

    @Test fun levelsFollowProfile() {
        assertEquals(Level.EXCELLENT, level(-60, profile.wifi))
        assertEquals(Level.POOR, level(-82, profile.wifi))
        assertEquals(Level.BAD, level(-90, profile.wifi))
        assertEquals(Level.FAIR, level(-105, profile.lte))
        assertEquals(Level.LIMITED, level(-115, profile.nr))   // TRAI: below -110 = Limited / No
    }

    @Test fun nsaWithoutNrIsLabelledNotMissing() {
        val c = cellChip(2, null, cell("NR_NSA", -97, null, false), profile)
        assertEquals(ChipInfo("Airtel", "5G NSA", -97, Level.GOOD, "4G anchor · 5G hidden by phone"), c)
    }

    @Test fun noDataIsNeutral() {
        assertEquals(ChipInfo("Jio", null, null, null, "waiting for signal"), cellChip(1, "Jio", null, profile))
        assertEquals("not connected", wifiChip(null, profile).detail)
    }
}

class LaptopAddrTest {
    @Test fun acceptsHostAndPort() {
        assertEquals("192.168.43.10:8000", parseLaptopAddr(" 192.168.43.10:8000 "))
        assertEquals("laptop.local:80", parseLaptopAddr("laptop.local:80"))
    }

    @Test fun rejectsMalformed() {
        listOf("", "192.168.1.5", "http://1.2.3.4:80", "1.2.3.4:0", "1.2.3.4:70000", "a b:80").forEach { assertEquals(null, parseLaptopAddr(it)) }
    }
}

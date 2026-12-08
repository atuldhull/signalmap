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
        assertEquals(ChipInfo("Airtel", "5G NSA", -97, Level.GOOD, "NR not reported · showing LTE"), c)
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

class LivePayloadTest {
    @Test fun carriesNamesAndValuesOnly() {
        val wifi = org.signalmap.core.WifiSample(0, "connected", "hashed-bssid", "Hostel-Net", -61, 5180, null, null)
        val cells = listOf(ChipInfo("Jio", "5G SA", -97, null, "5G SS-RSRP"), ChipInfo("Airtel", null, null, null, ""))
        val j = livePayload("Pixel", 5, wifi, cells)
        assertEquals("Pixel", j.getString("device")); assertEquals(5L, j.getLong("t_ms"))
        assertEquals("Hostel-Net", j.getJSONObject("wifi").getString("ssid")); assertEquals(-61, j.getJSONObject("wifi").getInt("rssi"))
        val c = j.getJSONArray("cells")
        assertEquals(listOf("Jio", "5G SA", -97), listOf(c.getJSONObject(0).get("operator"), c.getJSONObject(0).get("mode"), c.getJSONObject(0).get("dbm")))
        assertEquals(true, c.getJSONObject(1).isNull("mode") && c.getJSONObject(1).isNull("dbm"))
        assertEquals("5G SS-RSRP", c.getJSONObject(0).getString("note"))
        assertEquals(false, j.toString().contains("hashed-bssid"))
    }

    @Test fun noWifiIsNull() = assertEquals(true, livePayload("P", 0, null, emptyList()).isNull("wifi"))
}

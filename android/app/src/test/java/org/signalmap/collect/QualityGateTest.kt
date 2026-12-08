package org.signalmap.collect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.signalmap.core.CellSample
import org.signalmap.core.WifiSample
import org.signalmap.data.Hasher

class QualityGateTest {
    private val gate = QualityGate(GateProfile(-100..-10, -156..-31, -34..20, -23..40, 10_000, 15_000))

    private fun cell(t: Long, modem: Long?, rsrp: Int?, sinr: Int? = 5) = CellSample(t, modem, 1, "40445", "Airtel", "LTE", "LTE", true,
        rsrp, -10, sinr, null, null, null, 1, 2, "B3", false, emptyList())

    @Test fun sentinelsBecomeNullNeverZero() {
        val g = gate.wifi(WifiSample(0, "connected", "h", "Lab", -127, 2437, -1, null))
        assertNull(g.sample.rssi); assertNull(g.sample.txMbps)
        assertEquals("NOT_REPORTED", g.nullReason)
        val c = gate.cell(cell(0, 0, Int.MAX_VALUE, Int.MAX_VALUE))
        assertNull(c.sample.rsrp); assertNull(c.sample.sinr)
        assertEquals("NOT_REPORTED", c.nullReason)
    }

    @Test fun disconnectedWifiIsNoService() {
        assertEquals("NO_SERVICE", gate.wifi(WifiSample(0, "connected", null, null, null, null, null, null)).nullReason)
    }

    @Test fun outOfRangeIsFlaggedAndKept() {
        val g = gate.cell(cell(0, 0, -20))
        assertEquals(-20, g.sample.rsrp)
        assertTrue(QualityGate.OUT_OF_RANGE in g.flags)
    }

    @Test fun staleAndDuplicateAreFlagged() {
        assertTrue(QualityGate.STALE in gate.cell(cell(20_000, 5_000, -100)).flags)
        assertTrue(gate.cell(cell(1_000, 900, -101)).flags.isEmpty())
        assertTrue(QualityGate.DUPLICATE in gate.cell(cell(3_000, 900, -101)).flags)
        val scan = WifiSample(5_000, "scan", "h1", "Lab", -70, 2437, null, 20_000)
        assertTrue(QualityGate.STALE in gate.wifi(scan).flags)
        assertTrue(QualityGate.DUPLICATE in gate.wifi(scan).flags)
    }

    @Test fun hmacMatchesBackendAndHidesRedacted() {
        val h = Hasher("fixture-project-key".toByteArray())
        // Same value as contracts/fixtures (Python hmac.new(key, mac, sha256)).
        assertEquals("2de9b53acd72560b516d4dbca5ffc957e1b46ec0406bd1709b414d43ade13816", h.hash("AA:BB:CC:DD:EE:01"))
        assertNull(h.hash("02:00:00:00:00:00"))
    }
}

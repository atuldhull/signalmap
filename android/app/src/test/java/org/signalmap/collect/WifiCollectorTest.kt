package org.signalmap.collect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiCollectorTest {
    @Test fun steadySignalStillRepeats() {
        assertTrue(WifiCollector.due(changed = true, sinceLastMs = 0))         // new value: store now
        assertFalse(WifiCollector.due(changed = false, sinceLastMs = 1_000))   // same value, 1 s later: skip
        assertTrue(WifiCollector.due(changed = false, sinceLastMs = 2_000))    // same value, 2 s later: repeat
    }

    /** 33 s of a steady -50 dBm on the 1 s ticker (Atul's emulator walk) gives a row every 2 s, not just one. */
    @Test fun thirtyThreeSecondsOfSteadySignal() {
        var last = -10_000L
        var rows = 0
        var lastKey: Int? = null
        for (t in 0L..33_000L step WifiCollector.TICK_MS) {
            if (WifiCollector.due(lastKey != -50, t - last)) { rows++; last = t; lastKey = -50 }
        }
        assertEquals(17, rows)
    }

    @Test fun ssidCleaning() {
        assertEquals("Hostel-Net", WifiCollector.cleanSsid("\"Hostel-Net\""))
        assertNull(WifiCollector.cleanSsid("<unknown ssid>"))
        assertNull(WifiCollector.cleanSsid(null))
    }
}

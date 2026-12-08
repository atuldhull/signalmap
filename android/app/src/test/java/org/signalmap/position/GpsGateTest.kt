package org.signalmap.position

import org.junit.Assert.assertEquals
import org.junit.Test

class GpsGateTest {
    @Test fun gatesByAccuracy() {
        assertEquals(GpsVerdict.KEEP, gpsVerdict(3f))
        assertEquals(GpsVerdict.KEEP, gpsVerdict(8f))
        assertEquals(GpsVerdict.FLAG, gpsVerdict(8.5f))
        assertEquals(GpsVerdict.FLAG, gpsVerdict(15f))
        assertEquals(GpsVerdict.REJECT, gpsVerdict(15.1f))
    }

    @Test fun rejectsMissingOrBrokenAccuracy() {
        listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -1f).forEach { assertEquals(GpsVerdict.REJECT, gpsVerdict(it)) }
    }
}

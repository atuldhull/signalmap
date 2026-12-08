package org.signalmap.position

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.signalmap.core.*

class TapPositionSourceTest {
    private class Rec : SampleSink {
        val anchors = mutableListOf<Anchor>(); val fixes = mutableListOf<PositionFix>()
        override fun wifi(s: WifiSample) {}; override fun cell(s: CellSample) {}; override fun service(s: ServiceSample) {}
        override fun anchor(a: Anchor) { anchors += a }; override fun position(p: PositionFix) { fixes += p }
    }

    @Test fun interpolatesAt1HzBetweenTaps() {
        var now = 10_000L
        val src = TapPositionSource { now }
        val rec = Rec()
        src.start(rec)
        src.tap(0.0, 0.0)                 // t = 0
        now += 4_000; src.tap(4.0, 0.0)   // t = 4 s, 4 m east

        assertEquals(listOf(0L, 4_000L), rec.anchors.map { it.tMs })
        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L, 4_000L), rec.fixes.map { it.tMs })
        assertEquals(listOf("tap", "interp", "interp", "interp", "tap"), rec.fixes.map { it.src })
        assertEquals(listOf(0.0, 1.0, 2.0, 3.0, 4.0), rec.fixes.map { it.xM })
        assertTrue(rec.fixes.all { it.yM == 0.0 })
    }

    @Test fun uncertaintyGrowsAwayFromTaps() {
        val u = interpolate(Anchor(0, 0.0, 0.0, "tap"), Anchor(10_000, 10.0, 0.0, "tap")).map { it.uncM }
        assertEquals(1.1f, u.first(), 1e-6f)   // 1 m from a tap
        assertEquals(1.5f, u[4], 1e-6f)        // midpoint, 5 m from both taps
        assertEquals(u, u.reversed())          // symmetric
    }

    @Test fun ignoresTapsWhenStoppedAndSameTimeTaps() {
        val src = TapPositionSource { 0L }
        src.tap(1.0, 1.0)                      // not started: ignored, no crash
        val rec = Rec(); src.start(rec)
        src.tap(0.0, 0.0); src.tap(5.0, 0.0)   // same instant: no interp, no divide by zero
        assertEquals(2, rec.anchors.size)
        assertEquals(listOf("tap", "tap"), rec.fixes.map { it.src })
        src.stop(); src.tap(9.0, 9.0)
        assertEquals(2, rec.anchors.size)
    }

    @Test fun dwellHoldsPositionForTheStop() {
        var now = 0L
        val src = TapPositionSource { now }
        val rec = Rec(); src.start(rec)
        assertEquals(false, src.dwellStart())      // nothing tapped yet
        src.tap(3.0, 4.0)
        now = 1_000; assertEquals(true, src.dwellStart())
        now = 11_000; assertEquals(true, src.dwellEnd())
        assertEquals(listOf("tap", "dwell_start", "dwell_end"), rec.anchors.map { it.kind })
        val during = rec.fixes.filter { it.tMs in 1_000L..11_000L }
        assertEquals(11, during.size)               // 1 Hz through the 10 s stop
        assertTrue(during.all { it.xM == 3.0 && it.yM == 4.0 })
    }

    @Test fun calibrationErrorAddsToUncertainty() {
        var now = 0L
        val rec = Rec()
        val src = TapPositionSource(calibRmseM = { 0.4 }) { now }
        src.start(rec)
        src.tap(0.0, 0.0); now += 2_000; src.tap(2.0, 0.0)
        listOf(1.4f, 1.5f, 1.4f).zip(rec.fixes.map { it.uncM }).forEach { (e, a) -> assertEquals(e, a, 1e-5f) }   // 1 m tap + 0.4 m RMSE (+ 0.1 m at 1 m away)
    }
}

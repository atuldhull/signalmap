package org.signalmap.position

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.signalmap.core.Anchor
import kotlin.math.PI
import kotlin.math.hypot

class StepTrackerTest {
    // The phone's heading frame is turned 0.9 rad from the plan, and this walker's stride is 0.8 m.
    private val off = 0.9
    private val stride = 0.8

    /** Steps of a walk along plan angle [planAngle], one per 600 ms from [t0]. */
    private fun StepTracker.walk(t0: Long, n: Int, planAngle: Double): Long {
        repeat(n) { step(t0 + 600L * (it + 1), planAngle - off) }
        return t0 + 600L * (n + 1)
    }

    @Test fun learnsRotationAndStrideFromTheFirstLegThenFollowsTheSteps() {
        val t = StepTracker()
        assertNull(t.tap(Anchor(0, 2.0, 5.0, "tap"), 1.0))
        val tEnd = t.walk(0, 10, 0.0)                       // 10 steps east = 8 m
        val leg = t.tap(Anchor(tEnd, 10.0, 5.0, "tap"), 1.0)!!
        assertEquals(10, leg.size)
        assertEquals(off, t.rotation!!, 1e-9)
        assertEquals(stride, t.strideM, 1e-9)
        assertEquals(10.0, leg.last().xM!!, 1e-9)          // bent to end at the tap

        t.walk(tEnd, 5, PI / 2)                             // then 5 steps south, no tap yet
        val (x, y) = t.estimate()!!
        assertEquals(10.0, x, 1e-9); assertEquals(9.0, y, 1e-9)
    }

    @Test fun aLaterTapSpreadsTheDriftAlongTheLeg() {
        val t = StepTracker()
        t.tap(Anchor(0, 0.0, 0.0, "tap"), 1.0)
        var tt = t.walk(0, 10, 0.0)
        t.tap(Anchor(tt, 8.0, 0.0, "tap"), 1.0)
        tt = t.walk(tt, 10, PI / 2)                          // steps say (8, 8); the tap says (8, 9)
        val leg = t.tap(Anchor(tt, 8.0, 9.0, "tap"), 1.0)!!
        assertEquals(9.0, leg.last().yM!!, 1e-9)
        assertEquals(4.0 + 0.5, leg[4].yM!!, 1e-9)          // halfway along: half the 1 m correction
        assertTrue(leg.all { it.src == "interp" && it.uncM >= 1f })
    }

    @Test fun noStepsOrAZigzagFirstLegFallsBackToTaps() {
        val t = StepTracker()
        t.tap(Anchor(0, 0.0, 0.0, "tap"), 1.0)
        assertNull(t.tap(Anchor(5000, 5.0, 0.0, "tap"), 1.0))   // no steps (no sensor): straight line instead
        repeat(10) { t.step(5000L + 500 * (it + 1), if (it % 2 == 0) 0.0 else PI) }   // back and forth: cannot learn
        assertNull(t.tap(Anchor(11000, 10.0, 0.0, "tap"), 1.0))
        assertNull(t.rotation)
        assertNotNull(t.estimate())                          // still at the last tap
    }

    @Test fun tailAfterTheLastTapGrowsUncertainty() {
        val t = StepTracker()
        t.tap(Anchor(0, 0.0, 0.0, "tap"), 1.0)
        val tt = t.walk(0, 10, 0.0)
        t.tap(Anchor(tt, 8.0, 0.0, "tap"), 1.0)
        t.walk(tt, 4, 0.0)
        val tail = t.tail(1.0)
        assertEquals(4, tail.size)
        assertEquals(8.0 + 4 * stride, tail.last().xM!!, 1e-9)
        assertTrue(tail.zipWithNext().all { (a, b) -> b.uncM > a.uncM })
        assertEquals(0.0, hypot(tail.last().yM!!, 0.0), 1e-9)
    }
}

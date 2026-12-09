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

    /**
     * Accuracy with realistic noise: compass heading ±8° per step and 10° off after the first corner, stride 0.75 m ±5 %. Taps only at the start, the
     * first corner and the end of an L-shaped second leg (12 m south, then 15 m west). A straight line between the
     * last two taps cuts the corner; the steps follow it. Prints the errors so they can be quoted.
     */
    @Test fun stepsFollowACornerThatTapsAloneCut() {
        val rnd = java.util.Random(42)
        val t = StepTracker()
        var x = 0.0; var y = 0.0; var ms = 0L
        val truth = mutableMapOf<Long, Pair<Double, Double>>()
        fun go(n: Int, planAngle: Double, biasDeg: Double = 0.0) = repeat(n) {
            ms += 600
            val s = 0.75 * (1 + 0.05 * rnd.nextGaussian())
            x += s * kotlin.math.cos(planAngle); y += s * kotlin.math.sin(planAngle)
            truth[ms] = x to y
            t.step(ms, planAngle - off + Math.toRadians(biasDeg + 8.0 * rnd.nextGaussian()))
        }
        t.tap(Anchor(0, 0.0, 0.0, "tap"), 1.0)
        go(27, 0.0)                                           // about 20 m east: rotation and stride learned here
        val corner = Anchor(ms + 300, x, y, "tap"); ms += 300
        t.tap(corner, 1.0)
        go(16, PI / 2, 10.0); go(20, PI, 10.0)                // 12 m south, 15 m west, compass off by 10° (steel, wiring), no tap at the second corner
        val end = Anchor(ms + 300, x, y, "tap")
        val leg = t.tap(end, 1.0)!!

        val stepErr = leg.map { f -> truth.getValue(f.tMs).let { (tx, ty) -> hypot(f.xM!! - tx, f.yM!! - ty) } }.sorted()
        val lineErr = leg.map { f ->
            val k = (f.tMs - corner.tMs).toDouble() / (end.tMs - corner.tMs)
            truth.getValue(f.tMs).let { (tx, ty) -> hypot(corner.xM + k * (end.xM - corner.xM) - tx, corner.yM + k * (end.yM - corner.yM) - ty) }
        }.sorted()
        val med = { e: List<Double> -> e[e.size / 2] }
        println("steps: median %.2f m, max %.2f m; straight line: median %.2f m, max %.2f m"
            .format(med(stepErr), stepErr.last(), med(lineErr), lineErr.last()))
        assertTrue(med(stepErr) < 1.0)
        assertTrue(stepErr.last() < 2.5)
        assertTrue(med(lineErr) > 3 * med(stepErr))
    }
}

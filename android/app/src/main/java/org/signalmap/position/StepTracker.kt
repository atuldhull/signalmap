package org.signalmap.position

import org.signalmap.core.Anchor
import org.signalmap.core.PositionFix
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

private const val MIN_LEARN_STEPS = 4
private const val MIN_LEARN_M = 3.0
private const val MIN_STRAIGHTNESS = 0.6     // |sum of step directions| / steps: the leg must be mostly straight to learn from
private const val STRIDE_MIN_M = 0.4
private const val STRIDE_MAX_M = 1.0

/**
 * Step counting + heading between taps (pedestrian dead reckoning), so the user taps only now and then.
 *
 * The phone's heading is in its own frame, not the plan's, and stride varies by person. Both are learned from
 * the first mostly-straight leg between two taps: rotation = plan angle of the leg − mean heading, stride =
 * leg length / step count. After that the position follows the steps, and every tap pins it again: the leg
 * just walked is bent so it ends exactly at the tap (the error is spread along the leg).
 * Pure Kotlin; times are session ms, headings radians.
 */
class StepTracker(private val defaultStrideM: Double = 0.7) {
    private class Step(val tMs: Long, val heading: Double)

    private val steps = mutableListOf<Step>()
    private var from: Anchor? = null

    /** Plan angle = heading + rotation; null until learned. */
    var rotation: Double? = null; private set
    var strideM = defaultStrideM; private set

    @Synchronized fun reset() { steps.clear(); from = null; rotation = null; strideM = defaultStrideM }

    @Synchronized fun step(tMs: Long, heading: Double) { if (from != null) steps += Step(tMs, heading) }

    /** Where the walker is now: the last tap plus the steps since, or null before the rotation is learned. */
    @Synchronized fun estimate(): Pair<Double, Double>? {
        val a = from ?: return null
        val r = rotation ?: return if (steps.isEmpty()) a.xM to a.yM else null
        return path(a, r).lastOrNull() ?: (a.xM to a.yM)
    }

    /**
     * A tap at [b]. Learns from the leg since the previous tap, then returns that leg as "interp" fixes, one per
     * step, bent to end at [b]. Null if the leg cannot be traced (no steps, or rotation still unknown): the
     * caller falls back to a straight line.
     */
    @Synchronized fun tap(b: Anchor, baseM: Double): List<PositionFix>? {
        val a = from
        from = b
        val leg = steps.toList(); steps.clear()
        if (a == null || leg.isEmpty()) return null
        learn(a, b, leg)
        val r = rotation ?: return null
        val pts = path(a, r, leg)
        val (ex, ey) = pts.last()
        val cx = b.xM - ex; val cy = b.yM - ey
        val n = leg.size
        return leg.mapIndexedNotNull { k, s ->
            if (s.tMs <= a.tMs || s.tMs >= b.tMs) return@mapIndexedNotNull null
            val f = (k + 1).toDouble() / n
            val unc = baseM + UNC_GROWTH_PER_M * minOf(k + 1, n - k - 1) * strideM
            PositionFix(s.tMs, "interp", pts[k].first + f * cx, pts[k].second + f * cy, null, null, null, unc.toFloat())
        }
    }

    /** At Finish: the steps after the last tap, not pinned by a later tap, so their uncertainty only grows. */
    @Synchronized fun tail(baseM: Double): List<PositionFix> {
        val a = from ?: return emptyList()
        val r = rotation ?: return emptyList()
        val leg = steps.toList(); steps.clear()
        return path(a, r, leg).mapIndexed { k, (x, y) ->
            PositionFix(leg[k].tMs, "interp", x, y, null, null, null, (baseM + UNC_GROWTH_PER_M * (k + 1) * strideM).toFloat())
        }
    }

    private fun learn(a: Anchor, b: Anchor, leg: List<Step>) {
        val sx = leg.sumOf { cos(it.heading) }; val sy = leg.sumOf { sin(it.heading) }
        val walked = hypot(sx, sy)
        val dx = b.xM - a.xM; val dy = b.yM - a.yM
        val actual = hypot(dx, dy)
        if (leg.size < MIN_LEARN_STEPS || actual < MIN_LEARN_M || walked < MIN_STRAIGHTNESS * leg.size) return
        val r = atan2(dy, dx) - atan2(sy, sx)
        val stride = (actual / walked).coerceIn(STRIDE_MIN_M, STRIDE_MAX_M)
        val old = rotation
        rotation = if (old == null) r else atan2(sin(old) + sin(r), cos(old) + cos(r))   // circular mean with the last estimate
        strideM = if (old == null) stride else (strideM + stride) / 2
    }

    private fun path(a: Anchor, r: Double, leg: List<Step> = steps): List<Pair<Double, Double>> {
        var x = a.xM; var y = a.yM
        return leg.map { x += strideM * cos(it.heading + r); y += strideM * sin(it.heading + r); x to y }
    }
}

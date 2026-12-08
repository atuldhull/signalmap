package org.signalmap.position

import android.os.SystemClock
import org.signalmap.core.Anchor
import org.signalmap.core.PositionFix
import org.signalmap.core.PositionSource
import org.signalmap.core.SampleSink

const val TAP_ERR_M = 1.0          // typical error of one tap on the plan
const val UNC_GROWTH_PER_M = 0.1   // extra uncertainty per metre away from the nearest tap

/**
 * Indoor positioning by tapping the plan at every start, stop and turn (G-NetTrack / Anritsu method).
 * Each tap emits an Anchor and a "tap" fix; the walk since the previous tap is filled in at 1 Hz
 * along a straight line ("interp" fixes, emitted when the next tap arrives).
 * uncM = tap error + growth with distance from the nearest tap + the plan's calibration RMSE (if known).
 */
class TapPositionSource(
    private val calibRmseM: () -> Double? = { null },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : PositionSource {
    private var sink: SampleSink? = null
    private var t0 = 0L
    private var last: Anchor? = null

    @Synchronized override fun start(sink: SampleSink) { this.sink = sink; t0 = clock(); last = null }

    @Synchronized override fun stop() { sink = null; last = null }

    @Synchronized override fun tap(xM: Double, yM: Double) { mark(xM, yM, "tap") }

    /** S1 stop-and-measure: start of a dwell at the last tapped spot. False if nothing tapped yet. */
    @Synchronized fun dwellStart(): Boolean = last?.let { mark(it.xM, it.yM, "dwell_start"); true } ?: false

    @Synchronized fun dwellEnd(): Boolean = last?.let { mark(it.xM, it.yM, "dwell_end"); true } ?: false

    private fun mark(xM: Double, yM: Double, kind: String) {
        val s = sink ?: return
        val a = Anchor(clock() - t0, xM, yM, kind)
        val base = TAP_ERR_M + (calibRmseM()?.takeIf { it.isFinite() && it > 0 } ?: 0.0)
        last?.let { prev -> interpolate(prev, a, baseM = base).forEach(s::position) }
        s.anchor(a)
        s.position(PositionFix(a.tMs, "tap", xM, yM, null, null, null, base.toFloat()))
        last = a
    }
}

/** Straight-line fixes every [stepMs] strictly between two anchors. */
fun interpolate(a: Anchor, b: Anchor, stepMs: Long = 1000, baseM: Double = TAP_ERR_M): List<PositionFix> {
    val span = b.tMs - a.tMs
    val segM = Math.hypot(b.xM - a.xM, b.yM - a.yM)
    return generateSequence(a.tMs + stepMs) { it + stepMs }.takeWhile { it < b.tMs }.map { t ->
        val f = (t - a.tMs).toDouble() / span
        val distToTap = minOf(f, 1 - f) * segM
        PositionFix(t, "interp", a.xM + f * (b.xM - a.xM), a.yM + f * (b.yM - a.yM), null, null, null,
            (baseM + UNC_GROWTH_PER_M * distToTap).toFloat())
    }.toList()
}

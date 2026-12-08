package org.signalmap.position

import android.os.SystemClock
import org.signalmap.core.Anchor
import org.signalmap.core.PositionFix
import org.signalmap.core.PositionSource
import org.signalmap.core.SampleSink

const val TAP_ERR_M = 1.0          // typical error of one tap on the plan
const val UNC_GROWTH_PER_M = 0.1   // extra uncertainty per metre away from the nearest tap

/**
 * Indoor positioning by tapping the plan (G-NetTrack / Anritsu method), helped by step counting.
 * Each tap emits an Anchor and a "tap" fix. The walk since the previous tap is filled in when the next tap
 * arrives ("interp" fixes): along the traced steps if [steps] could trace them (see StepTracker), else at 1 Hz
 * along a straight line. With steps, one tap at the start and one at the first turn are enough; later taps
 * only correct drift.
 * uncM = tap error + growth with distance from the nearest tap + the plan's calibration RMSE (if known).
 */
class TapPositionSource(
    private val calibRmseM: () -> Double? = { null },
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : PositionSource {
    /** Set once a Context exists (AppGraph.initialize). Null = taps only. */
    var sensors: StepSensors? = null
    private val steps = StepTracker()
    /** True while the phone's steps are being counted. */
    @Volatile var stepping = false; private set
    private var sink: SampleSink? = null
    private var t0 = 0L
    private var last: Anchor? = null

    @Synchronized override fun start(sink: SampleSink) {
        this.sink = sink; t0 = clock(); last = null; steps.reset()
        stepping = sensors?.start { elapsedMs, heading -> steps.step(elapsedMs - t0, heading) } == true
    }

    @Synchronized override fun stop() {
        sensors?.stop(); stepping = false
        sink?.let { s -> steps.tail(baseM()).forEach(s::position) }
        sink = null; last = null
    }

    /** Live position in metres for the "you are here" dot; null before the first tap, or while steps cannot be placed yet. */
    fun estimate(): Pair<Double, Double>? = if (sink == null) null else steps.estimate()

    /** True once a leg has taught the tracker the plan's rotation: from then on the dot follows the steps. */
    val following: Boolean get() = stepping && steps.rotation != null

    private fun baseM() = TAP_ERR_M + (calibRmseM()?.takeIf { it.isFinite() && it > 0 } ?: 0.0)

    @Synchronized override fun tap(xM: Double, yM: Double) { mark(xM, yM, "tap") }

    /** S1 stop-and-measure: start of a dwell at the last tapped spot. False if nothing tapped yet. */
    @Synchronized fun dwellStart(): Boolean = last?.let { mark(it.xM, it.yM, "dwell_start"); true } ?: false

    @Synchronized fun dwellEnd(): Boolean = last?.let { mark(it.xM, it.yM, "dwell_end"); true } ?: false

    private fun mark(xM: Double, yM: Double, kind: String) {
        val s = sink ?: return
        val a = Anchor(clock() - t0, xM, yM, kind)
        val base = baseM()
        val traced = steps.tap(a, base)
        last?.let { prev -> (traced ?: interpolate(prev, a, baseM = base)).forEach(s::position) }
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

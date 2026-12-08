package org.signalmap.data

import android.content.ContentValues
import org.signalmap.collect.QualityGate
import org.signalmap.core.Anchor
import org.signalmap.core.CellSample
import org.signalmap.core.PositionFix
import org.signalmap.core.SampleSink
import org.signalmap.core.ServiceSample
import org.signalmap.core.WifiSample
import org.signalmap.engine.MetricPoint
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** What the on-phone preview should show. Wi-Fi and cellular are separate targets, one operator at a time. */
sealed class PreviewTarget(val metric: String) {
    data class Wifi(val ssid: String?) : PreviewTarget("wifi_rssi")
    data class Lte(val subId: Int) : PreviewTarget("lte_rsrp")
    data class Nr(val subId: Int) : PreviewTarget("nr_ss_rsrp")
}

/**
 * B's SampleSink: every sample from C's CellSource, A's PositionSource and B's Wi-Fi collectors lands here.
 * Each sample passes the quality gate, is queued, and written to SQLite in one transaction per second.
 * Thread-safe: callers arrive on C's executor, A's main thread and B's handler thread.
 */
class SessionRecorder(
    private val db: SessionDb,
    private val gate: QualityGate,
    val sessionId: String,
    private val elapsedStartMs: Long,
    private val positionJoinMs: Long,
) : SampleSink {
    private val lock = Any()
    private val pending = ArrayList<Pair<String, ContentValues>>()
    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "signalmap-writer") }

    // In-memory copies for the live preview (bounded by the session length; a 1 h walk is ~20 k rows).
    private val fixes = ArrayList<PositionFix>()
    private val wifiConnected = ArrayList<WifiSample>()
    private val servingCells = ArrayList<CellSample>()

    /** Called with the dwell start time (ms) when A's UI starts an S1 stop; the service runs the RTT probe. */
    @Volatile var onDwellStart: ((Long) -> Unit)? = null

    @Volatile var counts = mapOf<String, Int>()
        private set

    init {
        writer.scheduleWithFixedDelay({ flush() }, 1, 1, TimeUnit.SECONDS)
    }

    /** Absolute SystemClock.elapsedRealtime() ms -> ms since session start (the t_ms base of every row). */
    fun sessionMs(elapsedRealtimeMs: Long): Long = elapsedRealtimeMs - elapsedStartMs

    override fun wifi(s: WifiSample) {
        val g = synchronized(lock) { gate.wifi(s) }
        val w = g.sample
        enqueue("wifi", ContentValues().apply {
            put("t_ms", w.tMs); put("src", w.src); put("bssid_h", w.bssidH); put("ssid", w.ssid); put("rssi", w.rssi)
            put("freq_mhz", w.freqMhz); put("tx_mbps", w.txMbps); put("scan_age_ms", w.scanAgeMs)
            put("null_reason", g.nullReason); put("flags", g.flags.joinToString(","))
        })
        if (w.src == "connected" && w.rssi != null && g.flags.isEmpty()) synchronized(lock) { wifiConnected += w }
    }

    override fun cell(s: CellSample) {
        val g = synchronized(lock) { gate.cell(s) }
        val c = g.sample
        enqueue("cell", ContentValues().apply {
            put("t_ms", c.tMs); put("modem_ts_ms", c.modemTsMs); put("sub_id", c.subId); put("mcc_mnc", c.mccMnc)
            put("operator", c.operator); put("rat", c.rat); put("mode", c.mode); put("serving", if (c.serving) 1 else 0)
            put("rsrp", c.rsrp); put("rsrq", c.rsrq); put("sinr", c.sinr); put("ss_rsrp", c.ssRsrp); put("ss_rsrq", c.ssRsrq)
            put("ss_sinr", c.ssSinr); put("pci", c.pci); put("arfcn", c.arfcn); put("band", c.band)
            put("nr_reported", if (c.nrReported) 1 else 0); put("null_reason", g.nullReason); put("flags", g.flags.joinToString(","))
        })
        if (c.serving && g.flags.isEmpty()) synchronized(lock) { servingCells += c }
    }

    override fun service(s: ServiceSample) = enqueue("service", ContentValues().apply {
        put("t_ms", s.tMs); put("sub_id", s.subId); put("state", s.state)
    })

    override fun anchor(a: Anchor) {
        enqueue("anchors", ContentValues().apply {
            put("t_ms", a.tMs); put("x_m", a.xM); put("y_m", a.yM); put("kind", a.kind)
        })
        if (a.kind == "dwell_start") onDwellStart?.invoke(a.tMs)
    }

    override fun position(p: PositionFix) {
        enqueue("positions", ContentValues().apply {
            put("t_ms", p.tMs); put("src", p.src); put("x_m", p.xM); put("y_m", p.yM); put("lat", p.lat); put("lon", p.lon)
            put("acc_m", p.accM?.toDouble()); put("unc_m", p.uncM.toDouble())
        })
        if (p.xM != null && p.yM != null) synchronized(lock) { fixes += p }
    }

    fun probe(tMs: Long, n: Int, ok: Int, rttMedMs: Double?, jitterMs: Double?) = enqueue("probes", ContentValues().apply {
        put("t_ms", tMs); put("n", n); put("ok", ok); put("rtt_med_ms", rttMedMs); put("jitter_ms", jitterMs)
    })

    private fun enqueue(table: String, cv: ContentValues) {
        cv.put("session_id", sessionId)
        synchronized(lock) {
            pending += table to cv
            counts = counts + (table to (counts[table] ?: 0) + 1)
        }
    }

    private fun flush() {
        val batch = synchronized(lock) { ArrayList(pending).also { pending.clear() } }
        db.insertBatch(batch)
    }

    /** Stop the writer, write what is left, mark the session complete. Blocks briefly; call off the main thread. */
    fun finish() {
        writer.shutdown()
        writer.awaitTermination(5, TimeUnit.SECONDS)
        flush()
        db.markEnded(sessionId)
    }

    /** Readings of one target joined to the nearest indoor position fix within the join tolerance. */
    fun previewPoints(target: PreviewTarget): List<MetricPoint> {
        val (fx, samples) = synchronized(lock) {
            ArrayList(fixes) to when (target) {
                is PreviewTarget.Wifi -> wifiConnected.filter { target.ssid == null || it.ssid == target.ssid }.map { it.tMs to it.rssi!!.toDouble() }
                is PreviewTarget.Lte -> servingCells.filter { it.subId == target.subId && it.rat == "LTE" && it.rsrp != null }.map { it.tMs to it.rsrp!!.toDouble() }
                is PreviewTarget.Nr -> servingCells.filter { it.subId == target.subId && it.ssRsrp != null }.map { it.tMs to it.ssRsrp!!.toDouble() }
            }
        }
        if (fx.isEmpty()) return emptyList()
        fx.sortBy { it.tMs }
        val ts = LongArray(fx.size) { fx[it].tMs }
        return samples.mapNotNull { (t, v) ->
            var i = ts.binarySearch(t).let { if (it < 0) -it - 1 else it }.coerceIn(0, ts.size - 1)
            if (i > 0 && abs(ts[i - 1] - t) < abs(ts[i] - t)) i -= 1
            if (abs(ts[i] - t) > positionJoinMs) null else MetricPoint(t, fx[i].xM!!, fx[i].yM!!, v)
        }
    }
}

package org.signalmap.collect

import org.signalmap.core.CellSample
import org.signalmap.core.WifiSample

/** Thresholds for the gate, loaded from contracts/profiles_v1.json ("ranges", "staleness_ms"). */
data class GateProfile(
    val wifiRssi: IntRange,
    val rsrp: IntRange,
    val rsrq: IntRange,
    val sinr: IntRange,
    val cellStaleMs: Long,
    val scanStaleMs: Long,
)

/** A sample plus what the gate found. Bad values are flagged, never silently dropped (doc 03 §C.4). */
data class Gated<T>(val sample: T, val flags: List<String>, val nullReason: String?)

/**
 * Quality gate (pure Kotlin, no Android types, so it is unit-tested on the JVM).
 * - sentinels (Int.MAX_VALUE, RSSI -127, link speed -1) -> null, with a null_reason
 * - range checks -> OUT_OF_RANGE flag (value kept)
 * - staleness: cell modem timestamp older than cellStaleMs, scan older than scanStaleMs -> STALE
 * - duplicates: same source timestamp + same value -> DUPLICATE
 */
class QualityGate(private val p: GateProfile) {
    private val seenScans = HashSet<Pair<String?, Long>>()
    private val seenCells = HashSet<List<Any?>>()

    fun wifi(s: WifiSample): Gated<WifiSample> {
        val flags = mutableListOf<String>()
        val rssi = s.rssi?.takeIf { it != Int.MAX_VALUE && it != WIFI_INVALID_RSSI }
        val clean = s.copy(
            rssi = rssi,
            freqMhz = s.freqMhz?.takeIf { it > 0 && it != Int.MAX_VALUE },
            txMbps = s.txMbps?.takeIf { it > 0 && it != Int.MAX_VALUE },
        )
        if (rssi != null && rssi !in p.wifiRssi) flags += OUT_OF_RANGE
        if (s.src == "scan") {
            if ((s.scanAgeMs ?: 0) > p.scanStaleMs) flags += STALE
            if (!seenScans.add(s.bssidH to s.tMs)) flags += DUPLICATE   // tMs of a scan row = ScanResult.timestamp
        }
        val reason = when {
            rssi != null -> null
            s.rssi != null -> "NOT_REPORTED"                       // a sentinel was mapped to null
            s.src == "connected" && s.ssid == null -> "NO_SERVICE" // not associated with any network
            else -> "NOT_REPORTED"
        }
        return Gated(clean, flags, reason)
    }

    fun cell(s: CellSample): Gated<CellSample> {
        fun ok(v: Int?) = v?.takeIf { it != Int.MAX_VALUE }
        val clean = s.copy(
            rsrp = ok(s.rsrp), rsrq = ok(s.rsrq), sinr = ok(s.sinr),
            ssRsrp = ok(s.ssRsrp), ssRsrq = ok(s.ssRsrq), ssSinr = ok(s.ssSinr),
            pci = ok(s.pci), arfcn = ok(s.arfcn),
        )
        val flags = s.flags.toMutableList()
        fun range(v: Int?, r: IntRange) { if (v != null && v !in r && OUT_OF_RANGE !in flags) flags += OUT_OF_RANGE }
        range(clean.rsrp, p.rsrp); range(clean.ssRsrp, p.rsrp)
        range(clean.rsrq, p.rsrq); range(clean.ssRsrq, p.rsrq)
        range(clean.sinr, p.sinr); range(clean.ssSinr, p.sinr)
        val modem = s.modemTsMs
        if (modem != null && s.tMs - modem > p.cellStaleMs && STALE !in flags) flags += STALE
        if (modem != null && !seenCells.add(listOf(s.subId, modem, clean.rsrp, clean.ssRsrp)) && DUPLICATE !in flags) flags += DUPLICATE
        val reason = when {
            clean.rsrp != null || clean.ssRsrp != null -> null
            s.rsrp == Int.MAX_VALUE || s.ssRsrp == Int.MAX_VALUE -> "NOT_REPORTED"
            s.rat == "NR" && !s.nrReported -> "NOT_REPORTED"
            s.rat == "GSM" || s.rat == "WCDMA" -> "NOT_SUPPORTED_RAT"
            else -> "NOT_REPORTED"
        }
        return Gated(clean, flags, reason)
    }

    companion object {
        const val OUT_OF_RANGE = "OUT_OF_RANGE"
        const val STALE = "STALE"
        const val DUPLICATE = "DUPLICATE"
        const val SUSPECT_CONSTANT = "SUSPECT_CONSTANT"
        const val WIFI_INVALID_RSSI = -127
    }
}

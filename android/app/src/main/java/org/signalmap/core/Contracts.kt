package org.signalmap.core

// Shared contracts (docs/08 §8.1). Change only with A + B + C agreeing.
// tMs = ms since session start (elapsedRealtime base). Missing value = null, never 0.

data class WifiSample(val tMs: Long, val src: String /*connected|scan*/, val bssidH: String?, val ssid: String?,
                      val rssi: Int?, val freqMhz: Int?, val txMbps: Int?, val scanAgeMs: Long?)
data class CellSample(val tMs: Long, val modemTsMs: Long?, val subId: Int, val mccMnc: String?, val operator: String?,
                      val rat: String /*LTE|NR|GSM|WCDMA*/, val mode: String /*NR_SA|NR_NSA|LTE|2G*/, val serving: Boolean,
                      val rsrp: Int?, val rsrq: Int?, val sinr: Int?, val ssRsrp: Int?, val ssRsrq: Int?, val ssSinr: Int?,
                      val pci: Int?, val arfcn: Int?, val band: String?, val nrReported: Boolean, val flags: List<String>)
data class ServiceSample(val tMs: Long, val subId: Int, val state: String /*IN_SERVICE|OUT_OF_SERVICE|EMERGENCY_ONLY|POWER_OFF*/)
data class Anchor(val tMs: Long, val xM: Double, val yM: Double, val kind: String /*tap|dwell_start|dwell_end*/)
data class PositionFix(val tMs: Long, val src: String /*tap|interp|gps*/, val xM: Double?, val yM: Double?,
                       val lat: Double?, val lon: Double?, val accM: Float?, val uncM: Float)

interface SampleSink { fun wifi(s: WifiSample); fun cell(s: CellSample); fun service(s: ServiceSample);
                       fun anchor(a: Anchor); fun position(p: PositionFix) }      // implemented by B
interface CellSource { fun start(sink: SampleSink); fun stop(); fun subscriptions(): List<Pair<Int, String>> } // by C
interface PositionSource { fun start(sink: SampleSink); fun stop(); fun tap(xM: Double, yM: Double) }        // by A

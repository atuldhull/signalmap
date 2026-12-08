package org.signalmap.collect

import android.os.SystemClock
import org.signalmap.data.SessionRecorder
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * Performance probe (doc 07 §6): 5 small HTTP requests to the laptop's /ping over the Wi-Fi network at each S1 stop.
 * Records median RTT, jitter (SD) and how many succeeded. Feeds PERF_SUSPECT. Never M-Lab (NDT7 publishes the IP).
 */
class PerfProbe(private val baseUrl: String, private val wifi: WifiCollector, private val recorder: SessionRecorder) {
    private val exec: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "signalmap-probe") }

    fun runAt(tMs: Long) {
        exec.execute {
            val net = wifi.network ?: return@execute          // probes measure the Wi-Fi path only
            val rtts = ArrayList<Double>()
            repeat(N) {
                val t0 = SystemClock.elapsedRealtimeNanos()
                val ok = runCatching {
                    val c = net.openConnection(URL(baseUrl.trimEnd('/') + "/ping")) as HttpURLConnection
                    c.connectTimeout = TIMEOUT_MS
                    c.readTimeout = TIMEOUT_MS
                    c.useCaches = false
                    c.setRequestProperty("Connection", "close")    // each probe includes the TCP handshake
                    val code = c.responseCode
                    c.inputStream.use { it.readBytes() }
                    c.disconnect()
                    code == 200
                }.getOrDefault(false)
                if (ok) rtts += (SystemClock.elapsedRealtimeNanos() - t0) / 1e6
            }
            val med = rtts.sorted().let { s -> if (s.isEmpty()) null else if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }
            val jitter = if (rtts.size >= 2) rtts.average().let { m -> sqrt(rtts.sumOf { (it - m) * (it - m) } / (rtts.size - 1)) } else null
            recorder.probe(tMs, N, rtts.size, med, jitter)
        }
    }

    fun stop() = exec.shutdown()

    companion object {
        const val N = 5
        const val TIMEOUT_MS = 2_000
    }
}

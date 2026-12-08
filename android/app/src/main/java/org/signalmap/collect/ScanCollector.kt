package org.signalmap.collect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import org.signalmap.core.SampleSink
import org.signalmap.core.WifiSample
import org.signalmap.data.Hasher

/**
 * Wi-Fi scan layer (doc 07 §1-2): passive SCAN_RESULTS_AVAILABLE broadcasts are the main source; active scans are a
 * bonus within the platform budget (4 per 2 min in the foreground when throttling is on). BSSIDs are HMAC-hashed
 * before storage. The co-channel count (APs >= -82 dBm on the connected channel) is computed by the laptop engine.
 */
class ScanCollector(
    private val ctx: Context,
    private val sink: SampleSink,
    private val clock: (Long) -> Long,          // elapsedRealtime ms -> session ms
    private val handler: Handler,
    private val hasher: Hasher,
    throttleDisabled: Boolean?,
) {
    private val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)
    private val intervalMs = if (throttleDisabled == true) 10_000L else THROTTLED_INTERVAL_MS
    private var lastResultUs = 0L
    private var running = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = collect()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            @Suppress("DEPRECATION")
            runCatching { wm.startScan() }   // returns false when throttled; passive results still arrive
            handler.postDelayed(this, intervalMs)
        }
    }

    fun start() {
        running = true
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ctx.registerReceiver(receiver, filter, null, handler)
        }
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        runCatching { ctx.unregisterReceiver(receiver) }
    }

    @Suppress("DEPRECATION")
    private fun collect() {
        val results = runCatching { wm.scanResults }.getOrNull() ?: return
        val nowMs = SystemClock.elapsedRealtime()
        val fresh = results.filter { it.timestamp > lastResultUs }   // skip cached rows already stored
        if (fresh.isEmpty()) return
        lastResultUs = fresh.maxOf { it.timestamp }
        for (r in fresh) {
            val seenMs = r.timestamp / 1000                            // ScanResult.timestamp: µs since boot
            sink.wifi(WifiSample(clock(seenMs), "scan", hasher.hash(r.BSSID),
                WifiCollector.cleanSsid(r.SSID), r.level, r.frequency, null, nowMs - seenMs))
        }
    }

    companion object {
        const val THROTTLED_INTERVAL_MS = 30_000L   // 4 scans per 2 minutes
    }
}

package org.signalmap.collect

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.SystemClock
import org.signalmap.core.SampleSink
import org.signalmap.core.WifiSample
import org.signalmap.data.Hasher

/**
 * Connected-AP RSSI (doc 07 §2): NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) for connect / disconnect / BSSID, and
 * a 1 s ticker reading WifiInfo. A row is stored when the value changes and repeated at least every REPEAT_MS while it
 * does not, so a steady signal still lands next to every position fix (the laptop joins samples to positions within
 * 1 s). After a disconnect during the walk, the "not connected" row repeats the same way (outage evidence along the
 * path); a phone that never joined Wi-Fi records nothing. Held as a field of SurveyService (callbacks need strong
 * references).
 */
class WifiCollector(
    ctx: Context,
    private val sink: SampleSink,
    private val clock: (Long) -> Long,          // elapsedRealtime ms -> session ms
    private val handler: Handler,
    private val hasher: Hasher,
) {
    private val cm = ctx.getSystemService(ConnectivityManager::class.java)
    private val wm = ctx.applicationContext.getSystemService(WifiManager::class.java)

    @Volatile private var identity: WifiInfo? = null   // from the callback: carries BSSID / SSID
    @Volatile var network: Network? = null              // the Wi-Fi network, for the RTT probe
        private set
    @Volatile var currentSsid: String? = null          // last SSID seen this walk (the session's Wi-Fi target)
        private set
    private var last: List<Any?>? = null
    private var lastEmitMs = 0L
    private var everConnected = false
    private var running = false

    private val callback = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
        override fun onCapabilitiesChanged(n: Network, caps: NetworkCapabilities) = onCaps(n, caps)
        override fun onLost(n: Network) = onLostNet(n)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!running) return
            read()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun onCaps(n: Network, caps: NetworkCapabilities) {
        (caps.transportInfo as? WifiInfo)?.let { identity = it }
        network = n
    }

    private fun onLostNet(n: Network) {
        if (n != network) return
        network = null
        identity = null
        handler.post { emit(null, null, null, null, null) }   // "not connected" row: outage evidence for Wi-Fi
    }

    fun start() {
        running = true
        cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback, handler)
        handler.post(tick)
    }

    fun stop() {
        running = false
        handler.removeCallbacks(tick)
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    @Suppress("DEPRECATION")
    private fun read() {
        if (network == null) {
            if (everConnected) emit(null, null, null, null, null)   // still disconnected: keep the outage evidence coming
            return
        }
        // getConnectionInfo() is deprecated but supported ("apps can continue using this API"); it has the freshest RSSI.
        val poll = runCatching { wm.connectionInfo }.getOrNull()
        val id = identity ?: poll
        val ssid = cleanSsid(id?.ssid) ?: cleanSsid(poll?.ssid)
        val bssid = id?.bssid ?: poll?.bssid
        val info = poll ?: id ?: return
        emit(hasher.hash(bssid), ssid, info.rssi, info.frequency, info.txLinkSpeedMbps)
    }

    private fun emit(bssidH: String?, ssid: String?, rssi: Int?, freq: Int?, tx: Int?) {
        val key = listOf(bssidH, ssid, rssi, freq, tx)
        val now = SystemClock.elapsedRealtime()
        if (!due(key != last, now - lastEmitMs)) return
        last = key
        lastEmitMs = now
        if (rssi != null) everConnected = true
        if (ssid != null) currentSsid = ssid   // keep the last network seen: a walk ending disconnected still names it
        sink.wifi(WifiSample(clock(now), "connected", bssidH, ssid,
            rssi, freq, tx?.takeIf { it != WifiInfo.LINK_SPEED_UNKNOWN }, null))
    }

    companion object {
        const val TICK_MS = 1_000L
        const val REPEAT_MS = 2_000L

        /** Store a row when the reading changed, or when the last row is REPEAT_MS old. */
        fun due(changed: Boolean, sinceLastMs: Long): Boolean = changed || sinceLastMs >= REPEAT_MS

        @Suppress("DEPRECATION")
        fun cleanSsid(raw: String?): String? {
            if (raw == null || raw == WifiManager.UNKNOWN_SSID) return null
            return raw.removeSurrounding("\"").takeIf { it.isNotEmpty() }
        }
    }
}

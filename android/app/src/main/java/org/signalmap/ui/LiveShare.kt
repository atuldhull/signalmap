package org.signalmap.ui

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.signalmap.core.WifiSample
import java.net.HttpURLConnection
import java.net.URL

/**
 * "Share live readings": posts the live meter's values to the laptop once a second (web/SERVER_API.md,
 * POST /live) so the dashboard can show this phone live. Off at every app start. Simulated readings are never sent.
 */
object LiveShare {
    var enabled by mutableStateOf(false)
    var status by mutableStateOf("")
}

/** The POST /live body: network names and signal values only (no BSSID, cell ID or phone identifiers). */
fun livePayload(device: String, tMs: Long, wifi: WifiSample?, cells: List<ChipInfo>): JSONObject = JSONObject().apply {
    put("device", device)
    put("t_ms", tMs)
    put("wifi", wifi?.let { JSONObject().put("ssid", it.ssid ?: JSONObject.NULL).put("rssi", it.rssi ?: JSONObject.NULL) } ?: JSONObject.NULL)
    put("cells", JSONArray(cells.map {
        JSONObject().put("operator", it.title).put("mode", it.badge ?: JSONObject.NULL).put("dbm", it.value ?: JSONObject.NULL).put("note", it.detail)
    }))
}

@Composable
fun LiveShareDriver() {
    val ctx = LocalContext.current
    LaunchedEffect(LiveShare.enabled) {
        if (!LiveShare.enabled) { LiveShare.status = ""; return@LaunchedEffect }
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val profile = Profile.get(ctx)
        val subs = AppGraph.cell.subscriptions()
        while (true) {
            val addr = parseLaptopAddr(prefs.getString(KEY_LAPTOP, "") ?: "")
            LiveShare.status = when {
                addr == null -> "Save the laptop address above first."
                Sim.enabled -> "Paused: simulated readings are never sent."
                else -> {
                    val cells = Live.cells.keys.sorted().map { id -> cellChip(id, subs.firstOrNull { it.first == id }?.second, Live.cells[id], profile) }
                    val body = livePayload(Build.MODEL, System.currentTimeMillis(), Live.wifi, cells).toString()
                    if (withContext(Dispatchers.IO) { post("http://$addr/live", body) }) "Sharing with $addr" else "The laptop at $addr is not answering."
                }
            }
            delay(1000)
        }
    }
}

private fun post(url: String, body: String): Boolean = runCatching {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 1500; c.readTimeout = 1500
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toByteArray()) }
        c.responseCode in 200..299
    } finally { c.disconnect() }
}.getOrDefault(false)

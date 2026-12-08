package org.signalmap.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.graphics.Color
import org.signalmap.core.*
import org.signalmap.position.GpsVerdict
import org.signalmap.position.gpsVerdict

/** Latest readings for the live view. Written from sampling threads, read by Compose. */
object Live {
    var wifi by mutableStateOf<WifiSample?>(null)
    val cells = mutableStateMapOf<Int, CellSample>()   // serving cell per SIM (subId)
    var selected by mutableStateOf("wifi")              // radio shown in the meter: "wifi" or "sim<subId>"
    var levelNow: () -> Level? = { null }               // reads its level right now; colours the walked route
    val track = mutableStateListOf<TrackPt>()           // this outdoor walk's accepted GPS fixes
}

/** One accepted GPS fix, painted with the live level at that moment; [flagged] = accuracy 8–15 m. */
data class TrackPt(val lat: Double, val lon: Double, val color: Color?, val flagged: Boolean)

private val main by lazy { Handler(Looper.getMainLooper()) }   // lazy: keeps JVM unit tests free of Looper

/** Passes every sample on to [inner] and keeps the latest values for the live view. */
class LiveTee(private val inner: SampleSink) : SampleSink {
    override fun wifi(s: WifiSample) { if (s.src == "connected") Live.wifi = s; inner.wifi(s) }
    override fun cell(s: CellSample) { if (s.serving) Live.cells[s.subId] = s; inner.cell(s) }
    override fun service(s: ServiceSample) = inner.service(s)
    override fun anchor(a: Anchor) = inner.anchor(a)
    override fun position(p: PositionFix) {
        if (p.src == "gps" && p.lat != null && p.lon != null) {   // GPS arrives on its own thread: hop to main
            val flagged = gpsVerdict(p.accM) == GpsVerdict.FLAG
            main.post { Live.track += TrackPt(p.lat, p.lon, Live.levelNow()?.color, flagged) }
        }
        inner.position(p)
    }
}

/** What one chip shows; pure so it can be unit-tested. */
data class ChipInfo(val title: String, val badge: String?, val value: Int?, val level: Level?, val detail: String)

fun wifiChip(w: WifiSample?, p: Profile) = ChipInfo(
    "Wi-Fi", null, w?.rssi, w?.rssi?.let { level(it, p.wifi) },
    when { w == null -> "not connected"; w.rssi == null -> "${w.ssid ?: "connected"} · no reading"; else -> w.ssid ?: "connected" },
)

fun cellChip(subId: Int, name: String?, c: CellSample?, p: Profile): ChipInfo {
    val who = c?.operator ?: name ?: "SIM $subId"
    if (c == null) return ChipInfo(who, null, null, null, "waiting for signal")
    val nr = c.ssRsrp
    val v = nr ?: c.rsrp
    val lvl = v?.let { level(it, if (nr != null) p.nr else p.lte) }
    val detail = when {
        c.mode == "NR_NSA" && !c.nrReported -> "4G anchor · 5G hidden by phone"
        nr != null -> "5G SS-RSRP"
        v != null -> "RSRP"
        else -> "no reading"
    }
    return ChipInfo(who, modeLabel(c.mode), v, lvl, detail)
}

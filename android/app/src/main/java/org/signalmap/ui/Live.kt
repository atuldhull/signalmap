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
import org.signalmap.core.*

/** Latest readings for the live view. Written from sampling threads, read by Compose. */
object Live {
    var wifi by mutableStateOf<WifiSample?>(null)
    val cells = mutableStateMapOf<Int, CellSample>()   // serving cell per SIM (subId)
}

/** Passes every sample on to [inner] and keeps the latest values for the live view. */
class LiveTee(private val inner: SampleSink) : SampleSink {
    override fun wifi(s: WifiSample) { if (s.src == "connected") Live.wifi = s; inner.wifi(s) }
    override fun cell(s: CellSample) { if (s.serving) Live.cells[s.subId] = s; inner.cell(s) }
    override fun service(s: ServiceSample) = inner.service(s)
    override fun anchor(a: Anchor) = inner.anchor(a)
    override fun position(p: PositionFix) = inner.position(p)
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

/** Live readings as chips: Wi-Fi first, then one chip per SIM. Wi-Fi and cellular never share a scale. */
@Composable
fun LiveStrip() {
    val profile = Profile.get(LocalContext.current)
    val subs = remember { AppGraph.cell.subscriptions() }
    val ids = (subs.map { it.first } + Live.cells.keys).distinct()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SignalChip(wifiChip(Live.wifi, profile))
        if (ids.isEmpty()) SignalChip(ChipInfo("Mobile", null, null, null, "no SIM data yet"))
        ids.forEach { id -> SignalChip(cellChip(id, subs.firstOrNull { it.first == id }?.second, Live.cells[id], profile)) }
    }
}

@Composable
private fun SignalChip(c: ChipInfo) {
    Surface(
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).background(c.level?.color ?: MaterialTheme.colorScheme.outlineVariant, CircleShape))
            Spacer(Modifier.width(10.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (c.badge != null) {
                        Spacer(Modifier.width(6.dp))
                        Surface(shape = RoundedCornerShape(6.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(c.badge, Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                    }
                    if (c.value != null) {
                        Spacer(Modifier.width(8.dp))
                        Text("${c.value} dBm", style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(listOfNotNull(c.level?.label, c.detail).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

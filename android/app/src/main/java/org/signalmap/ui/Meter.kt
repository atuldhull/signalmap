package org.signalmap.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val WEAK_LEVELS = setOf(Level.POOR, Level.BAD, Level.LIMITED)

/** Scale range of the ribbon, same as the web dashboard. */
fun scaleRange(b: Bands): ClosedFloatingPointRange<Float> =
    if (b.unusable != null) (b.unusable - 15f)..(b.excellent + 27f) else (b.fair - 20f)..(b.excellent + 25f)

/** One entry per radio (Wi-Fi, then each SIM), from the current [Live] values. */
private fun readings(profile: Profile, subs: List<Pair<Int, String>>): List<Pair<String, ChipInfo>> {
    val ids = (subs.map { it.first } + Live.cells.keys).distinct().sorted()
    return listOf("wifi" to wifiChip(Live.wifi, profile)) +
        ids.map { id -> "sim$id" to cellChip(id, subs.firstOrNull { it.first == id }?.second, Live.cells[id], profile) }
}

private fun List<Pair<String, ChipInfo>>.chosen() = firstOrNull { it.first == Live.selected } ?: first()

/**
 * The live instrument: pick a radio, read its value in big type, and watch the needle on the same
 * signal ribbon the dashboard uses. Walking into a weak area gives a haptic bump and a red rim.
 */
@Composable
fun SignalMeter(surveying: Boolean) {
    val profile = Profile.get(LocalContext.current)
    val subs = remember { AppGraph.cell.subscriptions() }
    val options = readings(profile, subs)
    val (key, info) = options.chosen()
    val bands = if (key == "wifi") profile.wifi else profile.lte    // LTE and NR share the TRAI cut-offs
    val weak = info.level in WEAK_LEVELS
    SideEffect { Live.levelNow = { readings(profile, subs).chosen().second.level } }

    val haptic = LocalHapticFeedback.current
    var wasWeak by remember { mutableStateOf(false) }
    LaunchedEffect(weak) {
        if (weak && !wasWeak && surveying) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        wasWeak = weak
    }
    val rim by animateColorAsState(if (weak) RecordRed else MaterialTheme.colorScheme.outlineVariant, label = "rim")

    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(if (weak) 2.dp else 1.dp, rim),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 12.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { (k, o) -> RadioPill(o, selected = k == key) { Live.selected = k } }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(info.value?.toString() ?: "—", fontSize = 44.sp, fontWeight = FontWeight.SemiBold, lineHeight = 44.sp)
                Text(" dBm", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 5.dp))
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 4.dp)) {
                    Text(if (weak && surveying) "Weak signal here" else info.level?.label ?: "No reading",
                        fontWeight = FontWeight.SemiBold, color = if (weak) RecordRed else MaterialTheme.colorScheme.onSurface)
                    Text(info.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End)
                }
            }
            Spacer(Modifier.height(8.dp))
            Ribbon(bands, info.value)
        }
    }
}

@Composable
private fun RadioPill(o: ChipInfo, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (selected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(o.level?.color ?: Color(0xFFB8BEC6), CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(o.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            if (o.badge != null) Text("  ${o.badge}", style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** The signal scale with threshold bands, and a needle on a soft spring, like a physical meter. */
@Composable
fun Ribbon(b: Bands, value: Int?) {
    val range = scaleRange(b)
    val span = range.endInclusive - range.start
    val target = value?.let { ((it - range.start) / span).coerceIn(0f, 1f) } ?: 0f
    val frac by animateFloatAsState(target, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow), label = "needle")
    val edges = listOfNotNull(range.start, b.unusable?.toFloat(), b.fair.toFloat(), b.good.toFloat(), b.excellent.toFloat(), range.endInclusive)
    val colors = if (b.unusable != null) listOf(Level.BAD, Level.POOR, Level.FAIR, Level.GOOD, Level.EXCELLENT)
                 else listOf(Level.LIMITED, Level.FAIR, Level.GOOD, Level.EXCELLENT)
    val needle = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.fillMaxWidth().height(22.dp)) {
        val barTop = 5.dp.toPx(); val barH = size.height - 10.dp.toPx()
        edges.zipWithNext().forEachIndexed { i, (a, z) ->
            val x0 = (a - range.start) / span * size.width; val x1 = (z - range.start) / span * size.width
            drawRect(colors[i].color, Offset(x0, barTop), Size(x1 - x0, barH))
        }
        if (value != null) {
            val x = frac * size.width
            drawRoundRect(needle, Offset(x - 2.dp.toPx(), 0f), Size(4.dp.toPx(), size.height), CornerRadius(2.dp.toPx()))
        }
    }
}

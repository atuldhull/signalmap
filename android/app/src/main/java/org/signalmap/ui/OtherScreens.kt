package org.signalmap.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import org.signalmap.collect.SurveyConfig
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) }
}

@Composable
fun WalksScreen() {
    val fmt = remember { SimpleDateFormat("EEE d MMM · HH:mm", Locale.getDefault()) }
    if (AppGraph.walks.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("No walks yet", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text("Finished walks from this session appear here.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(AppGraph.walks) { w ->
            SectionCard {
                WalkPreview(w)
                Text(fmt.format(Date(w.startedAt)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                val s = w.durationMs / 1000
                Text("%d:%02d min, %s".format(s / 60, s % 60, if (w.track.isNotEmpty()) "${w.track.size} GPS fixes" else "${w.taps.size} taps"), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
fun SettingsScreen() {
    val prefs = LocalContext.current.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    var addr by remember { mutableStateOf(prefs.getString(KEY_LAPTOP, "") ?: "") }
    var saved by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionCard {
            Text("Laptop connection", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("Walks are sent to the analysis laptop on the same Wi-Fi or hotspot.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            val valid = addr.isEmpty() || parseLaptopAddr(addr) != null
            OutlinedTextField(addr, { addr = it.trim(); saved = false }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Laptop address") }, placeholder = { Text("192.168.43.10:8000") }, isError = !valid,
                supportingText = if (valid) null else ({ Text("Use the form address:port, for example 192.168.43.10:8000") }))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = valid, onClick = { prefs.edit { putString(KEY_LAPTOP, addr) }; saved = true }) { Text("Save") }
                if (saved) {
                    Spacer(Modifier.width(12.dp))
                    Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text("Saved", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Simulated readings", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("Shows made-up values in the live meter to try the app. Never saved or sent.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = Sim.enabled, onCheckedChange = { Sim.enabled = it })
            }
        }
        SectionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Share live readings", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("Sends this phone's current Wi-Fi and mobile signal to the laptop once a second, so the dashboard shows it live. Network names and signal values only.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = LiveShare.enabled, onCheckedChange = { LiveShare.enabled = it })
            }
            if (LiveShare.status.isNotEmpty()) Text(LiveShare.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        val ctx = LocalContext.current
        if (SurveyConfig.scanThrottleDisabled(ctx) != true) SectionCard {
            Text("Wi-Fi scan throttling is on", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("Android allows 4 Wi-Fi scans per 2 minutes, so other access points are seen only now and then. " +
                "The network you are connected to is still read every second. For denser Wi-Fi maps, turn off " +
                "Developer options → Wi-Fi scan throttling.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = {
                runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
            }) { Text("Open Developer options") }
        }
        SectionCard {
            Text("About", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text("Thresholds: profile v1 (Wi-Fi: Cisco/Mist; cellular: TRAI 2026)", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Small picture of the plan with the walked route. */
@Composable
private fun WalkPreview(w: WalkInfo) {
    if (w.track.isNotEmpty()) return TrackPreview(w.track)
    val plan = w.plan ?: return
    val teal = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val k = minOf(size.width / plan.width, size.height / plan.height)
        val ox = (size.width - plan.width * k) / 2; val oy = (size.height - plan.height * k) / 2
        drawRect(PlanSheet, Offset(ox.toFloat(), oy.toFloat()), androidx.compose.ui.geometry.Size((plan.width * k).toFloat(), (plan.height * k).toFloat()))
        drawImage(plan, dstOffset = IntOffset(ox.toInt(), oy.toInt()), dstSize = IntSize((plan.width * k).toInt(), (plan.height * k).toInt()),
            alpha = 0.75f, colorFilter = PlanInvert, blendMode = androidx.compose.ui.graphics.BlendMode.Screen)
        val pts = w.taps.map { Offset((ox + it.x * k).toFloat(), (oy + it.y * k).toFloat()) }
        pts.zipWithNext { a, b -> drawLine(teal, a, b, 3.dp.toPx(), cap = StrokeCap.Round) }
        pts.forEach { drawCircle(teal, 3.5.dp.toPx(), it) }
    }
}

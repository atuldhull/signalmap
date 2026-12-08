package org.signalmap.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.signalmap.floorplan.FloorPlanScreen
import org.signalmap.floorplan.FloorState
import org.signalmap.position.GpsPositionSource

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppGraph.initialize(applicationContext)
        enableEdgeToEdge()
        if (AppGraph.gps == null) AppGraph.gps = GpsPositionSource(applicationContext)
        setContent { SignalMapTheme { App() } }
    }
}

private val TABS = listOf<Pair<String, ImageVector>>("Indoor" to Icons.Filled.Home, "Outdoor" to Icons.Filled.Place, "Walks" to Icons.AutoMirrored.Filled.List, "Settings" to Icons.Filled.Settings)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(hasPreciseLocation(ctx)) }
    var tab by remember { mutableIntStateOf(0) }
    SimDriver()
    LiveShareDriver()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("SignalMap", fontWeight = FontWeight.Bold) },
                actions = {
                    if (Sim.enabled) SimPill()
                    if (AppGraph.surveying) RecordingPill(AppGraph.startedAt)
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = {
            if (granted) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                TABS.forEachIndexed { i, (t, icon) ->
                    NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(t) })
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            when {
                !granted -> PermissionScreen { granted = true }
                tab == 0 -> Column {
                    SignalMeter(AppGraph.surveying)
                    if (Live.wifi == null && Live.cells.isEmpty() && !Sim.enabled && !AppGraph.surveying) NoReadingsHint()
                    FloorPlanScreen(
                        surveying = AppGraph.surveying && !AppGraph.outdoor,
                        onToggleSurvey = { if (!AppGraph.surveying) AppGraph.startSurvey() else if (!AppGraph.outdoor) AppGraph.stopSurvey() },
                        onTap = { x, y ->
                            AppGraph.position.tap(x, y)
                            if (Sim.enabled) Sim.tick(x)        // the made-up reading follows the tap at once
                            FloorState.tapColors += Live.levelNow()?.color
                        },
                        onDwellStart = AppGraph.position::dwellStart,
                        onDwellEnd = { AppGraph.position.dwellEnd() },
                    )
                }
                tab == 1 -> OutdoorScreen()
                tab == 2 -> WalksScreen()
                else -> SettingsScreen()
            }
        }
    }
}

/** Shown while nothing is being measured (an emulator, or a phone without the readers): offers made-up readings. */
@Composable
private fun NoReadingsHint() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Readings start when you start a walk.", Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { Sim.enabled = true }) { Text("Try simulated readings") }
    }
}

@Composable
private fun SimPill() {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer, modifier = Modifier.padding(end = 8.dp)) {
        Text("Simulated", Modifier.padding(horizontal = 10.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

@Composable
private fun RecordingPill(startedAt: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startedAt) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val s = ((now - startedAt) / 1000).coerceAtLeast(0)
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.padding(end = 12.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(RecordRed, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text("REC %d:%02d".format(s / 60, s % 60), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onErrorContainer, fontWeight = FontWeight.SemiBold)
        }
    }
}

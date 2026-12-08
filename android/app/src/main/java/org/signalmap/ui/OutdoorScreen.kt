package org.signalmap.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.signalmap.position.GPS_FLAG_M
import org.signalmap.position.GPS_REJECT_M
import kotlin.math.cos

// OpenFreeMap: free vector tiles, no key, no bulk download (doc 09 §4.7). Attribution comes with the style.
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val SRC = "walk"
private val NO_READING = Color(0xFF7D8399)

/** Outdoor walk: GPS fixes on a street map, each dot painted with the live signal level at that moment. */
@Composable
fun OutdoorScreen() {
    val mine = AppGraph.surveying && AppGraph.outdoor
    var note by remember { mutableStateOf("Outdoors only. Indoors, GPS can be tens of metres off and does not know the floor.") }
    Column(Modifier.fillMaxSize()) {
        SignalMeter(mine)
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
            Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxSize()) {
                TrackMap(Live.track, follow = mine, modifier = Modifier.fillMaxSize())
            }
            Column(Modifier.align(Alignment.TopStart).padding(12.dp)) {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 2.dp) {
                    Text(if (mine) gpsLine() else note, Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 280.dp),
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp)) {
                when {
                    mine -> ExtendedFloatingActionButton(onClick = { AppGraph.stopSurvey(); note = "Walk saved" },
                        containerColor = RecordRed, contentColor = Color.White,
                        icon = { Icon(Icons.Filled.Check, null) }, text = { Text("Finish") })
                    AppGraph.surveying -> Text("An indoor walk is running. Finish it first.", Modifier
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(12.dp)).padding(12.dp))
                    else -> ExtendedFloatingActionButton(onClick = {
                        note = if (AppGraph.startSurvey(outdoor = true)) "" else "Outdoor walks need precise location. Allow it in the phone's settings."
                    }, containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White,
                        icon = { Icon(Icons.Filled.PlayArrow, null) }, text = { Text("Start outdoor walk") })
                }
            }
        }
    }
}

/** Live GPS quality for the running walk, refreshed every second. */
@Composable
private fun gpsLine(): String {
    var line by remember { mutableStateOf("Waiting for a GPS fix…") }
    LaunchedEffect(Unit) {
        while (true) {
            val g = AppGraph.gps
            val acc = g?.lastFix?.accM
            line = when {
                g == null || acc == null -> "Waiting for a GPS fix… Stand in the open for a moment."
                else -> "Accuracy %.0f m%s. %d fixes kept, %d marked uncertain (%.0f–%.0f m), %d dropped (over %.0f m)."
                    .format(acc, if (acc > GPS_FLAG_M) ", uncertain" else "", g.kept, g.flagged, GPS_FLAG_M, GPS_REJECT_M, g.rejected, GPS_REJECT_M)
            }
            delay(1000)
        }
    }
    return line
}

private fun hex(c: Color?) = "#%06X".format((c ?: NO_READING).toArgb() and 0xFFFFFF)

@Composable
private fun TrackMap(track: List<TrackPt>, follow: Boolean, modifier: Modifier) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapLibre.getInstance(ctx); MapView(ctx).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)   // replays START/RESUME if the screen is already showing
        onDispose {
            lifecycle.removeObserver(obs)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            map = m
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.setStyle(Style.Builder().fromUri(STYLE_URL)) { s ->
                s.addSource(GeoJsonSource(SRC))
                s.addLayer(CircleLayer(SRC, SRC).withProperties(
                    circleRadius(6.5f), circleColor(Expression.get("color")), circleOpacity(Expression.get("op")),
                    circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)))
                style = s
            }
        }
    }
    LaunchedEffect(style, track.size) {
        val s = style ?: return@LaunchedEffect
        s.getSourceAs<GeoJsonSource>(SRC)?.setGeoJson(FeatureCollection.fromFeatures(track.map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
                addStringProperty("color", hex(p.color)); addNumberProperty("op", if (p.flagged) 0.45 else 1.0)
            }
        }))
        val last = track.lastOrNull()
        if (follow && last != null) map?.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(last.lat, last.lon), 17.0), 600)
    }
    AndroidView(factory = { mapView }, modifier = modifier.clip(RoundedCornerShape(20.dp)))
}

/** Small preview of an outdoor walk for the Walks list (flat projection, fine for a few hundred metres). */
@Composable
fun TrackPreview(track: List<TrackPt>) {
    val ink = MaterialTheme.colorScheme.onSurface
    Canvas(Modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        val k0 = cos(Math.toRadians(track.first().lat))
        val xs = track.map { it.lon * k0 }; val ys = track.map { -it.lat }
        val spanX = (xs.max() - xs.min()).coerceAtLeast(1e-6); val spanY = (ys.max() - ys.min()).coerceAtLeast(1e-6)
        val pad = 12.dp.toPx()
        val k = minOf((size.width - 2 * pad) / spanX, (size.height - 2 * pad) / spanY)
        val ox = (size.width - spanX * k) / 2; val oy = (size.height - spanY * k) / 2
        val pts = track.indices.map { Offset((ox + (xs[it] - xs.min()) * k).toFloat(), (oy + (ys[it] - ys.min()) * k).toFloat()) }
        pts.zipWithNext { a, b -> drawLine(ink.copy(alpha = 0.25f), a, b, 2.dp.toPx(), cap = StrokeCap.Round) }
        pts.forEachIndexed { i, o ->
            drawCircle(track[i].color ?: NO_READING, 3.5.dp.toPx(), o, alpha = if (track[i].flagged) 0.45f else 1f)
            drawCircle(Color.White, 3.5.dp.toPx(), o, style = Stroke(1.dp.toPx()))
        }
    }
}

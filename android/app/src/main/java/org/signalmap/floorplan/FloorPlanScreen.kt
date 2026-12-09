package org.signalmap.floorplan

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.signalmap.collect.SurveyRuntime
import org.signalmap.engine.GridPreview
import kotlin.math.roundToInt
import android.net.Uri
import org.signalmap.ui.PlanInvert
import org.signalmap.ui.PlanSheet

private val TAP_COLOR = Color(0xFF1B1F3B)
private val PENDING_COLOR = Color(0xFFD7191C)
private val AREA_COLOR = Color(0xFF2C7BB6)
private val WALL_COLOR = Color(0xFFEEE9DF)
private val ROOM_COLOR = Color(0xFFB2A1E0)
const val DWELL_S = 10
private const val RMSE_WARN_M = 1.0
private const val GRID_M = 2.0
private val GRID_COLOR = Color(0x14EEE9DF)
private const val HEAT_ALPHA = 0.6f

/** B's on-device preview grid for the radio shown in the meter, with the colour for a value. */
class HeatLayer(val grid: GridPreview, val color: (Float) -> Color)

private enum class Tool(val hint: String) {
    NONE(""),
    SCALE("Tap two points a known distance apart"),
    REF("Tap a point whose position you know (metres from your origin corner). Add ≥ 4 for an error estimate, then Done"),
    AREA("Tap the corners of the walkable area, then Done"),
    WALL("Tap both ends of each wall. Done when finished"),
    ROOM("Tap the corners of one room, then Done"),
}

/**
 * Floor-plan screen: load a plan, pan/zoom, calibrate (2-point scale or ≥ 3-point affine), draw the
 * walkable area / walls / rooms, and while walking tap where you are (S2) or stop for 10 s (S1).
 */
@Composable
fun FloorPlanScreen(
    surveying: Boolean,
    onToggleSurvey: () -> Unit,
    onTap: (xM: Double, yM: Double) -> Unit,
    onDwellStart: () -> Boolean,
    onDwellEnd: () -> Unit,
    livePos: () -> Pair<Double, Double>? = { null },    // metres, from the step tracker
    stepping: () -> Boolean = { false },                // the phone's steps are counted
    following: () -> Boolean = { false },               // ...and the dot follows them
    liveColor: () -> Color? = { null },                 // live level colour, for the trail
    heat: () -> HeatLayer? = { null },                  // runs off the main thread
) {
    val ctx = LocalContext.current
    val image = FloorState.image
    val calibrated = FloorState.affine != null
    var view by remember { mutableStateOf<PlanView?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var tool by remember { mutableStateOf(Tool.NONE) }
    var pending by remember { mutableStateOf(listOf<Pt>()) }
    var askBlank by remember { mutableStateOf(false) }               // size of a blank floor (no plan to hand)
    var dialog by remember { mutableStateOf<Tool?>(null) }      // SCALE: ask distance, REF: ask x,y
    var dwellLeft by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf("") }
    var walked by remember { mutableStateOf(false) }   // a walk has been finished on this plan
    var here by remember { mutableStateOf<Pt?>(null) }               // "you are here", plan pixels
    var follow by remember { mutableStateOf(false) }
    var steps by remember { mutableStateOf(false) }
    val trail = remember { mutableStateListOf<Pair<Pt, Color>>() }     // where the dot has been, in the signal colour there
    var heatLayer by remember { mutableStateOf<HeatLayer?>(null) }
    val isSurveying by rememberUpdatedState(surveying)
    val tapTo by rememberUpdatedState(onTap)

    fun startTool(t: Tool) { tool = t; pending = emptyList(); message = t.hint; if (t == Tool.REF) FloorState.calibPoints.clear() }
    fun finishTool() {
        when (tool) {
            Tool.REF -> runCatching { fitAffine(FloorState.calibPoints) }
                .onSuccess {
                    FloorState.affine = it.affine
                    FloorState.rmseM = if (FloorState.calibPoints.size >= 4) it.rmseM else null
                    message = when {
                        FloorState.calibPoints.size < 4 -> "Calibrated from 3 points (add a 4th to get an error estimate)"
                        it.rmseM > RMSE_WARN_M -> "⚠ Calibration error %.2f m > 1 m. Re-check the points before surveying".format(it.rmseM)
                        else -> "Calibrated. Error %.2f m".format(it.rmseM)
                    }
                }
                .onFailure { message = "Calibration failed: ${it.message}"; return }
            Tool.AREA, Tool.ROOM -> {
                if (pending.size < 3) { message = "Need at least 3 corners"; return }
                if (tool == Tool.AREA) { FloorState.area.clear(); FloorState.area += pending } else FloorState.rooms += pending
                message = if (tool == Tool.AREA) "Walkable area saved" else "Room R${FloorState.rooms.size} saved"
            }
            else -> message = ""
        }
        tool = Tool.NONE; pending = emptyList()
    }
    fun undo() {
        when {
            pending.isNotEmpty() -> pending = pending.dropLast(1)
            tool == Tool.WALL && FloorState.walls.isNotEmpty() -> FloorState.walls.removeAt(FloorState.walls.lastIndex)
            tool == Tool.REF && FloorState.calibPoints.isNotEmpty() -> FloorState.calibPoints.removeAt(FloorState.calibPoints.lastIndex)
        }
    }

    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) runCatching { FloorState.load(ctx, uri) }
            .onSuccess { view = null; tool = Tool.NONE; walked = false; message = "Now calibrate: open Calibrate and pick 2-point scale" }
            .onFailure { message = "Could not open that image: ${it.message}" }
    }

    fun openSample() {
        runCatching { FloorState.loadSample(ctx) }
            .onSuccess { view = null; walked = false; message = "Sample floor ready (48 × 30 m, calibrated). Press Start walk" }
            .onFailure { message = "Could not open the sample floor: ${it.message}" }
    }

    fun fitView() {
        val img = FloorState.image ?: return
        if (size != IntSize.Zero) view = PlanView.fit(img.width.toDouble(), img.height.toDouble(), size.width.toDouble(), size.height.toDouble())
    }
    LaunchedEffect(image, size) { if (view == null) fitView() }
    // After Finish, B's service saves the walk and uploads it if a laptop is set: say how that went.
    LaunchedEffect(walked) {
        if (!walked) return@LaunchedEffect
        val before = SurveyRuntime.lastExport
        message = "Saving the walk…"
        repeat(40) {
            delay(500)
            SurveyRuntime.lastExport?.takeIf { it !== before }?.let { message = "Walk saved. ${it.message}"; return@LaunchedEffect }
        }
        message = ""
    }
    // while walking: move the dot with the steps, and repaint the live heatmap every 2 s
    LaunchedEffect(surveying) {
        if (!surveying) { here = null; return@LaunchedEffect }
        trail.clear(); heatLayer = null
        var n = 0
        while (true) {
            steps = stepping(); follow = following()
            val inv = FloorState.affine?.inverse()
            here = livePos()?.let { (x, y) -> inv?.apply(Pt(x, y)) }
            here?.takeIf { follow }?.let { p ->
                val lastP = trail.lastOrNull()?.first
                if (lastP == null || Math.hypot(p.x - lastP.x, p.y - lastP.y) * (FloorState.affine?.a ?: 1.0) > 0.4)
                    trail += p to (liveColor() ?: TAP_COLOR)
            }
            if (n++ % 5 == 0) heatLayer = withContext(Dispatchers.Default) { runCatching { heat() }.getOrNull() } ?: heatLayer
            delay(400)
        }
    }
    LaunchedEffect(dwellLeft) {
        if (dwellLeft > 0) {
            delay(1000); dwellLeft--
            if (dwellLeft == 0) { onDwellEnd(); message = "Stop recorded. Walk on and tap at the next turn" }
        }
    }

    @Composable fun PlanCanvas() {
        val pulse by rememberInfiniteTransition(label = "here").animateFloat(
            0.7f, 1.15f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
        Canvas(
            Modifier.fillMaxSize().clipToBounds().padding(8.dp)
                .onSizeChanged { size = it }
                .pointerInput(Unit) {
                    detectTransformGestures { c, pan, zoom, _ ->
                        view = view?.transformed(c.x.toDouble(), c.y.toDouble(), pan.x.toDouble(), pan.y.toDouble(), zoom.toDouble())
                    }
                }
                .pointerInput(Unit) {
                    detectTapGestures { o ->
                        val img = FloorState.image ?: return@detectTapGestures
                        val v = view ?: return@detectTapGestures
                        val p = v.toImage(o.x.toDouble(), o.y.toDouble())
                        if (p.x !in 0.0..img.width.toDouble() || p.y !in 0.0..img.height.toDouble()) {
                            message = "Tap inside the plan"; return@detectTapGestures
                        }
                        when (tool) {
                            Tool.SCALE -> { pending = pending + p; if (pending.size == 2) dialog = Tool.SCALE else message = "Tap the second point" }
                            Tool.REF -> { pending = listOf(p); dialog = Tool.REF }
                            Tool.AREA, Tool.ROOM -> pending = pending + p
                            Tool.WALL -> {
                                if (pending.isEmpty()) pending = listOf(p)
                                else { FloorState.walls += pending[0] to p; pending = emptyList() }
                            }
                            Tool.NONE -> {
                                val m = FloorState.toMetres(p)
                                when {
                                    dwellLeft > 0 -> message = "Hold still… finish the stop first"
                                    isSurveying && m != null -> {
                                        FloorState.taps += p
                                        tapTo(m.x, m.y)
                                        message = ""
                                    }
                                    m == null -> message = "Calibrate first"
                                    else -> message = "Press Start walk, then tap where you are"
                                }
                            }
                        }
                    }
                },
        ) {
            val v = view ?: return@Canvas
            val img = image ?: return@Canvas
            // the plan as a dark sheet (as on the web site): shadow, navy sheet, then the drawing inverted and screened on
            val sx = v.offX.toFloat(); val sy = v.offY.toFloat()
            val sw = (img.width * v.scale).toFloat(); val sh = (img.height * v.scale).toFloat()
            drawRect(Color(0x66000000), Offset(sx + 2.dp.toPx(), sy + 5.dp.toPx()), Size(sw, sh))
            drawRect(PlanSheet, Offset(sx, sy), Size(sw, sh))
            withTransform({ translate(sx, sy); scale(v.scale.toFloat(), v.scale.toFloat(), Offset.Zero) }) {
                drawImage(img, alpha = 0.75f, colorFilter = PlanInvert, blendMode = BlendMode.Screen)
            }
            // 2 m survey grid (the analysis resolution), only once the plan is calibrated without rotation
            FloorState.affine?.takeIf { it.b == 0.0 && it.d == 0.0 }?.let { t ->
                val stepX = (GRID_M / t.a * v.scale).toFloat(); val stepY = (GRID_M / t.e * v.scale).toFloat()
                if (stepX > 6f && stepY > 6f) {
                    var x = sx; while (x <= sx + sw) { drawLine(GRID_COLOR, Offset(x, sy), Offset(x, sy + sh), 1f); x += stepX }
                    var y = sy; while (y <= sy + sh) { drawLine(GRID_COLOR, Offset(sx, y), Offset(sx + sw, y), 1f); y += stepY }
                }
            }
            fun o(p: Pt) = v.toScreen(p).let { Offset(it.x.toFloat(), it.y.toFloat()) }
            val w = 2.dp.toPx(); val r = 6.dp.toPx()
            val inv = FloorState.affine?.inverse()
            heatLayer?.let { h -> if (inv != null) drawHeat(h, inv, ::o) }
            polygon(FloorState.area.map(::o), AREA_COLOR, w, closed = true)
            FloorState.rooms.forEach { polygon(it.map(::o), ROOM_COLOR, w, closed = true, dashed = true) }
            FloorState.walls.forEach { (a, b) -> drawLine(WALL_COLOR, o(a), o(b), 4.dp.toPx()) }
            if (tool == Tool.REF) FloorState.calibPoints.forEach { drawCircle(PENDING_COLOR, r * 1.5f, o(Pt(it.px, it.py)), style = Stroke(w)) }
            // the walked route, each leg painted with the live signal colour at the tap that ended it
            val taps = FloorState.taps.map(::o)
            val legW = 6.dp.toPx()
            taps.zipWithNext().forEachIndexed { i, (a, z) ->
                drawLine(Color.White, a, z, legW + 3.dp.toPx(), cap = StrokeCap.Round)
                drawLine(FloorState.tapColors.getOrNull(i + 1) ?: TAP_COLOR, a, z, legW, cap = StrokeCap.Round)
            }
            taps.forEachIndexed { i, c ->
                drawCircle(Color.White, r, c)
                drawCircle(FloorState.tapColors.getOrNull(i) ?: TAP_COLOR, r - 2.dp.toPx(), c)
                drawCircle(TAP_COLOR, r, c, style = Stroke(1.5.dp.toPx()))
            }
            trail.forEach { (p, c) -> drawCircle(c, 3.5.dp.toPx(), o(p)) }
            here?.let { p ->
                val c = o(p)
                drawCircle(Color(0x332C7BB6), r * 3.2f * pulse, c)
                drawCircle(Color.White, r * 1.5f, c)
                drawCircle(Color(0xFF2C7BB6), r * 1.1f, c)
            }
            val pend = pending.map(::o)
            polygon(pend, PENDING_COLOR, w, closed = false)
            pend.forEach { drawCircle(PENDING_COLOR, r, it) }
        }
        // the same soft glow over the heat as on the web site (blur needs Android 12+, a no-op before)
        val glowView = view; val glowHeat = heatLayer; val glowInv = FloorState.affine?.inverse()
        if (glowView != null && glowHeat != null && glowInv != null && image != null) Canvas(
            Modifier.fillMaxSize().clipToBounds().padding(8.dp).blur(18.dp, BlurredEdgeTreatment.Unbounded).graphicsLayer { alpha = 0.5f }
        ) { drawHeat(glowHeat, glowInv) { p -> glowView.toScreen(p).let { Offset(it.x.toFloat(), it.y.toFloat()) } } }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        // while walking the plan gets the room: the steps and plan tools are no use mid-walk
        if (!surveying) Steps(when { image == null -> 0; !calibrated -> 1; walked -> 3; else -> 2 })
        if (!surveying) Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val editable = image != null && !surveying && tool == Tool.NONE
            Menu(if (image == null) "Load plan" else "Change plan", !surveying && tool == Tool.NONE, listOf(
                "Photo of a plan" to { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                "Blank floor (no plan)" to { askBlank = true },
                "Sample floor" to ::openSample,
            ))
            Menu("Calibrate", editable, listOf("2-point scale" to { startTool(Tool.SCALE) }, "Reference points (≥ 3)" to { startTool(Tool.REF) }))
            Menu("Draw", editable && calibrated, listOf(
                "Walkable area" to { startTool(Tool.AREA) }, "Walls" to { startTool(Tool.WALL) }, "Room" to { startTool(Tool.ROOM) },
                "Clear walls + rooms" to { FloorState.walls.clear(); FloorState.rooms.clear(); message = "Walls and rooms cleared" },
            ))
        }
        val bannerText = buildString {
            append(when {
                dwellLeft > 0 -> "Hold still… ${dwellLeft} s left"
                message.isNotEmpty() -> message
                image == null -> "Step 1: load a plan of the floor, or start a blank floor if you have none"
                !calibrated -> "Step 2: Calibrate. Tap two points on the plan and type the real distance between them"
                surveying && FloorState.taps.isEmpty() -> "Tap the plan where you are standing to begin"
                surveying && follow -> "The dot follows your steps. Tap the plan only if it drifts"
                surveying && steps -> "Walk to the first corner or turn and tap it there. After that the dot follows your steps"
                surveying -> "Tap the plan where you are at every stop and turn"
                walked -> "Walk saved. See it in Walks, or start another walk"
                else -> "Step 3: press Start walk, then tap where you are as you walk"
            })
        }
        Banner(bannerText, warning = bannerText.startsWith("⚠") || bannerText.startsWith("Calibration failed"))
        if (walked && !surveying) heatLayer?.let { Results(it) }
        Spacer(Modifier.height(8.dp))
        Surface(
            Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp),
            shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (image == null) EmptyPlan(
                    onLoad = { picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
                    onBlank = { askBlank = true },
                    onSample = ::openSample,
                )
                else PlanCanvas()
                if (image != null) Surface(
                    onClick = ::fitView, modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                    shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceContainerLowest, shadowElevation = 2.dp,
                ) { Text("Fit", Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge) }
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    when {
                        tool != Tool.NONE -> {
                            ExtendedFloatingActionButton(onClick = ::undo, containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) { Text("Undo") }
                            ExtendedFloatingActionButton(onClick = ::finishTool, containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary) {
                                Icon(Icons.Filled.Check, null); Spacer(Modifier.width(8.dp)); Text("Done")
                            }
                            ExtendedFloatingActionButton(onClick = { tool = Tool.NONE; pending = emptyList(); message = "" },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) { Text("Cancel") }
                        }
                        calibrated && !surveying -> ExtendedFloatingActionButton(
                            onClick = { onToggleSurvey(); message = "" },
                            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
                        ) { Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text("Start walk") }
                        surveying -> {
                            ExtendedFloatingActionButton(
                                onClick = { if (dwellLeft == 0) { if (onDwellStart()) { dwellLeft = DWELL_S; message = "" } else message = "Tap where you are first" } },
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            ) {
                                if (dwellLeft > 0) {
                                    CircularProgressIndicator(progress = { 1f - dwellLeft / DWELL_S.toFloat() }, Modifier.size(22.dp), strokeWidth = 3.dp)
                                    Spacer(Modifier.width(8.dp)); Text("${dwellLeft} s")
                                } else Text("Stop here ${DWELL_S} s")
                            }
                            ExtendedFloatingActionButton(
                                onClick = { if (dwellLeft == 0) { onToggleSurvey(); walked = true; message = "" } },
                                containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError,
                            ) { Icon(Icons.Filled.Check, null); Spacer(Modifier.width(8.dp)); Text("Finish") }
                        }
                    }
                }
            }
        }
    }

    if (askBlank) NumberDialog("Blank floor: its size", listOf("Width", "Length"), feetChoice = true) { vals ->
        askBlank = false
        if (vals == null) return@NumberDialog
        if (vals.any { it < 2.0 || it > 200.0 }) { message = "⚠ Use a size between 2 and 200 m (7 and 650 ft) each way"; return@NumberDialog }
        runCatching { FloorState.loadBlank(ctx, vals[0], vals[1]) }
            .onSuccess {
                view = null; walked = false
                message = "Blank %s × %s m floor ready. Sketch walls with Draw → Walls, or press Start walk".format(fmtM(vals[0]), fmtM(vals[1]))
            }
            .onFailure { message = "Could not make the blank floor: ${it.message}" }
    }

    when (dialog) {
        Tool.SCALE -> NumberDialog("Real distance between the two points", listOf("Metres (tape-measured)")) { vals ->
            val pts = pending
            dialog = null; tool = Tool.NONE; pending = emptyList()
            if (vals == null || pts.size != 2) { message = "Calibration cancelled"; return@NumberDialog }
            runCatching { metresPerPixel(pts[0], pts[1], vals[0]) }
                .onSuccess {
                    FloorState.affine = Affine.scale(it); FloorState.rmseM = null; FloorState.calibPoints.clear()
                    pts.forEach { q -> FloorState.calibPoints += CalibPoint(q.x, q.y, q.x * it, q.y * it) }
                    message = "Calibrated: %.4f m per pixel".format(it)
                }
                .onFailure { message = "Calibration failed: pick two different points" }
        }
        Tool.REF -> NumberDialog("Real position of this point", listOf("x (m)", "y (m, downwards)")) { vals ->
            dialog = null
            val p = pending.firstOrNull(); pending = emptyList()
            if (vals != null && p != null) FloorState.calibPoints += CalibPoint(p.x, p.y, vals[0], vals[1])
            message = "${FloorState.calibPoints.size} reference point(s). ${Tool.REF.hint}"
        }
        else -> {}
    }
}

/** Each 2 m cell of the live preview with a value, as a tinted quad on the plan. */
private fun DrawScope.drawHeat(h: HeatLayer, inv: Affine, o: (Pt) -> Offset) {
    val g = h.grid
    for (j in 0 until g.ny) for (i in 0 until g.nx) {
        val k = j * g.nx + i
        val v = g.values[k]
        if (v.isNaN() || g.classes[k] == GridPreview.OUTSIDE) continue
        val x0 = g.x0 + i * g.cellM; val y0 = g.y0 + j * g.cellM
        val q = listOf(Pt(x0, y0), Pt(x0 + g.cellM, y0), Pt(x0 + g.cellM, y0 + g.cellM), Pt(x0, y0 + g.cellM)).map { o(inv.apply(it)) }
        val path = Path().apply { moveTo(q[0].x, q[0].y); q.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        drawPath(path, h.color(v).copy(alpha = HEAT_ALPHA))
    }
}

private fun DrawScope.polygon(pts: List<Offset>, color: Color, width: Float, closed: Boolean, dashed: Boolean = false) {
    if (pts.size < 2) return
    val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) }; if (closed) close() }
    drawPath(path, color, style = Stroke(width, pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(20f, 12f)) else null))
}

@Composable
private fun Menu(label: String, enabled: Boolean, items: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(enabled = enabled, onClick = { open = true }) {
            Text(label); Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(20.dp))
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            items.forEach { (t, action) -> DropdownMenuItem(text = { Text(t) }, onClick = { open = false; action() }) }
        }
    }
}

@Composable
private fun Banner(text: String, warning: Boolean) {
    val bg = if (warning) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val fg = if (warning) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = bg) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (warning) Icons.Filled.Warning else Icons.Filled.Info, null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            // fixed height: the plan must not move under the user's finger
            Text(text, color = fg, style = MaterialTheme.typography.bodyMedium, minLines = 2, maxLines = 2)
        }
    }
}

/** Step 4: what the walk found for the radio in the meter, and the full map on the laptop. */
@Composable
private fun Results(layer: HeatLayer) {
    val ctx = LocalContext.current
    val g = layer.grid
    val a = g.cellM * g.cellM
    val walkedM2 = (g.values.indices.count { !g.values[it].isNaN() && g.classes[it] != GridPreview.OUTSIDE } * a).roundToInt()   // what the map shows
    val weakM2 = (g.classes.count { it == GridPreview.WEAK } * a).roundToInt()
    val addr = org.signalmap.ui.parseLaptopAddr(
        ctx.getSharedPreferences(org.signalmap.ui.PREFS, android.content.Context.MODE_PRIVATE).getString(org.signalmap.ui.KEY_LAPTOP, "") ?: "")
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Fact("Mapped", "$walkedM2 m²")
        Fact("Weak", "$weakM2 m²", if (weakM2 > 0) Color(0xFFFDAE61) else MaterialTheme.colorScheme.primary)
        Spacer(Modifier.weight(1f))
        if (addr != null) Button(onClick = {
            ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("http://$addr/web/site/#/map?walk=latest")))
        }) { Text("Full map on laptop") }
    }
}

@Composable
private fun Fact(label: String, value: String, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleLarge, color = color)
    }
}

private fun fmtM(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v)

@Composable
private fun EmptyPlan(onLoad: () -> Unit, onBlank: () -> Unit, onSample: () -> Unit) {
    // scrolls when the box is short (small phone, large text) so the buttons are never cut off; centred otherwise
    BoxWithConstraints(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(20.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(56.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Place, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("No floor plan yet", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text("Load a photo or drawing of the floor. Then calibrate it with a tape-measured distance.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Button(onClick = onLoad) { Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Load floor plan") }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onBlank) { Text("No plan? Start a blank floor") }
        Text("Type the room or flat size (metres or feet), then sketch the walls or just walk.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp))
        Spacer(Modifier.height(10.dp))
        OutlinedButton(onClick = onSample) { Text("Try the sample floor") }
        Text("A ready-made 48 × 30 m floor, already calibrated.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp))
    }
    }
}

/** Where the user is in the indoor flow: done steps get a tick, the current one is filled. */
@Composable
private fun Steps(current: Int) {
    val names = listOf("Floor plan", "Calibrate", "Walk", "Results")
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        names.forEachIndexed { i, name ->
            val done = i < current; val now = i == current
            val fill = when { done -> MaterialTheme.colorScheme.primary; now -> MaterialTheme.colorScheme.primaryContainer; else -> Color.Transparent }
            Surface(shape = CircleShape, color = fill, modifier = Modifier.size(24.dp),
                border = if (done || now) null else BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)) {
                Box(contentAlignment = Alignment.Center) {
                    if (done) Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(16.dp))
                    else Text("${i + 1}", style = MaterialTheme.typography.labelMedium,
                        color = if (now) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.outline)
                }
            }
            Text(name, Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelLarge,
                color = if (now) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = if (now) androidx.compose.ui.text.font.FontWeight.SemiBold else null, maxLines = 1)
            if (i < names.lastIndex) Box(Modifier.weight(1f).padding(horizontal = 6.dp).height(1.5.dp)
                .background(if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
        }
    }
}

private const val FT_M = 0.3048

/** Asks for one or more decimal numbers; returns null on cancel (with feetChoice: in metres, converted from feet if chosen). */
@Composable
private fun NumberDialog(title: String, labels: List<String>, feetChoice: Boolean = false, onDone: (List<Double>?) -> Unit) {
    val texts = remember { mutableStateListOf(*Array(labels.size) { "" }) }
    var feet by remember { mutableStateOf(false) }   // Indian plots are often given in feet (a "30 × 40 site")
    val vals = texts.map(::parseDecimal)
    val ok = vals.all { it != null } && (labels.size > 1 || (vals[0] ?: 0.0) > 0)
    AlertDialog(
        onDismissRequest = { onDone(null) },
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (feetChoice) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val tick = @Composable { Icon(Icons.Default.Check, null, Modifier.size(18.dp)) }
                    val colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
                    FilterChip(!feet, { feet = false }, label = { Text("Metres") }, leadingIcon = if (!feet) tick else null, colors = colors)
                    FilterChip(feet, { feet = true }, label = { Text("Feet") }, leadingIcon = if (feet) tick else null, colors = colors)
                }
                labels.forEachIndexed { i, l ->
                    OutlinedTextField(texts[i], { texts[i] = it }, label = { Text(l) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onDone(vals.filterNotNull().map { if (feet) it * FT_M else it }) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { onDone(null) }) { Text("Cancel") } },
    )
}

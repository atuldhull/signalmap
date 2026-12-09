package org.signalmap.floorplan

import android.content.Context
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap

/** Floor in the session-JSON shape (docs/08 §8.2). All geometry in floor metres. B's exporter reads this. */
data class Floor(
    val floorId: String, val imageUri: Uri, val wPx: Int, val hPx: Int,
    val calibPoints: List<CalibPoint>, val affine: List<Double>, val rmseM: Double?,
    val accessibleArea: List<List<Double>>, val walls: List<List<List<Double>>>, val rooms: List<Room>,
)
data class Room(val id: String, val poly: List<List<Double>>)

/** The current floor, kept in image pixels while editing (v2: in memory; one floor at a time). */
object FloorState {
    private const val MAX_SIDE_PX = 4096
    private const val SAMPLE_ASSET = "sample_floor.png"
    private const val SAMPLE_M_PER_PX = 0.02
    private const val BLANK_LONG_SIDE_PX = 1600.0
    // walls of the sample floor in metres (x0, y0, x1, y1), as in contracts/fixtures/make_fixtures.py
    private val SAMPLE_WALLS: List<List<Double>> =
        listOf(10.0, 20.0, 30.0, 40.0).flatMap { x -> listOf(listOf(x, 0.0, x, 13.0), listOf(x, 17.0, x, 30.0)) } +
            listOf(listOf(0.0, 13.0, 3.0, 13.0), listOf(5.0, 13.0, 23.0, 13.0), listOf(25.0, 13.0, 48.0, 13.0), listOf(0.0, 17.0, 48.0, 17.0))

    var image by mutableStateOf<ImageBitmap?>(null); private set
    var imageUri by mutableStateOf<Uri?>(null); private set
    var floorId by mutableStateOf("floor-1"); private set   // ties a walk's session to its maps (results floor_id)
    var affine by mutableStateOf<Affine?>(null)
    var rmseM by mutableStateOf<Double?>(null)          // null for a 2-point scale (no redundancy)
    val calibPoints = mutableStateListOf<CalibPoint>()
    val area = mutableStateListOf<Pt>()                 // walkable-area polygon
    val walls = mutableStateListOf<Pair<Pt, Pt>>()
    val rooms = mutableStateListOf<List<Pt>>()
    val taps = mutableStateListOf<Pt>()                 // this walk's taps
    val tapColors = mutableStateListOf<Color?>()        // live signal colour at each tap (null = no reading)

    fun load(ctx: Context, uri: Uri) {
        val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val side = maxOf(info.size.width, info.size.height)
            if (side > MAX_SIDE_PX) {
                val k = MAX_SIDE_PX.toDouble() / side
                d.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt())
            }
        }
        image = bmp.asImageBitmap(); imageUri = uri; floorId = "floor-${System.currentTimeMillis() / 1000}"
        affine = null; rmseM = null
        listOf(calibPoints, area, walls, rooms, taps, tapColors).forEach { it.clear() }
    }

    /**
     * The sample floor bundled with the app (contracts/fixtures/floor_demo.png: 48 × 30 m at 0.02 m per pixel),
     * already calibrated, with its walls and walkable area, so a first-time user can start walking at once.
     */
    fun loadSample(ctx: Context) {
        // copy out of the APK: ContentResolver (the walk upload) cannot open file:///android_asset URIs
        val file = java.io.File(ctx.cacheDir, SAMPLE_ASSET)
        ctx.assets.open(SAMPLE_ASSET).use { input -> file.outputStream().use { input.copyTo(it) } }
        val bmp = android.graphics.BitmapFactory.decodeFile(file.path)
        image = bmp.asImageBitmap(); imageUri = Uri.fromFile(file); floorId = "demo-f1"   // as the fixtures
        listOf(calibPoints, area, walls, rooms, taps, tapColors).forEach { it.clear() }
        affine = Affine.scale(SAMPLE_M_PER_PX); rmseM = null
        fun px(xM: Double, yM: Double) = Pt(xM / SAMPLE_M_PER_PX, yM / SAMPLE_M_PER_PX)
        calibPoints += CalibPoint(0.0, 0.0, 0.0, 0.0)
        calibPoints += CalibPoint(bmp.width.toDouble(), 0.0, bmp.width * SAMPLE_M_PER_PX, 0.0)
        area += listOf(px(0.0, 0.0), px(48.0, 0.0), px(48.0, 30.0), px(0.0, 30.0))
        SAMPLE_WALLS.forEach { (x0, y0, x1, y1) -> walls += px(x0, y0) to px(x1, y1) }
    }

    /**
     * A blank sheet of [wM] × [hM] metres for a home with no plan: calibrated at once, so the user can walk at
     * once, or first sketch the walls with Draw. Pace the size out (one long step ≈ 0.75 m) or measure it.
     */
    fun loadBlank(ctx: Context, wM: Double, hM: Double) {
        val mpp = maxOf(wM, hM) / BLANK_LONG_SIDE_PX
        val w = (wM / mpp).toInt().coerceAtLeast(1); val h = (hM / mpp).toInt().coerceAtLeast(1)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(bmp).apply {
            drawColor(android.graphics.Color.WHITE)
            drawRect(4f, 4f, w - 4f, h - 4f, android.graphics.Paint().apply {
                style = android.graphics.Paint.Style.STROKE; strokeWidth = 8f; color = android.graphics.Color.BLACK })
        }
        val file = java.io.File(ctx.cacheDir, "blank_floor.png")   // the walk upload reads the plan through a Uri
        file.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image = bmp.asImageBitmap(); imageUri = Uri.fromFile(file); floorId = "blank-${System.currentTimeMillis() / 1000}"
        listOf(calibPoints, area, walls, rooms, taps, tapColors).forEach { it.clear() }
        affine = Affine.scale(mpp); rmseM = null
        calibPoints += CalibPoint(0.0, 0.0, 0.0, 0.0)
        calibPoints += CalibPoint(w.toDouble(), 0.0, w * mpp, 0.0)
        area += listOf(Pt(0.0, 0.0), Pt(w.toDouble(), 0.0), Pt(w.toDouble(), h.toDouble()), Pt(0.0, h.toDouble()))
    }

    fun toMetres(p: Pt): Pt? = affine?.apply(p)

    /** Null until a plan is loaded and calibrated. */
    fun floor(floorId: String): Floor? {
        val img = image ?: return null
        val t = affine ?: return null
        fun m(p: Pt) = t.apply(p).let { listOf(it.x, it.y) }
        return Floor(
            floorId, imageUri ?: return null, img.width, img.height, calibPoints.toList(), t.toList(), rmseM,
            area.map(::m), walls.map { (a, b) -> listOf(m(a), m(b)) },
            rooms.mapIndexed { i, r -> Room("R${i + 1}", r.map(::m)) },
        )
    }
}

package org.signalmap.engine

import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt

/** The geometry the preview needs, in floor metres: walkable polygon and wall polylines (from A's floorplan.Floor). */
data class PreviewFloor(val accessibleArea: List<Pair<Double, Double>>, val walls: List<List<Pair<Double, Double>>>)

/** One reading already joined to a position (floor metres). */
data class MetricPoint(val tMs: Long, val xM: Double, val yM: Double, val value: Double)

/** Engine parameters for one metric; built from contracts/profiles_v1.json by data/Profiles.kt. */
data class EngineParams(
    val weakBelow: Double,
    val cellM: Double = 2.0,
    val p: Double = 2.0,
    val k: Int = 8,
    val rM: Double = 6.0,
    val wallGamma: Double = 0.3,
    val minSpots: Int = 3,
    val wilsonZ: Double = 1.96,
    val wilsonLb: Double = 0.5,
    val spotRadiusM: Double = 1.0,
    val spotWindowMs: Long = 10_000,
)

/** Row-major grid (index = j * nx + i); cell (i, j) centre = (x0 + (i + 0.5) * cellM, y0 + (j + 0.5) * cellM). */
class GridPreview(
    val x0: Double, val y0: Double, val cellM: Double, val nx: Int, val ny: Int,
    val values: FloatArray,      // NaN = no value shown
    val classes: ByteArray,      // CLASS_* below
    val nSpots: IntArray,
) {
    fun centreX(i: Int) = x0 + (i + 0.5) * cellM
    fun centreY(j: Int) = y0 + (j + 0.5) * cellM

    companion object {
        const val OK: Byte = 0
        const val WEAK: Byte = 1
        const val INSUFFICIENT: Byte = 2
        const val OUTSIDE: Byte = 3   // outside the walkable polygon: draw nothing
    }
}

/**
 * On-device preview (doc 10, B1 v2): visit-spot medians + wall-penalised IDW on a FloatArray, with the evidence gate.
 * Pure Kotlin; a few hundred spots on a 2 m floor grid runs in milliseconds. The laptop engine is the reference:
 * the preview only shows OK / WEAK / INSUFFICIENT (no outage, quality or performance classes).
 */
object PreviewEngine {
    data class Spot(val x: Double, val y: Double, val median: Double, val n: Int)

    fun spots(points: List<MetricPoint>, p: EngineParams): List<Spot> {
        val out = ArrayList<Spot>()
        var cur = ArrayList<MetricPoint>()
        for (pt in points.sortedBy { it.tMs }) {
            val first = cur.firstOrNull()
            if (first != null && (hypot(pt.xM - first.xM, pt.yM - first.yM) > 2 * p.spotRadiusM || pt.tMs - first.tMs > p.spotWindowMs)) {
                out += toSpot(cur); cur = ArrayList()
            }
            cur += pt
        }
        if (cur.isNotEmpty()) out += toSpot(cur)
        return out
    }

    private fun toSpot(pts: List<MetricPoint>) =
        Spot(median(pts.map { it.xM }), median(pts.map { it.yM }), median(pts.map { it.value }), pts.size)

    fun compute(points: List<MetricPoint>, floor: PreviewFloor?, p: EngineParams): GridPreview {
        val spots = spots(points, p)
        val area = floor?.accessibleArea?.takeIf { it.size >= 3 }
        val (minX, minY, maxX, maxY) = if (area != null) {
            listOf(area.minOf { it.first }, area.minOf { it.second }, area.maxOf { it.first }, area.maxOf { it.second })
        } else if (spots.isNotEmpty()) {
            listOf(spots.minOf { it.x } - p.rM, spots.minOf { it.y } - p.rM, spots.maxOf { it.x } + p.rM, spots.maxOf { it.y } + p.rM)
        } else listOf(0.0, 0.0, p.cellM, p.cellM)
        val x0 = floor(minX / p.cellM) * p.cellM
        val y0 = floor(minY / p.cellM) * p.cellM
        val nx = maxOf(1, kotlin.math.ceil((maxX - x0) / p.cellM).toInt())
        val ny = maxOf(1, kotlin.math.ceil((maxY - y0) / p.cellM).toInt())
        val walls = floor?.walls?.flatMap { line -> line.zipWithNext() } ?: emptyList()

        val values = FloatArray(nx * ny) { Float.NaN }
        val classes = ByteArray(nx * ny) { GridPreview.INSUFFICIENT }
        val nSpots = IntArray(nx * ny)
        val d = DoubleArray(spots.size)
        val pen = DoubleArray(spots.size)
        for (j in 0 until ny) for (i in 0 until nx) {
            val idx = j * nx + i
            val cx = x0 + (i + 0.5) * p.cellM
            val cy = y0 + (j + 0.5) * p.cellM
            if (area != null && !inside(cx, cy, area)) { classes[idx] = GridPreview.OUTSIDE; continue }
            var losWithinR = false
            for (s in spots.indices) {
                d[s] = hypot(cx - spots[s].x, cy - spots[s].y)
                val crossed = walls.count { (a, b) -> crosses(cx, cy, spots[s].x, spots[s].y, a.first, a.second, b.first, b.second) }
                pen[s] = p.wallGamma.pow(crossed)
                if (crossed == 0 && d[s] <= p.rM) losWithinR = true
            }
            if (!losWithinR) continue
            // IDW over the k nearest spots within R.
            val order = spots.indices.filter { d[it] <= p.rM }.sortedBy { d[it] }.take(p.k)
            var sw = 0.0; var sz = 0.0
            for (s in order) {
                if (d[s] < 1e-9) { sw = 1.0; sz = spots[s].median; break }
                val w = pen[s] / d[s].pow(p.p)
                sw += w; sz += w * spots[s].median
            }
            if (sw > 0) values[idx] = (sz / sw).toFloat()
            // Evidence gate + Wilson rule on spots near the cell, not across a wall. The laptop uses cell size + each
            // spot's position uncertainty; the preview approximates that uncertainty by the visit-spot radius.
            val ev = spots.indices.filter { d[it] <= p.cellM + p.spotRadiusM && pen[it] == 1.0 }
            nSpots[idx] = ev.size
            if (ev.size >= p.minSpots) {
                val weak = ev.count { spots[it].median < p.weakBelow }
                classes[idx] = if (wilsonLb(weak, ev.size, p.wilsonZ) > p.wilsonLb) GridPreview.WEAK else GridPreview.OK
            }
        }
        return GridPreview(x0, y0, p.cellM, nx, ny, values, classes, nSpots)
    }

    fun wilsonLb(k: Int, n: Int, z: Double = 1.96): Double {
        if (n <= 0) return 0.0
        val ph = k.toDouble() / n
        val denom = 1 + z * z / n
        val centre = ph + z * z / (2 * n)
        val half = z * sqrt(ph * (1 - ph) / n + z * z / (4.0 * n * n))
        return maxOf(0.0, (centre - half) / denom)
    }

    private fun median(v: List<Double>): Double {
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    private fun orient(px: Double, py: Double, qx: Double, qy: Double, rx: Double, ry: Double) =
        (qx - px) * (ry - py) - (qy - py) * (rx - px)

    /** Proper intersection of segment a-b with segment c-d (touching does not count). */
    fun crosses(ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double, dx: Double, dy: Double): Boolean =
        orient(ax, ay, bx, by, cx, cy) * orient(ax, ay, bx, by, dx, dy) < 0 &&
            orient(cx, cy, dx, dy, ax, ay) * orient(cx, cy, dx, dy, bx, by) < 0

    /** Ray casting point-in-polygon. */
    fun inside(x: Double, y: Double, poly: List<Pair<Double, Double>>): Boolean {
        var c = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val (xi, yi) = poly[i]
            val (xj, yj) = poly[j]
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) c = !c
            j = i
        }
        return c
    }
}

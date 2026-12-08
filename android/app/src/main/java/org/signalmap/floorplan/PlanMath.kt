package org.signalmap.floorplan

import kotlin.math.hypot

data class Pt(val x: Double, val y: Double)

/** Pan/zoom of the plan on screen: screen = offset + scale · imagePx. */
data class PlanView(val scale: Double, val offX: Double, val offY: Double) {
    fun toImage(sx: Double, sy: Double) = Pt((sx - offX) / scale, (sy - offY) / scale)
    fun toScreen(p: Pt) = Pt(offX + p.x * scale, offY + p.y * scale)

    /** Zoom about the gesture centroid, then pan. */
    fun transformed(cx: Double, cy: Double, panX: Double, panY: Double, zoom: Double): PlanView {
        val s = (scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
        val z = s / scale
        return PlanView(s, cx - (cx - offX) * z + panX, cy - (cy - offY) * z + panY)
    }

    companion object {
        const val MIN_SCALE = 0.02
        const val MAX_SCALE = 20.0
        /** Whole image visible and centred in its card. */
        fun fit(imgW: Double, imgH: Double, viewW: Double, viewH: Double): PlanView {
            val s = minOf(viewW / imgW, viewH / imgH)
            return PlanView(s, (viewW - imgW * s) / 2, (viewH - imgH * s) / 2)
        }
    }
}

/** 2-tap scale: metres per image pixel from two points a known distance apart. */
fun metresPerPixel(a: Pt, b: Pt, distanceM: Double): Double {
    val px = hypot(b.x - a.x, b.y - a.y)
    require(px > 0 && distanceM > 0) { "points must differ and distance must be > 0" }
    return distanceM / px
}

/** A plan point whose real position (metres from the chosen origin corner) is known. */
data class CalibPoint(val px: Double, val py: Double, val xM: Double, val yM: Double)

/** Image px → floor metres: x = a·px + b·py + c, y = d·px + e·py + f (contracts/README.md). */
data class Affine(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
    fun apply(p: Pt) = Pt(a * p.x + b * p.y + c, d * p.x + e * p.y + f)
    fun toList() = listOf(a, b, c, d, e, f)
    /** Metres back to plan pixels. */
    fun inverse(): Affine { val det = a * e - b * d; return Affine(e / det, -b / det, (b * f - e * c) / det, -d / det, a / det, (d * c - a * f) / det) }
    companion object { fun scale(s: Double) = Affine(s, 0.0, 0.0, 0.0, s, 0.0) }
}

data class AffineFit(val affine: Affine, val rmseM: Double)

/** Least-squares affine fit from ≥ 3 non-collinear points. RMSE (metres) is only meaningful with ≥ 4. */
fun fitAffine(pts: List<CalibPoint>): AffineFit {
    require(pts.size >= 3) { "need at least 3 points" }
    val ata = Array(3) { DoubleArray(3) }
    val atx = DoubleArray(3); val aty = DoubleArray(3)
    for (p in pts) {
        val r = doubleArrayOf(p.px, p.py, 1.0)
        for (i in 0..2) { for (j in 0..2) ata[i][j] += r[i] * r[j]; atx[i] += r[i] * p.xM; aty[i] += r[i] * p.yM }
    }
    val (a, b, c) = solve3(ata, atx)
    val (d, e, f) = solve3(ata, aty)
    val t = Affine(a, b, c, d, e, f)
    val sq = pts.sumOf { val q = t.apply(Pt(it.px, it.py)); (q.x - it.xM) * (q.x - it.xM) + (q.y - it.yM) * (q.y - it.yM) }
    return AffineFit(t, Math.sqrt(sq / pts.size))
}

/** Solve a 3×3 system by Cramer's rule; rejects (near-)collinear point sets. */
private fun solve3(m: Array<DoubleArray>, v: DoubleArray): DoubleArray {
    fun det(x: Array<DoubleArray>) = x[0][0] * (x[1][1] * x[2][2] - x[1][2] * x[2][1]) -
        x[0][1] * (x[1][0] * x[2][2] - x[1][2] * x[2][0]) + x[0][2] * (x[1][0] * x[2][1] - x[1][1] * x[2][0])
    val d = det(m)
    val scale = m.sumOf { r -> r.sumOf { it * it } }
    require(Math.abs(d) > 1e-12 * scale * Math.sqrt(scale)) { "points are (nearly) in a line" }
    return DoubleArray(3) { k -> det(Array(3) { i -> DoubleArray(3) { j -> if (j == k) v[i] else m[i][j] } }) / d }
}

/** A typed decimal ("2,5" or "2.5"); null unless it is a finite number (rejects "NaN", "Infinity"). */
fun parseDecimal(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

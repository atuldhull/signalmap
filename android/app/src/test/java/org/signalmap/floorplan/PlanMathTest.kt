package org.signalmap.floorplan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanMathTest {
    private fun assertPt(e: Pt, a: Pt) { assertEquals(e.x, a.x, 1e-9); assertEquals(e.y, a.y, 1e-9) }

    @Test fun screenImageRoundTripAfterPanZoom() {
        val v = PlanView.fit(2400.0, 1500.0, 1080.0, 1800.0).transformed(500.0, 900.0, 30.0, -40.0, 2.5)
        val p = Pt(1234.0, 567.0)
        val s = v.toScreen(p)
        assertPt(p, v.toImage(s.x, s.y))
    }

    @Test fun zoomKeepsCentroidFixed() {
        val v = PlanView(1.0, 10.0, 20.0)
        val before = v.toImage(300.0, 400.0)
        val after = v.transformed(300.0, 400.0, 0.0, 0.0, 3.0).toImage(300.0, 400.0)
        assertPt(before, after)
    }

    @Test fun fitCentresWideImage() {
        val v = PlanView.fit(2000.0, 1000.0, 1000.0, 1000.0)
        assertEquals(0.5, v.scale, 1e-9)
        assertPt(Pt(0.0, 250.0), v.toScreen(Pt(0.0, 0.0)))
    }

    @Test fun fitCentresTallImage() {
        val v = PlanView.fit(500.0, 1000.0, 1000.0, 1000.0)
        assertPt(Pt(250.0, 0.0), v.toScreen(Pt(0.0, 0.0)))
    }

    @Test fun twoTapScale() {
        // 10 m corridor drawn as 500 px → 0.02 m/px (the fixture plan's scale)
        assertEquals(0.02, metresPerPixel(Pt(100.0, 200.0), Pt(400.0, 600.0), 10.0), 1e-12)
    }

    @Test(expected = IllegalArgumentException::class) fun samePointRejected() {
        metresPerPixel(Pt(1.0, 1.0), Pt(1.0, 1.0), 10.0)
    }
}

class AffineFitTest {
    // Plan rotated 90° and offset: x = 0.02·py + 5, y = -0.02·px + 40
    private val truth = Affine(0.0, 0.02, 5.0, -0.02, 0.0, 40.0)
    private fun cp(px: Double, py: Double, t: Affine = truth) = t.apply(Pt(px, py)).let { CalibPoint(px, py, it.x, it.y) }

    @Test fun recoversExactAffine() {
        val fit = fitAffine(listOf(cp(0.0, 0.0), cp(2000.0, 0.0), cp(0.0, 1500.0), cp(2000.0, 1500.0)))
        fit.affine.toList().zip(truth.toList()).forEach { (a, e) -> assertEquals(e, a, 1e-9) }
        assertEquals(0.0, fit.rmseM, 1e-9)
    }

    @Test fun rmseReflectsBadPoint() {
        val pts = listOf(cp(0.0, 0.0), cp(2000.0, 0.0), cp(0.0, 1500.0), cp(2000.0, 1500.0).let { it.copy(xM = it.xM + 2.0) })
        assertTrue(fitAffine(pts).rmseM > 0.4)   // a 2 m typo must show up
    }

    @Test(expected = IllegalArgumentException::class) fun collinearRejected() {
        fitAffine(listOf(cp(0.0, 0.0), cp(100.0, 100.0), cp(200.0, 200.0)))
    }
}

class ParseDecimalTest {
    @Test fun acceptsCommaOrDot() {
        assertEquals(2.5, parseDecimal("2,5")!!, 0.0)
        assertEquals(12.0, parseDecimal(" 12 ")!!, 0.0)
    }

    @Test fun rejectsNonFinite() {
        listOf("", "abc", "NaN", "Infinity", "-Infinity").forEach { assertEquals(null, parseDecimal(it)) }
    }
}

package org.signalmap.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewEngineTest {
    private val p = EngineParams(weakBelow = -80.0)

    private fun floor(walls: List<List<Pair<Double, Double>>> = emptyList()) = PreviewFloor(
        listOf(0.0 to 0.0, 20.0 to 0.0, 20.0 to 10.0, 0.0 to 10.0), walls)

    /** A walk along y = 5 at 1 m/s, one reading per second. */
    private fun walk(value: (Double) -> Double) = (0..18).map { MetricPoint(it * 1000L, 1.0 + it, 5.0, value(1.0 + it)) }

    @Test fun wilsonMatchesBackend() {
        assertEquals(0.51, PreviewEngine.wilsonLb(4, 4), 0.005)
        assertTrue(PreviewEngine.wilsonLb(3, 3) < 0.5)
    }

    @Test fun visitSpotsMergeAboutTwoMetres() {
        val s = PreviewEngine.spots(walk { -60.0 }, p)
        assertTrue(s.size in 6..10)
    }

    @Test fun weakAndOkAndInsufficient() {
        // One pass gives 3 spots per cell (3/3 weak = Wilson LB 0.44: not enough). Walk out and back.
        val out = walk { x -> if (x > 12) -90.0 else -60.0 }
        val back = out.map { it.copy(tMs = 100_000 - it.tMs) }
        val g = PreviewEngine.compute(out + back, floor(), p)
        fun at(x: Double, y: Double) = ((y - g.y0) / g.cellM).toInt() * g.nx + ((x - g.x0) / g.cellM).toInt()
        assertEquals(GridPreview.OK, g.classes[at(5.0, 5.0)])
        assertEquals(GridPreview.WEAK, g.classes[at(17.0, 5.0)])
        assertEquals(-60f, g.values[at(5.0, 5.0)], 0.5f)
        assertTrue(g.values[at(1.0, 1.0)].isNaN() || g.classes[at(1.0, 1.0)] == GridPreview.INSUFFICIENT)
    }

    @Test fun noColourThroughWalls() {
        val wall = listOf(listOf(0.0 to 7.0, 20.0 to 7.0))
        val g = PreviewEngine.compute(walk { -60.0 }, floor(wall), p)
        val idx = ((9.0 - g.y0) / g.cellM).toInt() * g.nx + ((9.0 - g.x0) / g.cellM).toInt()
        assertTrue(g.values[idx].isNaN())
        assertEquals(GridPreview.INSUFFICIENT, g.classes[idx])
    }

    @Test fun previewIsFast() {
        val pts = (0 until 3000).map { MetricPoint(it * 1000L, (it % 20).toDouble(), (it / 300).toDouble(), -70.0) }
        val t0 = System.nanoTime()
        PreviewEngine.compute(pts, floor(listOf(listOf(10.0 to 0.0, 10.0 to 4.0))), p)
        assertTrue((System.nanoTime() - t0) / 1e6 < 1000)
    }
}

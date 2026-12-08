package org.signalmap.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import org.signalmap.core.CellSample
import org.signalmap.core.WifiSample
import org.signalmap.floorplan.FloorState
import kotlin.random.Random

/**
 * Made-up readings for trying the UI before the real collectors (B, C) are wired in.
 * Writes ONLY to the on-screen [Live] state, never to the SampleSink, so nothing fake is stored or sent.
 */
object Sim {
    var enabled by mutableStateOf(false)

    fun tick(xM: Double) {
        fun noise() = Random.nextInt(-2, 3)
        Live.wifi = WifiSample(0, "connected", null, "Hostel-Net", (-40 - 1.0 * xM).toInt() + noise(), 5180, null, null)
        Live.cells[1] = CellSample(0, null, 1, "405857", "Jio", "NR", "NR_SA", true, null, null, null,
            (-88 - 0.5 * xM).toInt() + noise(), -11, 8, 101, 636666, "n78", true, emptyList())
        Live.cells[2] = CellSample(0, null, 2, "40410", "Airtel", "LTE", "NR_NSA", true, (-114 + 0.6 * xM).toInt() + noise(),
            -12, 6, null, null, null, 212, 1650, "B3", false, emptyList())
    }

    fun clear() { Live.wifi = null; Live.cells.clear() }
}

/** Drives [Sim] every 2 s from the last tapped position while enabled. */
@Composable
fun SimDriver() {
    LaunchedEffect(Sim.enabled) {
        if (!Sim.enabled) { Sim.clear(); return@LaunchedEffect }
        while (true) {
            val x = FloorState.taps.lastOrNull()?.let { FloorState.toMetres(it)?.x } ?: 10.0
            Sim.tick(x)
            delay(2000)
        }
    }
}

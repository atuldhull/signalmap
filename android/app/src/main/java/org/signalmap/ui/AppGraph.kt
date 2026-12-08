package org.signalmap.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.signalmap.cell.StubCellSource
import org.signalmap.core.CellSource
import org.signalmap.core.SampleSink
import org.signalmap.data.LogSink
import androidx.compose.ui.graphics.ImageBitmap
import org.signalmap.floorplan.FloorState
import org.signalmap.floorplan.Pt
import org.signalmap.position.GpsPositionSource
import org.signalmap.position.TapPositionSource

const val PREFS = "signalmap"
const val KEY_LAPTOP = "laptop_addr"     // "ip:port" of the laptop backend; B's uploader reads this

data class WalkInfo(val startedAt: Long, val durationMs: Long, val taps: List<Pt>, val plan: ImageBitmap?, val track: List<TrackPt> = emptyList())

/** Wiring of the three roles' parts. B and C swap in their real classes here. */
object AppGraph {
    val position = TapPositionSource(calibRmseM = { FloorState.rmseM })
    var gps: GpsPositionSource? = null        // needs a Context: set in MainActivity.onCreate
    val cell: CellSource = StubCellSource()   // C: replace with the real CellSource
    val sink: SampleSink = LiveTee(LogSink()) // B: replace LogSink() with the Room-backed sink (keep LiveTee)

    var surveying by mutableStateOf(false); private set
    var outdoor by mutableStateOf(false); private set   // the running walk uses GPS, not plan taps
    val walks = mutableStateListOf<WalkInfo>()   // this app run only; B's storage replaces it
    var startedAt = 0L; private set

    // B: move start/stop into SurveyService (location foreground service). Keep it started from the
    // visible "Start walk" button: Android 14+ only allows that from the foreground.
    /** False if a walk is already running, or GPS is unavailable for an outdoor walk. */
    fun startSurvey(outdoor: Boolean = false): Boolean {
        if (surveying) return false
        if (outdoor) {
            if (gps?.startChecked(sink) != true) return false
            Live.track.clear()
        } else {
            FloorState.taps.clear(); FloorState.tapColors.clear()
            position.start(sink)
        }
        cell.start(sink)
        this.outdoor = outdoor
        startedAt = System.currentTimeMillis()
        surveying = true
        return true
    }

    fun stopSurvey() {
        if (!surveying) return
        if (outdoor) gps?.stop() else position.stop()
        cell.stop()
        surveying = false
        walks.add(0, if (outdoor) WalkInfo(startedAt, System.currentTimeMillis() - startedAt, emptyList(), null, Live.track.toList())
                     else WalkInfo(startedAt, System.currentTimeMillis() - startedAt, FloorState.taps.toList(), FloorState.image))
    }
}

/** "host:port" of the laptop, e.g. 192.168.43.10:8000, trimmed; null if malformed or the port is out of range. */
fun parseLaptopAddr(s: String): String? {
    val m = Regex("""([A-Za-z0-9.-]{1,253}):(\d{1,5})""").matchEntire(s.trim()) ?: return null
    return s.trim().takeIf { m.groupValues[2].toInt() in 1..65535 }
}

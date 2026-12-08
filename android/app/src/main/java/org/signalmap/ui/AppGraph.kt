package org.signalmap.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.signalmap.cell.AndroidCellSource
import org.signalmap.core.CellSource
import org.signalmap.core.SampleSink
import org.signalmap.data.LogSink
import org.signalmap.floorplan.FloorState
import org.signalmap.position.TapPositionSource

const val PREFS = "signalmap"
const val KEY_LAPTOP = "laptop_addr"     // "ip:port" of the laptop backend; B's uploader reads this

data class WalkInfo(val startedAt: Long, val durationMs: Long, val taps: Int)

/** Wiring of the three roles' parts. B and C swap in their real classes here. */
object AppGraph {
    val position = TapPositionSource()
    private lateinit var cellReader: AndroidCellSource
    val cell: CellSource get() = cellReader
    val sink: SampleSink = LiveTee(LogSink()) // B: replace LogSink() with the Room-backed sink (keep LiveTee)

    var surveying by mutableStateOf(false); private set
    val walks = mutableStateListOf<WalkInfo>()   // this app run only; B's storage replaces it
    var startedAt = 0L; private set
    private var surveyStartedElapsedMs = 0L

    fun initialize(context: Context) {
        if (!::cellReader.isInitialized) {
            cellReader = AndroidCellSource(context, sessionStartElapsedMs = { surveyStartedElapsedMs })
        }
    }

    // B: move start/stop into SurveyService (location foreground service). Keep it started from the
    // visible "Start walk" button: Android 14+ only allows that from the foreground.
    fun startSurvey() {
        FloorState.taps.clear()
        Live.cells.clear()
        surveyStartedElapsedMs = SystemClock.elapsedRealtime()
        position.start(sink)
        cell.start(sink)
        startedAt = System.currentTimeMillis()
        surveying = true
    }

    fun stopSurvey() {
        position.stop()
        cell.stop()
        surveying = false
        walks.add(0, WalkInfo(startedAt, System.currentTimeMillis() - startedAt, FloorState.taps.size))
    }
}

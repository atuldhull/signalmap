package org.signalmap.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import org.signalmap.cell.AndroidCellSource
import org.signalmap.collect.SurveyConfig
import org.signalmap.collect.SurveyService
import org.signalmap.collect.SurveyWiring
import org.signalmap.core.CellSource
import org.signalmap.core.PositionSource
import org.signalmap.core.SampleSink
import org.signalmap.data.RecordingSink
import org.signalmap.floorplan.FloorState
import org.signalmap.floorplan.Pt
import org.signalmap.position.GpsPositionSource
import org.signalmap.position.StepSensors
import org.signalmap.position.TapPositionSource

const val PREFS = "signalmap"
const val KEY_LAPTOP = "laptop_addr"     // "ip:port" of the laptop backend; B's uploader reads this

data class WalkInfo(val startedAt: Long, val durationMs: Long, val taps: List<Pt>, val plan: ImageBitmap?, val track: List<TrackPt> = emptyList())

/**
 * Wiring of the three roles' parts: A's position sources, C's cellular reader and B's survey service.
 * Start walk starts B's SurveyService, which starts the readers and records every sample; the live view
 * sees the same samples through LiveTee.
 */
object AppGraph {
    val position = TapPositionSource(calibRmseM = { FloorState.rmseM })
    var gps: GpsPositionSource? = null        // needs a Context: set in MainActivity.onCreate
    private lateinit var cellReader: AndroidCellSource
    val cell: CellSource get() = cellReader
    val sink: SampleSink = LiveTee(RecordingSink)
    private lateinit var app: Context

    var surveying by mutableStateOf(false); private set
    var outdoor by mutableStateOf(false); private set   // the running walk uses GPS, not plan taps
    val walks = mutableStateListOf<WalkInfo>()   // this app run only; B's exports are the stored walks
    var startedAt = 0L; private set
    private var surveyStartedElapsedMs = 0L

    fun initialize(context: Context) {
        if (::cellReader.isInitialized) return
        app = context.applicationContext
        cellReader = AndroidCellSource(app, sessionStartElapsedMs = { surveyStartedElapsedMs })
        SurveyWiring.cellSource = cellReader
        SurveyWiring.sink = sink
        SurveyWiring.floor = { FloorState.floor(FloorState.floorId) }
        position.sensors = StepSensors(app)
    }

    /** False if a walk is already running, or GPS is unavailable for an outdoor walk. Call from the visible screen. */
    fun startSurvey(outdoor: Boolean = false): Boolean {
        if (surveying) return false
        val pos: PositionSource = if (outdoor) gps ?: return false else position
        if (outdoor && !hasPreciseLocation(app)) return false
        if (outdoor) Live.track.clear() else { FloorState.taps.clear(); FloorState.tapColors.clear() }
        Live.cells.clear()
        SurveyWiring.positionSource = pos
        surveyStartedElapsedMs = SystemClock.elapsedRealtime()
        SurveyService.start(app, SurveyConfig(mode = if (outdoor) "outdoor" else "indoor", floorId = if (outdoor) null else FloorState.floorId,
            scanThrottleDisabled = SurveyConfig.scanThrottleDisabled(app), elapsedStartMs = surveyStartedElapsedMs))   // one clock: the session and C's reader share this origin
        this.outdoor = outdoor
        startedAt = System.currentTimeMillis()
        surveying = true
        return true
    }

    fun stopSurvey() {
        if (!surveying) return
        SurveyService.stop(app)          // stops the readers, then saves the session and uploads it if a laptop is set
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

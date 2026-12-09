package org.signalmap.collect

import android.content.Context
import org.json.JSONObject
import org.signalmap.core.CellSource
import org.signalmap.core.PositionSource
import org.signalmap.core.SampleSink
import org.signalmap.data.PreviewTarget
import org.signalmap.data.Profiles
import org.signalmap.data.RecordingSink
import org.signalmap.data.SessionRecorder
import org.signalmap.engine.GridPreview
import org.signalmap.engine.PreviewEngine
import org.signalmap.engine.PreviewFloor
import org.signalmap.floorplan.Floor

/**
 * Where A's AppGraph plugs the three roles together, so B's service never constructs ui/, position/ or cell/ classes.
 * Set once at app start, e.g. in AppGraph:
 *   SurveyWiring.positionSource = position          // A: the same TapPositionSource the plan screen taps
 *   SurveyWiring.cellSource = cell                  // C
 *   SurveyWiring.sink = sink                        // A: LiveTee(RecordingSink), so the live view still sees samples
 *   SurveyWiring.floor = { FloorState.floor(floorId) }
 * Then "Start walk" calls SurveyService.start(context, SurveyConfig(...)) and "Stop" calls SurveyService.stop(context).
 */
object SurveyWiring {
    @Volatile var cellSource: CellSource = NoCellSource
    @Volatile var positionSource: PositionSource = NoPositionSource
    @Volatile var sink: SampleSink = RecordingSink
    @Volatile var floor: () -> Floor? = { null }
}

private object NoCellSource : CellSource {
    override fun start(sink: SampleSink) = Unit
    override fun stop() = Unit
    override fun subscriptions(): List<Pair<Int, String>> = emptyList()
}

private object NoPositionSource : PositionSource {
    override fun start(sink: SampleSink) = Unit
    override fun stop() = Unit
    override fun tap(xM: Double, yM: Double) = Unit
}

/** Options chosen on A's survey screen; passed to SurveyService.start(). */
data class SurveyConfig(
    val mode: String = "indoor",              // indoor | outdoor
    val protocol: String = "S2",              // S1 | S2 | S3 | S4
    val floorId: String? = null,
    val wifiSsid: String? = null,             // null = the network the phone is connected to
    val laptopUrl: String? = null,            // e.g. http://192.168.43.10:8000 ; null = A's saved "laptop_addr", if any
    val probeEnabled: Boolean = true,         // 5 x RTT to <laptop>/ping at each S1 stop
    val autoUpload: Boolean = true,           // POST /ingest when the survey stops
    val scanThrottleDisabled: Boolean? = null, // developer toggle state if known (doc 08 phone checklist)
    /**
     * SystemClock.elapsedRealtime() the app took when "Start walk" was pressed, so the session, C's cell reader and the
     * position source share one origin exactly. Null = the service takes it. Ignored if it is in the future.
     */
    val elapsedStartMs: Long? = null,
) {
    fun toJson(): String = JSONObject().put("mode", mode).put("protocol", protocol).put("floorId", floorId ?: JSONObject.NULL)
        .put("wifiSsid", wifiSsid ?: JSONObject.NULL).put("laptopUrl", laptopUrl ?: JSONObject.NULL)
        .put("probeEnabled", probeEnabled).put("autoUpload", autoUpload)
        .put("scanThrottleDisabled", scanThrottleDisabled ?: JSONObject.NULL)
        .put("elapsedStartMs", elapsedStartMs ?: JSONObject.NULL).toString()

    companion object {
        fun fromJson(s: String): SurveyConfig {
            val o = JSONObject(s)
            fun str(k: String) = if (o.isNull(k)) null else o.getString(k)
            return SurveyConfig(o.getString("mode"), o.getString("protocol"), str("floorId"), str("wifiSsid"), str("laptopUrl"),
                o.getBoolean("probeEnabled"), o.getBoolean("autoUpload"),
                if (o.isNull("scanThrottleDisabled")) null else o.getBoolean("scanThrottleDisabled"),
                if (!o.has("elapsedStartMs") || o.isNull("elapsedStartMs")) null else o.getLong("elapsedStartMs"))
        }

        /** The laptop address A's settings screen saves ("ip:port" in prefs "signalmap" / "laptop_addr"). */
        fun laptopUrlFromSettings(ctx: Context): String? =
            ctx.getSharedPreferences("signalmap", Context.MODE_PRIVATE).getString("laptop_addr", null)
                ?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.startsWith("http")) it else "http://$it" }

        /**
         * Developer option "Wi-Fi scan throttling": true if it is turned off (a scan every 10 s), false if it is on
         * (Android's default since 9: 4 scans per 2 min), null if the phone will not say.
         */
        fun scanThrottleDisabled(ctx: Context): Boolean? = runCatching {
            android.provider.Settings.Global.getInt(ctx.contentResolver, "wifi_scan_throttle_enabled", 1) == 0
        }.getOrNull()
    }
}

/** Live state for A's UI. Read from any thread. */
object SurveyRuntime {
    @Volatile var recorder: SessionRecorder? = null
        internal set
    @Volatile var lastExport: ExportResult? = null
        internal set
    /**
     * SystemClock.elapsedRealtime() at the start of the current (or last) survey: the t_ms origin of every row.
     * SurveyService sets it before it starts any source, so a source can convert absolute times in start():
     * t_ms = elapsedRealtimeMs - elapsedStartMs. 0 before the first survey.
     */
    @Volatile var elapsedStartMs: Long = 0L
        internal set
    /** The survey screen listens to keep the screen on while running (see KeepScreenOn). */
    @Volatile var listener: ((running: Boolean) -> Unit)? = null

    val running: Boolean get() = recorder != null

    /** On-device preview grid for A's preview/ screen. Call off the main thread (a few ms per call). */
    fun preview(ctx: Context, target: PreviewTarget): GridPreview? {
        val r = recorder ?: return null
        val f = SurveyWiring.floor()?.let { fl ->
            PreviewFloor(fl.accessibleArea.map { it[0] to it[1] }, fl.walls.map { line -> line.map { it[0] to it[1] } })
        }
        return PreviewEngine.compute(r.previewPoints(target), f, Profiles.load(ctx).engine(target.metric))
    }
}

data class ExportResult(val sessionId: String, val fileUri: android.net.Uri?, val uploaded: Boolean, val message: String)

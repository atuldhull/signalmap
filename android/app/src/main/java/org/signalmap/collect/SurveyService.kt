package org.signalmap.collect

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import org.signalmap.core.CellSource
import org.signalmap.core.PositionSource
import org.signalmap.data.Profiles
import org.signalmap.data.ProjectSettings
import org.signalmap.data.RecordingSink
import org.signalmap.data.SessionDb
import org.signalmap.data.SessionExporter
import org.signalmap.data.SessionRecorder
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Foreground service of type location (doc 07 §1: Android 14+ needs the type, and it must start from a visible
 * "Start walk" button). Owns every collector as a field (strong references) and the session recorder.
 *
 * A's UI: SurveyService.start(context, SurveyConfig(...)) / SurveyService.stop(context); read SurveyRuntime for state.
 */
class SurveyService : Service() {
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler
    private var wakeLock: PowerManager.WakeLock? = null
    private var recorder: SessionRecorder? = null
    private var wifi: WifiCollector? = null
    private var scans: ScanCollector? = null
    private var probe: PerfProbe? = null
    private var cell: CellSource? = null
    private var position: PositionSource? = null
    private var config: SurveyConfig? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (recorder == null) begin(SurveyConfig.fromJson(intent.getStringExtra(EXTRA_CONFIG)!!))
            ACTION_STOP -> end()
        }
        return START_NOT_STICKY   // a survey must not silently restart without the user
    }

    private fun begin(cfg: SurveyConfig) {
        startForeground(NOTIF_ID, notification("Survey running"), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        config = cfg
        thread = HandlerThread("signalmap-collect").apply { start() }
        handler = Handler(thread.looper)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "signalmap:survey").apply { acquire(MAX_SURVEY_MS) }

        val profiles = Profiles.load(this)
        val hasher = ProjectSettings.hasher(this)
        val db = SessionDb(this)
        val sessionId = UUID.randomUUID().toString()
        // One clock for everyone: the origin the app took at "Start walk" if given (A passes the same value to C's
        // reader), else now. Published before any source starts, for sources that read SurveyRuntime instead.
        val now = SystemClock.elapsedRealtime()
        val ert0 = cfg.elapsedStartMs?.takeIf { it in 0L..now } ?: now
        SurveyRuntime.elapsedStartMs = ert0
        val rec = SessionRecorder(db, QualityGate(profiles.gate()), sessionId, ert0, profiles.positionJoinMs())
        recorder = rec
        RecordingSink.attach(rec)

        // Everything goes through the app-wide sink (A wraps RecordingSink in LiveTee so the live view sees it too).
        val sink = SurveyWiring.sink
        val cellSource = SurveyWiring.cellSource
        cell = cellSource
        position = SurveyWiring.positionSource
        val w = WifiCollector(this, sink, rec::sessionMs, handler, hasher)
        wifi = w
        scans = ScanCollector(this, sink, rec::sessionMs, handler, hasher, cfg.scanThrottleDisabled)
        val laptop = cfg.laptopUrl ?: SurveyConfig.laptopUrlFromSettings(this)
        if (cfg.probeEnabled && laptop != null) {
            val p = PerfProbe(laptop, w, rec)
            probe = p
            rec.onDwellStart = { t -> p.runAt(t) }
        }

        w.start()
        scans!!.start()
        cellSource.start(sink)
        position!!.start(sink)
        // Header written once the first Wi-Fi reading (if any) tells us the SSID; refreshed at stop.
        db.putSession(sessionId, header(cfg, sessionId, ert0, cellSource, w.currentSsid).toString())
        SurveyRuntime.recorder = rec
        SurveyRuntime.listener?.invoke(true)
    }

    private fun end() {
        val rec = recorder ?: run { stopSelf(); return }
        val cfg = config!!
        position?.stop(); cell?.stop(); scans?.stop(); wifi?.stop(); probe?.stop()
        val ssid = wifi?.currentSsid
        val cellSource = cell
        RecordingSink.attach(null)
        SurveyRuntime.recorder = null
        SurveyRuntime.listener?.invoke(false)
        Thread({
            rec.finish()
            val db = SessionDb(this)
            val started = JSONObject(db.header(rec.sessionId)!!)   // keeps started_utc / elapsed_realtime_start_ms
            db.putSession(rec.sessionId, header(cfg, rec.sessionId, 0L, cellSource, ssid, started).toString())
            db.markEnded(rec.sessionId)
            SurveyRuntime.lastExport = export(db, rec.sessionId, cfg)
            handler.post {
                wakeLock?.let { if (it.isHeld) it.release() }
                thread.quitSafely()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }, "signalmap-export").start()
        recorder = null
    }

    private fun export(db: SessionDb, sessionId: String, cfg: SurveyConfig): ExportResult {
        val ex = SessionExporter(this, db)
        return try {
            val floor = if (cfg.mode == "indoor") SurveyWiring.floor() else null   // outdoor walks have no plan
            val json = ex.buildJson(sessionId, floor)
            val uri = ex.saveToDownloads(sessionId, json)
            val laptop = cfg.laptopUrl ?: SurveyConfig.laptopUrlFromSettings(this)
            if (cfg.autoUpload && laptop != null) {
                val (ok, msg) = ex.upload(laptop, json, floor)
                ExportResult(sessionId, uri, ok, if (ok) "Uploaded to laptop" else "Upload failed ($msg); share the file instead")
            } else ExportResult(sessionId, uri, false, "Saved to Downloads/SignalMap")
        } catch (e: Exception) {
            ExportResult(sessionId, null, false, "Export failed: ${e.message}")
        }
    }

    /** Session header (schema "session" object). On stop, the start-time fields of `previous` are kept. */
    private fun header(cfg: SurveyConfig, sessionId: String, ert0: Long, cellSource: CellSource?, ssid: String?,
                       previous: JSONObject? = null): JSONObject {
        val targets = JSONArray()
        (cfg.wifiSsid ?: ssid)?.let { targets.put(JSONObject().put("kind", "wifi").put("ssid", it)) }
        cellSource?.subscriptions()?.forEach { (sub, op) -> targets.put(JSONObject().put("kind", "cell").put("sub_id", sub).put("operator", op)) }
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "0"
        return JSONObject()
            .put("session_id", sessionId)
            .put("app_version", version)
            .put("device", JSONObject().put("anon_id", ProjectSettings.anonDeviceId(this)).put("manufacturer", Build.MANUFACTURER)
                .put("model", Build.MODEL).put("android", Build.VERSION.RELEASE))
            .put("started_utc", previous?.getString("started_utc") ?: Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
            .put("elapsed_realtime_start_ms", previous?.getLong("elapsed_realtime_start_ms") ?: ert0)
            .put("mode", cfg.mode).put("protocol", cfg.protocol)
            .put("floor_id", cfg.floorId ?: JSONObject.NULL)
            .put("scan_throttle_disabled", cfg.scanThrottleDisabled ?: JSONObject.NULL)
            .put("targets", targets)
    }

    private fun notification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Survey", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, CHANNEL)
            .setContentTitle("SignalMap")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        if (recorder != null) end()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "org.signalmap.collect.START"
        private const val ACTION_STOP = "org.signalmap.collect.STOP"
        private const val EXTRA_CONFIG = "config"
        private const val CHANNEL = "signalmap_survey"
        private const val NOTIF_ID = 17
        private const val MAX_SURVEY_MS = 2 * 60 * 60 * 1000L

        /** Call from a visible Activity after FINE + COARSE location (and phone state) are granted. */
        fun start(ctx: Context, config: SurveyConfig) {
            ctx.startForegroundService(Intent(ctx, SurveyService::class.java).setAction(ACTION_START).putExtra(EXTRA_CONFIG, config.toJson()))
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, SurveyService::class.java).setAction(ACTION_STOP))
        }
    }
}

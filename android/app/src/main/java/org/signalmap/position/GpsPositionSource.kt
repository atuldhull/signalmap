package org.signalmap.position

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.signalmap.core.PositionFix
import org.signalmap.core.PositionSource
import org.signalmap.core.SampleSink

const val GPS_REJECT_M = 15f   // fixes less accurate than this are dropped (doc 09, v3)
const val GPS_FLAG_M = 8f      // 8–15 m: kept, but shown as uncertain

enum class GpsVerdict { KEEP, FLAG, REJECT }

/** Accuracy gate for one fix; a fix with no accuracy estimate is rejected. */
fun gpsVerdict(accM: Float?): GpsVerdict = when {
    accM == null || !accM.isFinite() || accM < 0f || accM > GPS_REJECT_M -> GpsVerdict.REJECT
    accM > GPS_FLAG_M -> GpsVerdict.FLAG
    else -> GpsVerdict.KEEP
}

/**
 * Outdoor positioning: fused location, high accuracy, 1 Hz (min 500 ms), on its own looper thread.
 * Emits "gps" fixes with lat/lon; uncM = the fix's reported accuracy. Never used indoors (doc 09 §4.3).
 * Time base matches the other samples: ms since start() on the elapsedRealtime clock.
 */
class GpsPositionSource(private val ctx: Context) : PositionSource {
    private val client = LocationServices.getFusedLocationProviderClient(ctx)
    @Volatile private var sink: SampleSink? = null
    @Volatile private var t0 = 0L
    private var thread: HandlerThread? = null

    /** Kept, flagged and rejected fix counts for the current walk (read by the UI). */
    @Volatile var kept = 0; private set
    @Volatile var flagged = 0; private set
    @Volatile var rejected = 0; private set
    @Volatile var lastFix: PositionFix? = null; private set

    private val callback = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) { r.locations.forEach(::emit) }
    }

    /** False if precise location is not granted (the permission screen handles that). */
    @SuppressLint("MissingPermission")
    @Synchronized fun startChecked(sink: SampleSink): Boolean {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return false
        stop()
        kept = 0; flagged = 0; rejected = 0; lastFix = null
        t0 = SystemClock.elapsedRealtime(); this.sink = sink
        val th = HandlerThread("signalmap-gps").apply { start() }
        thread = th
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).setMinUpdateIntervalMillis(500).build()
        client.requestLocationUpdates(req, callback, th.looper)
        return true
    }

    override fun start(sink: SampleSink) { startChecked(sink) }

    @Synchronized override fun stop() {
        client.removeLocationUpdates(callback)
        thread?.quitSafely(); thread = null
        sink = null
    }

    override fun tap(xM: Double, yM: Double) {}   // outdoors there is no plan to tap

    private fun emit(l: Location) {
        val s = sink ?: return
        val acc = if (l.hasAccuracy()) l.accuracy else null
        when (gpsVerdict(acc)) {
            GpsVerdict.REJECT -> { rejected++; return }
            GpsVerdict.FLAG -> flagged++
            GpsVerdict.KEEP -> kept++
        }
        val tMs = (l.elapsedRealtimeNanos / 1_000_000 - t0).coerceAtLeast(0)
        val fix = PositionFix(tMs, "gps", null, null, l.latitude, l.longitude, acc, acc!!)
        lastFix = fix
        s.position(fix)
    }
}

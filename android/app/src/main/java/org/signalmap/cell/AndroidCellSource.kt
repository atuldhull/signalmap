package org.signalmap.cell

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.location.LocationManager
import android.os.SystemClock
import android.telephony.CellInfo
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Log
import org.signalmap.core.CellSample
import org.signalmap.core.CellSource
import org.signalmap.core.SampleSink
import org.signalmap.core.ServiceSample
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

data class CellularStatus(val mode: String?, val nrReported: Boolean, val displayOverride: Int)

/** Call start after the survey service has recorded its elapsed-realtime origin. */
class AndroidCellSource(
    context: Context,
    private val sessionStartElapsedMs: () -> Long,
) : CellSource {
    private val app = context.applicationContext
    private val telephony = app.getSystemService(TelephonyManager::class.java)
    private val subscriptionManager = app.getSystemService(SubscriptionManager::class.java)
    private val location = app.getSystemService(LocationManager::class.java)
    private val lifecycle = Any()

    @Volatile private var current: Survey? = null

    val activeDataSubscriptionId: Int?
        get() {
            val survey = current
            return if (survey != null) survey.activeDataSubId else defaultActiveDataSubId()
        }

    fun radioStatus(subId: Int): CellularStatus? = current?.statuses?.get(subId)

    override fun subscriptions(): List<Pair<Int, String>> = activeSims().map { sim ->
        sim.id to (sim.operator ?: "SIM ${sim.slot + 1}")
    }

    override fun start(sink: SampleSink) {
        synchronized(lifecycle) {
            if (current != null || telephony == null) return
            if (!hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) || location?.isLocationEnabled != true) {
                Log.w(TAG, "Cellular survey requires Precise location and enabled location services")
                return
            }
            if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) {
                Log.w(TAG, "Cellular survey requires phone state permission for subscription attribution")
                return
            }
            val origin = sessionStartElapsedMs()
            require(origin in 0L..SystemClock.elapsedRealtime()) { "Invalid survey elapsed-realtime origin" }
            val survey = Survey(sink, origin)
            current = survey
            survey.start()
        }
    }

    override fun stop() {
        synchronized(lifecycle) {
            val survey = current ?: return
            current = null
            survey.stop()
        }
    }

    private fun hasPermission(permission: String): Boolean =
        app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun activeSims(): List<Sim> {
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) return emptyList()
        return readTelephony("list active subscriptions") {
            subscriptionManager?.activeSubscriptionInfoList.orEmpty().map { info ->
                val plmn = networkCode(info.mccString, info.mncString)
                Sim(info.subscriptionId, info.simSlotIndex, plmn, IndianOperators.label(plmn, info.carrierName?.toString()))
            }
        }.orEmpty()
    }

    private fun defaultActiveDataSubId(): Int? {
        if (telephony == null) return null
        val id = readTelephony("read active data subscription") {
            SubscriptionManager.getActiveDataSubscriptionId()
        }
        return id?.takeIf { it >= 0 }
    }

    private inner class Survey(private val sink: SampleSink, private val origin: Long) {
        private val worker = ScheduledThreadPoolExecutor(1) { task -> Thread(task, "SignalMap-Cellular") }.apply {
            setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
            setContinueExistingPeriodicTasksAfterShutdownPolicy(false)
            removeOnCancelPolicy = true
        }
        private val callbackExecutor = Executor { task ->
            if (current === this) {
                try {
                    worker.execute { if (current === this) task.run() }
                } catch (_: RejectedExecutionException) {
                    // A radio callback can race with survey teardown.
                }
            }
        }
        private val radios = mutableMapOf<Int, Radio>()
        private val motion = CellMotion(app.getSystemService(SensorManager::class.java))
        private var tick: java.util.concurrent.ScheduledFuture<*>? = null
        @Volatile var statuses = emptyMap<Int, CellularStatus>()
            private set
        @Volatile var activeDataSubId: Int? = null
            private set

        fun start() {
            motion.start()
            tick = worker.scheduleWithFixedDelay(::poll, 0, POLL_MS, TimeUnit.MILLISECONDS)
        }

        fun stop() {
            motion.stop()
            tick?.cancel(false)
            worker.execute {
                radios.values.forEach(Radio::close)
                radios.clear()
            }
            worker.shutdown()
        }

        private fun poll() {
            if (current !== this) return
            activeDataSubId = defaultActiveDataSubId()
            val sims = activeSims().associateBy(Sim::id)
            for (id in radios.keys.toList()) {
                val radio = radios.getValue(id)
                if (sims[id] != radio.sim) {
                    radios.remove(id)?.close()
                    statuses = statuses - id
                }
            }
            for (sim in sims.values) {
                if (sim.id !in radios) {
                    val manager = readTelephony("open subscription") {
                        telephony?.createForSubscriptionId(sim.id)
                    } ?: continue
                    radios[sim.id] = Radio(sim, manager).also(Radio::open)
                }
            }
            radios.values.forEach(Radio::poll)
        }

        private fun emit(sample: CellSample) = synchronized(lifecycle) {
            if (current === this) sink.cell(sample)
        }

        private fun emit(sample: ServiceSample) = synchronized(lifecycle) {
            if (current === this) sink.service(sample)
        }

        private inner class Radio(val sim: Sim, private val manager: TelephonyManager) : RadioEvents {
            private var releaseListener: (() -> Unit)? = null
            private var lastService: String? = null
            private var measurementNotBefore = origin
            private var networkType = TelephonyManager.NETWORK_TYPE_UNKNOWN
            private var overrideType = 0
            private var registeredRat: String? = null
            private var pendingRequestId: Long? = null
            private var nextRequestId = 0L
            private var requestedAt = 0L
            private var closed = false
            private var latestSignal: TimedSignal? = null
            private var lastSignalFallback = -1L
            private val seen = mutableMapOf<CellKey, Long>()
            private val servingMetricTimes = mutableMapOf<String, Long>()
            private val quirks = SignalQuirks()
            private var nrMeasuredAt: Long? = null
            private var latestNrCell: Pair<Long, SignalMetrics>? = null
            private var secondaryNrAt: Long? = null

            fun open() {
                networkType = readTelephony("read data network type") { manager.dataNetworkType } ?: networkType
                releaseListener = readTelephony("register radio listener") {
                    registerRadioListener(manager, callbackExecutor, this)
                }
                publishStatus(SystemClock.elapsedRealtime())
            }

            fun close() {
                closed = true
                releaseListener?.let { release -> readTelephony("unregister radio listener", release) }
                releaseListener = null
            }

            fun poll() {
                val now = SystemClock.elapsedRealtime()
                if (releaseListener == null) {
                    readTelephony("read service state") { manager.serviceState }?.let(::onService)
                    readTelephony("read signal strength") { manager.signalStrength }?.let(::onSignal)
                }
                emitSignalFallback(now)
                publishStatus(now)
                if (pendingRequestId != null && now - requestedAt < MAX_RADIO_AGE_MS) return
                val requestId = ++nextRequestId
                requestedAt = now
                pendingRequestId = requestId
                val callback = object : TelephonyManager.CellInfoCallback() {
                    override fun onCellInfo(cellInfo: MutableList<CellInfo>) {
                        if (!completeRequest(requestId)) return
                        acceptCells(cellInfo, scoped = true)
                    }

                    override fun onError(errorCode: Int, detail: Throwable?) {
                        completeRequest(requestId)
                    }
                }
                val started = readTelephony("request cell update") { manager.requestCellInfoUpdate(callbackExecutor, callback) }
                if (started == null) completeRequest(requestId)
            }

            private fun completeRequest(id: Long): Boolean {
                if (closed || pendingRequestId != id) return false
                pendingRequestId = null
                return true
            }

            override fun onCells(cells: List<CellInfo>) = acceptCells(cells, scoped = false)

            private fun acceptCells(cells: List<CellInfo>, scoped: Boolean) {
                if (closed || !canMeasure()) return
                val now = SystemClock.elapsedRealtime()
                seen.entries.removeAll { now - it.value > MAX_RADIO_AGE_MS }
                val servingPlmn = readTelephony("read serving PLMN") { manager.networkOperator }
                    ?.takeIf { it.isNotEmpty() } ?: sim.plmn
                val canIdentifyCallback = radios.size == 1 ||
                    (servingPlmn != null && servingPlmn == sim.plmn &&
                        radios.values.count { it.sim.plmn == servingPlmn } == 1)
                val fresh = cells.mapNotNull { cell ->
                    val ts = modemTimestamp(cell)
                    val reading = cellReading(cell) ?: return@mapNotNull null
                    if (!isFreshRadioTime(ts, measurementNotBefore, now, seen[reading.key] ?: -1L)) {
                        return@mapNotNull null
                    }
                    if (!scoped && (!canIdentifyCallback || radios.size > 1 && reading.plmn != servingPlmn)) {
                        return@mapNotNull null
                    }
                    if (!reading.registered && (reading.plmn == null || reading.plmn != servingPlmn)) {
                        return@mapNotNull null
                    }
                    ts to reading
                }.sortedBy { it.first }

                val serving = fresh.filter { it.second.registered }
                val primary = serving.filterNot { it.second.secondary }
                val actualRat = radioRat(networkType)
                val servingRat = primary.lastOrNull { it.second.rat == actualRat }?.second?.rat
                    ?: primary.lastOrNull { it.second.rat == "LTE" }?.second?.rat
                    ?: primary.lastOrNull()?.second?.rat
                if (servingRat != null) registeredRat = servingRat
                for ((ts, reading) in serving) {
                    if (reading.lte?.available == true || reading.nr?.available == true) {
                        servingMetricTimes[reading.rat] = maxOf(servingMetricTimes[reading.rat] ?: -1L, ts)
                    }
                    if (reading.nr?.available == true) {
                        recordNr(ts)
                        if (ts >= (latestNrCell?.first ?: -1L)) latestNrCell = ts to reading.nr
                    }
                    // NR in use while the network type says LTE is 5G NSA, whether the modem marks the NR cell
                    // secondary or registered (seen on the emulator and some modems): rows then say NR_NSA, not "LTE"
                    if (reading.secondary || reading.rat == "NR") secondaryNrAt = maxOf(secondaryNrAt ?: -1L, ts)
                }

                for ((ts, reading) in fresh) {
                    if (ts <= (seen[reading.key] ?: -1L)) continue
                    if (emitReading(reading, ts, ts, now)) seen[reading.key] = ts
                }
                publishStatus(now)
            }

            override fun onSignal(signal: SignalStrength) {
                if (closed || !canMeasure()) return
                val now = SystemClock.elapsedRealtime()
                val ts = signal.timestampMillis
                if (!isFreshRadioTime(ts, measurementNotBefore, now, latestSignal?.at ?: -1L)) return
                val lte = signal.getCellSignalStrengths(CellSignalStrengthLte::class.java)
                    .asSequence().map(::lteMetrics).firstOrNull(SignalMetrics::available)
                val nr = signal.getCellSignalStrengths(CellSignalStrengthNr::class.java)
                    .asSequence().map(::nrMetrics).firstOrNull(SignalMetrics::available)
                latestSignal = TimedSignal(ts, lte, nr)
                if (nr != null) recordNr(ts)
                publishStatus(now)
            }

            private fun emitSignalFallback(now: Long) {
                val signal = latestSignal ?: return
                if (!isFreshRadioTime(signal.at, measurementNotBefore, now, lastSignalFallback)) return
                if (!canMeasure()) return
                val mode = modeAt(now) ?: return
                val lte = signal.lte
                if (lte != null && (mode == "LTE" || mode == "NR_NSA") && !hasMatchingCell("LTE", signal.at)) {
                    emitReading(RadioReading("LTE", true, null, null, null, lte = lte), signal.at, null, now)
                }
                val nr = signal.nr
                if (nr != null && (mode == "NR_SA" || mode == "NR_NSA") && !hasMatchingCell("NR", signal.at)) {
                    emitReading(RadioReading("NR", true, null, null, null, nr = nr), signal.at, null, now)
                }
                lastSignalFallback = signal.at
            }

            private fun hasMatchingCell(rat: String, at: Long): Boolean =
                servingMetricTimes[rat]?.let { it >= at - POLL_MS } == true

            private fun canMeasure(): Boolean = lastService == null || lastService == "IN_SERVICE"

            override fun onService(state: ServiceState) {
                if (closed) return
                val label = serviceLabel(state.state) ?: return
                if (label == lastService) return
                val now = SystemClock.elapsedRealtime()
                if (lastService != null || label != "IN_SERVICE") {
                    measurementNotBefore = now
                    latestSignal = null
                    nrMeasuredAt = null
                    latestNrCell = null
                    secondaryNrAt = null
                    registeredRat = null
                    servingMetricTimes.clear()
                    quirks.reset()
                }
                lastService = label
                emit(ServiceSample(now - origin, sim.id, label))
                publishStatus(now)
            }

            override fun onDisplay(networkType: Int, overrideType: Int) {
                if (closed) return
                val now = SystemClock.elapsedRealtime()
                val previousMode = modeAt(now)
                this.networkType = networkType
                this.overrideType = overrideType
                val currentMode = modeAt(now)
                if (previousMode != null && previousMode != currentMode && latestSignal?.nr == null) nrMeasuredAt = null
                publishStatus(now)
            }

            override fun onActiveDataChanged(subId: Int) {
                if (closed) return
                activeDataSubId = subId.takeIf { it >= 0 }
            }

            private fun recordNr(ts: Long) {
                nrMeasuredAt = maxOf(nrMeasuredAt ?: -1L, ts)
            }

            private fun modeAt(now: Long): String? = radioMode(
                networkType, overrideType, registeredRat,
                hasSecondaryNr = secondaryNrAt?.let { isFreshRadioTime(it, measurementNotBefore, now) } == true,
            )

            private fun publishStatus(now: Long) {
                val mode = if (canMeasure()) modeAt(now) else null
                statuses = statuses + (sim.id to CellularStatus(mode, reportedNr(mode, nrMeasuredAt, now), overrideType))
            }

            private fun emitReading(reading: RadioReading, at: Long, modemTs: Long?, now: Long): Boolean {
                val mode = modeAt(now) ?: return false
                val lte = reading.lte
                val nr = if (mode == "NR_NSA" && reading.rat == "LTE" && reading.registered) {
                    latestNrCell?.takeIf { kotlin.math.abs(at - it.first) <= POLL_MS }?.second
                        ?: latestSignal?.takeIf { kotlin.math.abs(at - it.at) <= POLL_MS }?.nr
                } else reading.nr
                emit(CellSample(
                    tMs = at - origin, modemTsMs = modemTs, subId = sim.id,
                    mccMnc = reading.plmn ?: sim.plmn, operator = sim.operator,
                    rat = reading.rat, mode = mode, serving = reading.registered,
                    rsrp = lte?.power, rsrq = lte?.quality, sinr = lte?.ratio,
                    ssRsrp = nr?.power, ssRsrq = nr?.quality, ssSinr = nr?.ratio,
                    pci = reading.pci, arfcn = reading.arfcn, band = bandLabel(reading),
                    nrReported = nr?.available == true || reading.registered && reportedNr(mode, nrMeasuredAt, now),
                    flags = quirks.flags(reading.copy(nr = nr), at - origin, reading.registered && motion.isMovingAt(at)),
                ))
                if (reading.registered && Log.isLoggable(TAG, Log.DEBUG)) {
                    Log.d(TAG, "SIM ${sim.slot + 1} $mode ${reading.rat} RSRP=${lte?.power} SS-RSRP=${nr?.power}")
                }
                return true
            }
        }
    }

    private data class TimedSignal(val at: Long, val lte: SignalMetrics?, val nr: SignalMetrics?)
    private data class Sim(val id: Int, val slot: Int, val plmn: String?, val operator: String?)

    private companion object {
        const val TAG = "SignalMapCell"
        const val POLL_MS = 2_000L

        fun <T> readTelephony(action: String, read: () -> T): T? = try {
            read()
        } catch (error: SecurityException) {
            Log.w(TAG, "Cannot $action: ${error.javaClass.simpleName}")
            null
        } catch (error: IllegalStateException) {
            Log.w(TAG, "Cannot $action: ${error.javaClass.simpleName}")
            null
        } catch (error: UnsupportedOperationException) {
            Log.w(TAG, "Cannot $action: ${error.javaClass.simpleName}")
            null
        }
    }
}

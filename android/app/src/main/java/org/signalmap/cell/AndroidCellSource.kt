package org.signalmap.cell

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.READ_PHONE_STATE
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.LocationManager
import android.os.SystemClock
import android.telephony.CellInfo
import android.telephony.CellInfoLte
import android.telephony.CellSignalStrengthLte
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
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

class AndroidCellSource(
    context: Context,
    private val sessionStartElapsedMs: () -> Long = SystemClock::elapsedRealtime,
) : CellSource {
    private val app = context.applicationContext
    private val telephony = app.getSystemService(TelephonyManager::class.java)
    private val subscriptions = app.getSystemService(SubscriptionManager::class.java)
    private val lock = Any()
    @Volatile private var current: Survey? = null

    override fun subscriptions(): List<Pair<Int, String>> = availableSims().map { info ->
        info.subscriptionId to (info.carrierName?.toString()?.takeIf(String::isNotBlank)
            ?: "SIM ${info.simSlotIndex + 1}")
    }

    override fun start(sink: SampleSink) = synchronized(lock) {
        if (current != null) return@synchronized
        if (app.checkSelfPermission(ACCESS_FINE_LOCATION) != PERMISSION_GRANTED ||
            app.getSystemService(LocationManager::class.java)?.isLocationEnabled != true) return@synchronized
        val sims = availableSims()
        val dataSim = radioCall { SubscriptionManager.getActiveDataSubscriptionId() }
        val sim = sims.firstOrNull { it.subscriptionId == dataSim } ?: sims.firstOrNull() ?: return@synchronized
        val manager = telephony?.let { radioCall { it.createForSubscriptionId(sim.subscriptionId) } } ?: return@synchronized
        val startedAt = sessionStartElapsedMs()
        require(startedAt in 0L..SystemClock.elapsedRealtime()) { "Expected the survey elapsed-realtime origin" }
        val survey = Survey(sink, manager, sim, startedAt)
        current = survey
        survey.start()
    }

    override fun stop() = synchronized(lock) {
        val survey = current ?: return@synchronized
        current = null
        survey.stop()
    }

    private fun availableSims(): List<SubscriptionInfo> =
        if (app.checkSelfPermission(READ_PHONE_STATE) == PERMISSION_GRANTED) {
            radioCall { subscriptions?.activeSubscriptionInfoList }.orEmpty()
        } else emptyList()

    private inner class Survey(
        private val sink: SampleSink,
        private val manager: TelephonyManager,
        private val sim: SubscriptionInfo,
        private val origin: Long,
    ) {
        private val worker = ScheduledThreadPoolExecutor(1) { Thread(it, "SignalMap-Cellular") }
        private val callbackExecutor = Executor { task ->
            if (current === this) try {
                worker.execute { if (current === this) task.run() }
            } catch (_: RejectedExecutionException) {
                // A callback may race with shutdown.
            }
        }
        private var lastCellAt = -1L
        private var lastService: String? = null
        private var earliestCellAt = origin
        private var lastSignal: SignalStrength? = null
        private var registered = false

        private val listener = object : TelephonyCallback(), TelephonyCallback.CellInfoListener,
            TelephonyCallback.SignalStrengthsListener, TelephonyCallback.ServiceStateListener {
            override fun onCellInfoChanged(cells: MutableList<CellInfo>) = accept(cells)
            override fun onSignalStrengthsChanged(signalStrength: SignalStrength) { lastSignal = signalStrength }
            override fun onServiceStateChanged(state: ServiceState) {
                val label = when (state.state) {
                    ServiceState.STATE_IN_SERVICE -> "IN_SERVICE"
                    ServiceState.STATE_OUT_OF_SERVICE -> "OUT_OF_SERVICE"
                    ServiceState.STATE_EMERGENCY_ONLY -> "EMERGENCY_ONLY"
                    ServiceState.STATE_POWER_OFF -> "POWER_OFF"
                    else -> return
                }
                if (lastService == label) return
                val now = SystemClock.elapsedRealtime()
                if (lastService != null || label != "IN_SERVICE") earliestCellAt = now
                lastService = label
                synchronized(lock) {
                    if (current === this@Survey) sink.service(ServiceSample(now - origin, sim.subscriptionId, label))
                }
            }
        }
        private val pollCallback = object : TelephonyManager.CellInfoCallback() {
            override fun onCellInfo(cellInfo: MutableList<CellInfo>) = accept(cellInfo)
        }

        fun start() {
            worker.scheduleWithFixedDelay({
                if (current !== this) return@scheduleWithFixedDelay
                if (!registered) {
                    registered = radioCall { manager.registerTelephonyCallback(callbackExecutor, listener) } != null
                }
                radioCall { manager.requestCellInfoUpdate(callbackExecutor, pollCallback) }
            }, 0, 2_000, TimeUnit.MILLISECONDS)
        }

        fun stop() {
            worker.execute { if (registered) radioCall { manager.unregisterTelephonyCallback(listener) } }
            worker.shutdown()
        }

        private fun accept(cells: List<CellInfo>) {
            if (lastService != null && lastService != "IN_SERVICE") return
            val now = SystemClock.elapsedRealtime()
            val matchingPlmn = radioCall { manager.networkOperator }?.takeIf(String::isNotBlank)
            val cell = cells.filterIsInstance<CellInfoLte>().filter { candidate ->
                val id = candidate.cellIdentity
                val plmn = id.mccString?.let { mcc -> id.mncString?.let { mcc + it } }
                candidate.isRegistered && (matchingPlmn == null || plmn == null || matchingPlmn == plmn) &&
                    isFreshCellTimestamp(candidate.timestampMillis, earliestCellAt, now, lastCellAt)
            }.maxByOrNull { it.timestampMillis } ?: return
            val ts = cell.timestampMillis
            val strength = cell.cellSignalStrength
            val signal = lastSignal?.takeIf { now - it.timestampMillis in 0L..2_000L && it.timestampMillis >= earliestCellAt }
                ?.getCellSignalStrengths(CellSignalStrengthLte::class.java)?.singleOrNull()
            val id = cell.cellIdentity
            val sample = CellSample(
                tMs = ts - origin, modemTsMs = ts, subId = sim.subscriptionId, mccMnc = matchingPlmn,
                operator = sim.carrierName?.toString(), rat = "LTE", mode = "LTE", serving = true,
                rsrp = availableValue(strength.rsrp), rsrq = availableValue(strength.rsrq),
                sinr = availableValue(strength.rssnr) ?: signal?.rssnr?.let(::availableValue),
                ssRsrp = null, ssRsrq = null, ssSinr = null, pci = availableValue(id.pci),
                arfcn = availableValue(id.earfcn), band = null, nrReported = false, flags = emptyList(),
            )
            synchronized(lock) {
                if (current !== this) return
                sink.cell(sample)
                lastCellAt = ts
            }
            Log.d(TAG, "SIM ${sim.simSlotIndex + 1} LTE RSRP=${sample.rsrp}")
        }
    }
}

private const val TAG = "SignalMapCell"

internal fun availableValue(value: Int): Int? = value.takeUnless { it == CellInfo.UNAVAILABLE }

internal fun isFreshCellTimestamp(at: Long, origin: Long, now: Long, previous: Long): Boolean =
    at >= origin && at > previous && at <= now && now - at <= 10_000L

private fun <T> radioCall(read: () -> T): T? = try {
    read()
} catch (_: SecurityException) {
    null
} catch (_: IllegalStateException) {
    null
} catch (_: UnsupportedOperationException) {
    null
}

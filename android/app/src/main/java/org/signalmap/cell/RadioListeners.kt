package org.signalmap.cell

import android.telephony.CellInfo
import android.telephony.ServiceState
import android.telephony.SignalStrength
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import java.util.concurrent.Executor

internal interface RadioEvents {
    fun onCells(cells: List<CellInfo>)
    fun onSignal(signal: SignalStrength)
    fun onService(state: ServiceState)
    fun onDisplay(networkType: Int, overrideType: Int)
    fun onActiveDataChanged(subId: Int)
}

internal fun registerRadioListener(
    manager: TelephonyManager,
    executor: Executor,
    events: RadioEvents,
): () -> Unit {
    val listener = object : TelephonyCallback(), TelephonyCallback.CellInfoListener,
        TelephonyCallback.SignalStrengthsListener, TelephonyCallback.ServiceStateListener,
        TelephonyCallback.DisplayInfoListener, TelephonyCallback.ActiveDataSubscriptionIdListener {
        override fun onCellInfoChanged(cells: MutableList<CellInfo>) = events.onCells(cells)
        override fun onSignalStrengthsChanged(signal: SignalStrength) = events.onSignal(signal)
        override fun onServiceStateChanged(state: ServiceState) = events.onService(state)
        override fun onDisplayInfoChanged(info: TelephonyDisplayInfo) =
            events.onDisplay(info.networkType, info.overrideNetworkType)
        override fun onActiveDataSubscriptionIdChanged(subId: Int) = events.onActiveDataChanged(subId)
    }
    manager.registerTelephonyCallback(executor, listener)
    return { manager.unregisterTelephonyCallback(listener) }
}

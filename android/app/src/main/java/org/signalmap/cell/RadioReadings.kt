package org.signalmap.cell

import android.telephony.CellIdentityNr
import android.telephony.CellInfo
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.ServiceState
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager

internal const val MAX_RADIO_AGE_MS = 10_000L

internal fun isFreshRadioTime(at: Long, startedAt: Long, now: Long, previous: Long = -1L): Boolean =
    at >= startedAt && at > previous && at <= now && now - at <= MAX_RADIO_AGE_MS

internal fun reportedNr(mode: String?, measuredAt: Long?, now: Long): Boolean =
    (mode == "NR_SA" || mode == "NR_NSA") && measuredAt != null &&
        isFreshRadioTime(measuredAt, 0L, now)

internal data class SignalMetrics(val power: Int?, val quality: Int?, val ratio: Int?) {
    val available: Boolean get() = power != null || quality != null || ratio != null
}

internal data class RadioReading(
    val rat: String,
    val registered: Boolean,
    val plmn: String?,
    val pci: Int?,
    val arfcn: Int?,
    val reportedBands: List<Int> = emptyList(),
    val lte: SignalMetrics? = null,
    val nr: SignalMetrics? = null,
    val secondary: Boolean = false,
) {
    val key: CellKey get() = CellKey(rat, plmn, pci, arfcn)
}

internal data class CellKey(val rat: String, val plmn: String?, val pci: Int?, val arfcn: Int?)

internal fun radioValue(value: Int): Int? = value.takeUnless { it == CellInfo.UNAVAILABLE }

internal fun radioChannel(value: Int): Int? = radioValue(value)?.takeIf { it >= 0 }

internal fun networkCode(mcc: String?, mnc: String?): String? {
    if (mcc == null || mnc == null || mcc.length != 3 || mnc.length !in 2..3) return null
    return (mcc + mnc).takeIf { code -> code.all { it in '0'..'9' } }
}

internal fun lteMetrics(value: CellSignalStrengthLte) = SignalMetrics(
    radioValue(value.rsrp), radioValue(value.rsrq), radioValue(value.rssnr),
)

internal fun nrMetrics(value: CellSignalStrengthNr) = SignalMetrics(
    radioValue(value.ssRsrp), radioValue(value.ssRsrq), radioValue(value.ssSinr),
)

internal fun cellReading(cell: CellInfo): RadioReading? = when (cell) {
    is CellInfoLte -> cell.cellIdentity.let { id ->
        RadioReading(
            "LTE", cell.isRegistered, networkCode(id.mccString, id.mncString),
            radioChannel(id.pci), radioChannel(id.earfcn), id.bands.toList(),
            lte = lteMetrics(cell.cellSignalStrength),
        )
    }
    is CellInfoNr -> (cell.cellIdentity as CellIdentityNr).let { id ->
        val secondary = cell.cellConnectionStatus == CellInfo.CONNECTION_SECONDARY_SERVING
        RadioReading(
            "NR", cell.isRegistered || secondary, networkCode(id.mccString, id.mncString),
            radioChannel(id.pci), radioChannel(id.nrarfcn), id.bands.toList(),
            nr = nrMetrics(cell.cellSignalStrength as CellSignalStrengthNr),
            secondary = secondary,
        )
    }
    is CellInfoGsm -> cell.cellIdentity.let { id ->
        RadioReading("GSM", cell.isRegistered, networkCode(id.mccString, id.mncString), null, radioChannel(id.arfcn))
    }
    is CellInfoWcdma -> cell.cellIdentity.let { id ->
        RadioReading("WCDMA", cell.isRegistered, networkCode(id.mccString, id.mncString), null, radioChannel(id.uarfcn))
    }
    else -> null
}

internal fun modemTimestamp(cell: CellInfo): Long = cell.timestampMillis

internal fun serviceLabel(state: Int): String? = when (state) {
    ServiceState.STATE_IN_SERVICE -> "IN_SERVICE"
    ServiceState.STATE_OUT_OF_SERVICE -> "OUT_OF_SERVICE"
    ServiceState.STATE_EMERGENCY_ONLY -> "EMERGENCY_ONLY"
    ServiceState.STATE_POWER_OFF -> "POWER_OFF"
    else -> null
}

internal fun radioRat(networkType: Int): String? = when (networkType) {
    TelephonyManager.NETWORK_TYPE_NR -> "NR"
    TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
    TelephonyManager.NETWORK_TYPE_GPRS, TelephonyManager.NETWORK_TYPE_EDGE,
    TelephonyManager.NETWORK_TYPE_GSM -> "GSM"
    TelephonyManager.NETWORK_TYPE_UMTS, TelephonyManager.NETWORK_TYPE_HSDPA,
    TelephonyManager.NETWORK_TYPE_HSUPA, TelephonyManager.NETWORK_TYPE_HSPA,
    TelephonyManager.NETWORK_TYPE_HSPAP -> "WCDMA"
    else -> null
}

@Suppress("DEPRECATION")
internal fun radioMode(
    networkType: Int,
    overrideType: Int,
    registeredRat: String?,
    hasSecondaryNr: Boolean = false,
): String? =
    when (radioRat(networkType) ?: registeredRat) {
        "NR" -> "NR_SA"
        "LTE" -> when (overrideType) {
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA_MMWAVE,
            TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED -> "NR_NSA"
            else -> if (hasSecondaryNr) "NR_NSA" else "LTE"
        }
        "GSM" -> "2G"
        else -> null
    }

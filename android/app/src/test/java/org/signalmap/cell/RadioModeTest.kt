package org.signalmap.cell

import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import org.junit.Assert.assertEquals
import org.junit.Test

class RadioModeTest {
    @Test fun nrNetworkIsStandalone() =
        assertEquals("NR_SA", radioMode(TelephonyManager.NETWORK_TYPE_NR, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE, "NR"))

    @Test fun lteWithNsaOverrideIsNsa() =
        assertEquals("NR_NSA", radioMode(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA, "LTE"))

    @Test fun lteWithNrInUseIsNsaEvenWithoutOverride() =
        assertEquals("NR_NSA", radioMode(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE, "LTE", hasSecondaryNr = true))

    @Test fun plainLteStaysLte() =
        assertEquals("LTE", radioMode(TelephonyManager.NETWORK_TYPE_LTE, TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NONE, "LTE"))
}

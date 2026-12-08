package org.signalmap.ui

import android.content.Context
import androidx.compose.ui.graphics.Color
import org.json.JSONObject

/** Thresholds for one metric from contracts/profiles_v1.json. [unusable] exists only for Wi-Fi. */
data class Bands(val excellent: Int, val good: Int, val fair: Int, val unusable: Int?)

/** Same colour-blind-safe scale as the web dashboard. */
enum class Level(val label: String, val color: Color) {
    EXCELLENT("Excellent", Color(0xFF2C7BB6)), GOOD("Good", Color(0xFF74ADD1)), FAIR("Fair", Color(0xFFE6C700)),
    POOR("Poor", Color(0xFFF08C3A)), BAD("Unusable", Color(0xFFD7191C)), LIMITED("Limited / No", Color(0xFFD7191C)),
}

fun level(dbm: Int, b: Bands): Level = when {
    dbm >= b.excellent -> Level.EXCELLENT
    dbm >= b.good -> Level.GOOD
    dbm >= b.fair -> Level.FAIR
    b.unusable == null -> Level.LIMITED         // cellular: TRAI "Limited / No" below fair
    dbm >= b.unusable -> Level.POOR
    else -> Level.BAD
}

class Profile(val wifi: Bands, val lte: Bands, val nr: Bands) {
    companion object {
        fun parse(json: String): Profile {
            val o = JSONObject(json)
            fun b(k: String) = o.getJSONObject(k).let {
                Bands(it.getInt("excellent"), it.getInt("good"), it.getInt("fair"), if (it.has("unusable")) it.getInt("unusable") else null)
            }
            return Profile(b("wifi_rssi"), b("lte_rsrp"), b("nr_ss_rsrp"))
        }
        @Volatile private var cached: Profile? = null
        fun get(ctx: Context): Profile = cached ?: parse(ctx.assets.open("profiles_v1.json").bufferedReader().readText()).also { cached = it }
    }
}

fun modeLabel(mode: String) = when (mode) { "NR_SA" -> "5G SA"; "NR_NSA" -> "5G NSA"; "LTE" -> "4G"; else -> mode }

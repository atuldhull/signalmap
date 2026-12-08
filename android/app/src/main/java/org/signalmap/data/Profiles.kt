package org.signalmap.data

import android.content.Context
import org.json.JSONObject
import org.signalmap.collect.GateProfile
import org.signalmap.engine.EngineParams

/**
 * Reads contracts/profiles_v1.json, packaged as an app asset (app/build.gradle.kts adds contracts/ to assets).
 * Every threshold on the phone comes from here, never from a literal in code.
 */
class Profiles(json: String) {
    private val root = JSONObject(json)
    val version: String = root.getString("version")

    private fun range(key: String): IntRange {
        val a = root.getJSONObject("ranges").getJSONArray(key)
        return a.getInt(0)..a.getInt(1)
    }

    fun gate(): GateProfile {
        val st = root.getJSONObject("staleness_ms")
        return GateProfile(range("wifi_rssi"), range("rsrp"), range("rsrq"), range("sinr"),
            st.getLong("cell"), st.getLong("scan"))
    }

    /** metric: wifi_rssi | lte_rsrp | nr_ss_rsrp. Indoor grid parameters. */
    fun engine(metric: String): EngineParams {
        val g = root.getJSONObject("grid")
        val ev = root.getJSONObject("evidence")
        val vs = root.getJSONObject("visit_spot")
        return EngineParams(
            weakBelow = root.getJSONObject(metric).getDouble("fair"),   // weak = below "fair"
            cellM = g.getDouble("indoor_m"), p = g.getDouble("idw_p"), k = g.getInt("idw_k"),
            rM = g.getDouble("idw_R_indoor_m"), wallGamma = g.getDouble("wall_gamma"),
            minSpots = ev.getInt("min_spots"), wilsonZ = ev.getDouble("wilson_z"), wilsonLb = ev.getDouble("wilson_lb"),
            spotRadiusM = vs.getDouble("radius_m"), spotWindowMs = (vs.getDouble("window_s") * 1000).toLong(),
        )
    }

    fun positionJoinMs(): Long = root.getJSONObject("staleness_ms").getLong("position_join")

    companion object {
        fun load(ctx: Context): Profiles =
            Profiles(ctx.assets.open("profiles_v1.json").bufferedReader().use { it.readText() })
    }
}

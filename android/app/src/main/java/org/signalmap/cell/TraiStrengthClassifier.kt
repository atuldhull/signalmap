package org.signalmap.cell

import android.content.Context
import org.json.JSONObject
import java.io.InputStream

enum class CellularStrength {
    EXCELLENT, GOOD, FAIR, LIMITED_OR_NO_COVERAGE,
}

class TraiStrengthClassifier private constructor(private val lte: Thresholds, private val nr: Thresholds) {
    fun lteRsrp(dbm: Int?): CellularStrength? = lte.classify(dbm)

    fun nrSsRsrp(dbm: Int?): CellularStrength? = nr.classify(dbm)

    private data class Thresholds(val excellent: Int, val good: Int, val fair: Int) {
        init {
            require(excellent > good && good > fair) { "Cellular strength thresholds must descend" }
        }

        fun classify(dbm: Int?): CellularStrength? = when {
            dbm == null || dbm == Int.MAX_VALUE -> null
            dbm >= excellent -> CellularStrength.EXCELLENT
            dbm >= good -> CellularStrength.GOOD
            dbm >= fair -> CellularStrength.FAIR
            else -> CellularStrength.LIMITED_OR_NO_COVERAGE
        }
    }

    companion object {
        fun load(context: Context): TraiStrengthClassifier = load(context.assets.open("profiles_v1.json"))

        /** Reads the shared contracts/profiles_v1.json packaged by the app. */
        fun load(profile: InputStream): TraiStrengthClassifier {
            val root = JSONObject(profile.bufferedReader(Charsets.UTF_8).use { it.readText() })
            require(root.getString("version") == "v1") { "Expected SignalMap cellular profile v1" }
            return TraiStrengthClassifier(readThresholds(root, "lte_rsrp"), readThresholds(root, "nr_ss_rsrp"))
        }

        private fun readThresholds(root: JSONObject, key: String): Thresholds {
            val values = root.getJSONObject(key)
            return Thresholds(values.getInt("excellent"), values.getInt("good"), values.getInt("fair"))
        }
    }
}

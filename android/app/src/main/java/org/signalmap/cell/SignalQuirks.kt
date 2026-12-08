package org.signalmap.cell

internal class SignalQuirks {
    private var lte = ServingMetrics()
    private var nr = ServingMetrics()

    fun reset() {
        lte = ServingMetrics()
        nr = ServingMetrics()
    }

    fun flags(reading: RadioReading, at: Long, moving: Boolean): List<String> = buildList {
        val lteReading = reading.lte
        val nrReading = reading.nr
        if (lteReading != null && lteReading.outside(-156..-31, -34..20, -23..40) ||
            nrReading != null && nrReading.outside(-156..-31, -43..20, -23..40)) {
            add("OUT_OF_RANGE")
        }
        if (!reading.registered) return@buildList
        val tracker = when (reading.rat) {
            "LTE" -> lte
            "NR" -> nr
            else -> return@buildList
        }
        val metrics = lteReading ?: nrReading ?: return@buildList
        val movingPower = metrics.power?.takeIf { moving }
        val constantRatio = metrics.ratio?.takeIf { it == 30 || moving }
        if (tracker.update(reading.key, at, movingPower, constantRatio)) add("SUSPECT_CONSTANT")
    }

    private class ServingMetrics {
        private var id: CellKey? = null
        private var power = ConstantMetric()
        private var ratio = ConstantMetric()

        fun update(key: CellKey, at: Long, powerValue: Int?, ratioValue: Int?): Boolean {
            if (key != id) {
                id = key
                power = ConstantMetric()
                ratio = ConstantMetric()
            }
            val powerStuck = power.update(powerValue, at)
            val ratioStuck = ratio.update(ratioValue, at)
            return powerStuck || ratioStuck
        }
    }

    private class ConstantMetric {
        private var last: Int? = null
        private var since = 0L
        private var previous = -1L

        fun update(value: Int?, at: Long): Boolean {
            if (at <= previous) return false
            if (value != last || previous < 0L || at - previous > MAX_RADIO_AGE_MS) since = at
            last = value
            previous = at
            return value != null && at - since > 60_000L
        }
    }

    private fun SignalMetrics.outside(powerRange: IntRange, qualityRange: IntRange, ratioRange: IntRange): Boolean =
        (power != null && power !in powerRange) || (quality != null && quality !in qualityRange) ||
            (ratio != null && ratio !in ratioRange)
}

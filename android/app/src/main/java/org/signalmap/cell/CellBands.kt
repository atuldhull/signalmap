package org.signalmap.cell

// Downlink EARFCN, 3GPP TS 36.101 table 5.7.3-1.
private val lteChannels = mapOf(
    1 to 0..599, 3 to 1200..1949, 5 to 2400..2649, 8 to 3450..3799,
    28 to 9210..9659, 40 to 38650..39649, 41 to 39650..41589,
)

// NR channel ranges used in the Indian deployments in the project. Include overlapping
// channels so a modem that omits the band does not get a guessed label.
// 3GPP TS 38.104, table 5.4.2.3-1.
private val nrChannels = mapOf(
    1 to 422000..434000, 3 to 361000..376000, 5 to 173800..178800,
    7 to 524000..538000, 8 to 185000..192000, 26 to 171800..178800,
    28 to 151600..160600, 38 to 514000..524000, 40 to 460000..480000,
    41 to 499200..537999, 65 to 422000..440000, 66 to 422000..440000,
    77 to 620000..680000, 78 to 620000..653333, 79 to 693334..733333,
    90 to 499200..538000, 258 to 2016667..2070832,
)

internal fun bandLabel(reading: RadioReading): String? {
    val (prefix, channels) = when (reading.rat) {
        "LTE" -> "B" to lteChannels
        "NR" -> "n" to nrChannels
        else -> return null
    }
    val reported = reading.reportedBands.filter { it > 0 && it != Int.MAX_VALUE }.distinct()
    val arfcn = reading.arfcn
    val band = reported.singleOrNull() ?: arfcn?.let { channel ->
        if (reported.isEmpty()) channels.keys.singleOrNull { channel in channels.getValue(it) }
        else reported.singleOrNull { channels[it]?.contains(channel) == true }
    }
    return band?.let { "$prefix$it" }
}

package org.signalmap.cell

import java.util.Locale

internal object IndianOperators {
    // India PLMN allocations and predecessor brands. Leading zeroes in an MNC are significant.
    private val codes = mapOf(
        "Jio" to setOf("405840") + (854..874).map { "405$it" },
        "Airtel" to setOf(
            "40402", "40403", "40410", "40416", "40431", "40440", "40445", "40449", "40470",
            "40490", "40492", "40493", "40494", "40495", "40496", "40497", "40498",
            "40551", "40552", "40553", "40554", "40555", "40556",
        ),
        "Vi" to setOf(
            "40401", "40404", "40405", "40407", "40411", "40412", "40413", "40414", "40415",
            "40419", "40420", "40422", "40424", "40427", "40430", "40443", "40444", "40446",
            "40456", "40460", "40484", "40486", "40487", "40488",
            "405750", "405751", "405752", "405753", "405754", "405755", "405756",
        ),
        "BSNL" to setOf(
            "40434", "40438", "40451", "40453", "40454", "40455", "40457", "40458", "40459",
            "40462", "40464", "40466", "40471", "40472", "40473", "40474", "40475", "40476",
            "40477", "40479", "40480", "40481",
        ),
    ).flatMap { (operator, plmns) -> plmns.map { it to operator } }.toMap()

    fun label(plmn: String?, carrierName: String?): String? {
        val name = carrierName?.trim()?.takeIf(String::isNotEmpty)
        val normalized = name?.lowercase(Locale.ROOT).orEmpty()
        val fromName = when {
            "jio" in normalized -> "Jio"
            "airtel" in normalized -> "Airtel"
            "vodafone" in normalized || "idea" in normalized || normalized == "vi" ||
                normalized.startsWith("vi ") -> "Vi"
            "bsnl" in normalized || "cellone" in normalized -> "BSNL"
            else -> null
        }
        return fromName ?: codes[plmn] ?: name
    }
}

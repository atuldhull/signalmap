package org.signalmap.data

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * HMAC-SHA256 of BSSIDs / cell IDs with the per-project key (CLAUDE.md privacy rule). Raw identifiers never reach
 * storage. All phones of one project must use the same key so the same AP hashes the same way.
 * Redacted values ("02:00:00:00:00:00", empty) hash to null.
 */
class Hasher(key: ByteArray) {
    private val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }

    @Synchronized
    fun hash(id: String?): String? {
        val v = id?.trim()?.lowercase()
        if (v.isNullOrEmpty() || v == REDACTED_BSSID) return null
        return mac.doFinal(v.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val REDACTED_BSSID = "02:00:00:00:00:00"
    }
}

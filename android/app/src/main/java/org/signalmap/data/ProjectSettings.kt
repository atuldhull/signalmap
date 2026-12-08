package org.signalmap.data

import android.content.Context
import java.security.SecureRandom
import java.util.UUID

/**
 * Per-install settings B needs: the project HMAC key (shared by all phones of one survey project) and an anonymous
 * device id (a random UUID, never a hardware id). A's settings screen can show / paste the key with get/setKey.
 */
object ProjectSettings {
    private const val PREFS = "signalmap_project"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun keyHex(ctx: Context): String {
        val p = prefs(ctx)
        p.getString("project_key", null)?.let { return it }
        val bytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hex = bytes.joinToString("") { "%02x".format(it) }
        p.edit().putString("project_key", hex).apply()
        return hex
    }

    /** Paste the team's shared key (64 hex chars). Returns false if malformed. */
    fun setKeyHex(ctx: Context, hex: String): Boolean {
        val h = hex.trim().lowercase()
        if (!Regex("^[0-9a-f]{64}$").matches(h)) return false
        prefs(ctx).edit().putString("project_key", h).apply()
        return true
    }

    fun hasher(ctx: Context): Hasher = Hasher(keyHex(ctx).chunked(2).map { it.toInt(16).toByte() }.toByteArray())

    fun anonDeviceId(ctx: Context): String {
        val p = prefs(ctx)
        return p.getString("anon_id", null) ?: UUID.randomUUID().toString().also { p.edit().putString("anon_id", it).apply() }
    }
}

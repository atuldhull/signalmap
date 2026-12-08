package org.signalmap.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local SQLite store, one table per stream (Wi-Fi and cellular never share a table). Raw rows are immutable:
 * the gate's verdict lives in `flags` / `null_reason` next to the value.
 *
 * Plain SQLiteOpenHelper rather than Room: same SQLite underneath, no annotation processor to keep in step with the
 * Kotlin version. Swap for Room later if the team wants DAOs; the schema stays the same.
 */
class SessionDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "signalmap.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE sessions (session_id TEXT PRIMARY KEY, header_json TEXT NOT NULL, ended INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("""CREATE TABLE wifi (session_id TEXT NOT NULL, t_ms INTEGER NOT NULL, src TEXT NOT NULL, bssid_h TEXT,
            ssid TEXT, rssi INTEGER, freq_mhz INTEGER, tx_mbps INTEGER, scan_age_ms INTEGER, null_reason TEXT, flags TEXT)""")
        db.execSQL("""CREATE TABLE cell (session_id TEXT NOT NULL, t_ms INTEGER NOT NULL, modem_ts_ms INTEGER, sub_id INTEGER NOT NULL,
            mcc_mnc TEXT, operator TEXT, rat TEXT NOT NULL, mode TEXT NOT NULL, serving INTEGER NOT NULL,
            rsrp INTEGER, rsrq INTEGER, sinr INTEGER, ss_rsrp INTEGER, ss_rsrq INTEGER, ss_sinr INTEGER,
            pci INTEGER, arfcn INTEGER, band TEXT, nr_reported INTEGER NOT NULL, null_reason TEXT, flags TEXT)""")
        db.execSQL("CREATE TABLE service (session_id TEXT NOT NULL, t_ms INTEGER NOT NULL, sub_id INTEGER NOT NULL, state TEXT NOT NULL)")
        db.execSQL("CREATE TABLE anchors (session_id TEXT NOT NULL, t_ms INTEGER NOT NULL, x_m REAL NOT NULL, y_m REAL NOT NULL, kind TEXT NOT NULL)")
        db.execSQL("""CREATE TABLE positions (session_id TEXT NOT NULL, t_ms INTEGER NOT NULL, src TEXT NOT NULL, x_m REAL, y_m REAL,
            lat REAL, lon REAL, acc_m REAL, unc_m REAL NOT NULL)""")
        db.execSQL("""CREATE TABLE probes (session_id TEXT NOT NULL, t_ms INTEGER NOT NULL, n INTEGER NOT NULL, ok INTEGER NOT NULL,
            rtt_med_ms REAL, jitter_ms REAL)""")
        for (t in listOf("wifi", "cell", "service", "anchors", "positions", "probes")) {
            db.execSQL("CREATE INDEX idx_${t}_session ON $t (session_id, t_ms)")
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    /** One transaction per batch (the writer calls this about once a second). */
    fun insertBatch(rows: List<Pair<String, ContentValues>>) {
        if (rows.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((table, cv) in rows) db.insertOrThrow(table, null, cv)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun putSession(sessionId: String, headerJson: String) {
        val cv = ContentValues().apply { put("session_id", sessionId); put("header_json", headerJson) }
        writableDatabase.insertWithOnConflict("sessions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun markEnded(sessionId: String) {
        writableDatabase.execSQL("UPDATE sessions SET ended = 1 WHERE session_id = ?", arrayOf(sessionId))
    }

    fun header(sessionId: String): String? =
        readableDatabase.rawQuery("SELECT header_json FROM sessions WHERE session_id = ?", arrayOf(sessionId)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    fun sessionIds(): List<String> =
        readableDatabase.rawQuery("SELECT session_id FROM sessions ORDER BY rowid", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }

    fun <T> rows(table: String, sessionId: String, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery("SELECT * FROM $table WHERE session_id = ? ORDER BY t_ms, rowid", arrayOf(sessionId)).use { c ->
            buildList { while (c.moveToNext()) add(map(c)) }
        }
}

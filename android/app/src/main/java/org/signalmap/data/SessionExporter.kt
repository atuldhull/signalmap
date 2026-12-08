package org.signalmap.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import org.json.JSONArray
import org.json.JSONObject
import org.signalmap.collect.QualityGate
import org.signalmap.floorplan.Floor
import java.net.HttpURLConnection
import java.net.URL

/**
 * Builds the session JSON (contracts/session_v1.schema.json) from SQLite, saves it to Downloads/SignalMap (no storage
 * permission needed on API 29+), shares it through the share sheet, or POSTs it to the laptop's /ingest.
 */
class SessionExporter(private val ctx: Context, private val db: SessionDb) {

    /** stripOtherSsids: replace the SSIDs of networks other than the surveyed one with null (DPDP sharing option). */
    fun buildJson(sessionId: String, floor: Floor?, stripOtherSsids: Boolean = false): String {
        val header = JSONObject(db.header(sessionId) ?: error("unknown session $sessionId"))
        val keepSsids = (0 until header.getJSONArray("targets").length())
            .map { header.getJSONArray("targets").getJSONObject(it) }
            .filter { it.getString("kind") == "wifi" }.map { it.getString("ssid") }.toSet()

        val cells = db.rows("cell", sessionId) { it.cellJson() }
        flagStuck(cells, "sinr"); flagStuck(cells, "ss_sinr")

        val root = JSONObject()
        root.put("schema_version", "1.0")
        root.put("session", header)
        root.put("floor", floor?.let { floorJson(it) } ?: JSONObject.NULL)
        root.put("anchors", JSONArray(db.rows("anchors", sessionId) { c ->
            JSONObject().put("t_ms", c.long("t_ms")).put("x_m", c.double("x_m")).put("y_m", c.double("y_m")).put("kind", c.str("kind"))
        }))
        root.put("positions", JSONArray(db.rows("positions", sessionId) { c ->
            JSONObject().put("t_ms", c.long("t_ms")).put("src", c.str("src")).put("x_m", c.nDouble("x_m")).put("y_m", c.nDouble("y_m"))
                .put("lat", c.nDouble("lat")).put("lon", c.nDouble("lon")).put("acc_m", c.nDouble("acc_m")).put("unc_m", c.double("unc_m"))
        }))
        root.put("wifi", JSONArray(db.rows("wifi", sessionId) { c ->
            val ssid = c.nStr("ssid")
            JSONObject().put("t_ms", c.long("t_ms")).put("src", c.str("src")).put("bssid_h", c.nStr("bssid_h") ?: JSONObject.NULL)
                .put("ssid", if (ssid == null || (stripOtherSsids && ssid !in keepSsids)) JSONObject.NULL else ssid)
                .put("rssi", c.nInt("rssi")).put("freq_mhz", c.nInt("freq_mhz")).put("tx_mbps", c.nInt("tx_mbps"))
                .put("scan_age_ms", c.nLong("scan_age_ms")).put("null_reason", c.nStr("null_reason") ?: JSONObject.NULL)
                .put("flags", c.flags())
        }))
        root.put("cell", JSONArray(cells))
        root.put("service", JSONArray(db.rows("service", sessionId) { c ->
            JSONObject().put("t_ms", c.long("t_ms")).put("sub_id", c.int("sub_id")).put("state", c.str("state"))
        }))
        root.put("probes", JSONArray(db.rows("probes", sessionId) { c ->
            JSONObject().put("t_ms", c.long("t_ms")).put("n", c.int("n")).put("ok", c.int("ok"))
                .put("rtt_med_ms", c.nDouble("rtt_med_ms")).put("jitter_ms", c.nDouble("jitter_ms"))
        }))
        return root.toString()
    }

    /** Writes Downloads/SignalMap/<session>.json and returns its content URI (shareable without a FileProvider). */
    fun saveToDownloads(sessionId: String, json: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "signalmap-$sessionId.json")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/SignalMap")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("could not create export file")
        resolver.openOutputStream(uri)!!.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        return uri
    }

    /** Share-sheet intent (fallback when the laptop is unreachable: drag the file onto the dashboard). */
    fun shareIntent(uri: Uri): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("application/json").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Export SignalMap session")

    /**
     * Upload a finished walk to the laptop (web/SERVER_API.md): POST /ingest as multipart form with `session` (the JSON)
     * and `plan` (the plan picture, indoor walks only), then POST /analysis/run {walk_id} so the dashboard finds the
     * results. Blocking: call from a background thread. Returns (ok, message).
     */
    fun upload(baseUrl: String, json: String, floor: Floor?): Pair<Boolean, String> = try {
        val base = baseUrl.trimEnd('/')
        val boundary = "signalmap-" + System.nanoTime()
        val (code, body) = post("$base/ingest", "multipart/form-data; boundary=$boundary") { out ->
            fun part(name: String, file: String, type: String, bytes: ByteArray) {
                out.write(("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"; filename=\"$file\"\r\n" +
                    "Content-Type: $type\r\n\r\n").toByteArray(Charsets.UTF_8))
                out.write(bytes); out.write("\r\n".toByteArray())
            }
            part("session", "session.json", "application/json", json.toByteArray(Charsets.UTF_8))
            if (floor != null) {
                val bytes = ctx.contentResolver.openInputStream(floor.imageUri)?.use { it.readBytes() }
                    ?: error("cannot read the plan image")
                part("plan", imageName(floor), ctx.contentResolver.getType(floor.imageUri) ?: "image/png", bytes)
            }
            out.write("--$boundary--\r\n".toByteArray())
        }
        if (code !in 200..299) false to "HTTP $code $body"
        else {
            val walkId = JSONObject(body).getString("id")
            val (c2, b2) = post("$base/analysis/run", "application/json") {
                it.write(JSONObject().put("walk_id", walkId).toString().toByteArray(Charsets.UTF_8))
            }
            (c2 in 200..299) to (if (c2 in 200..299) "walk $walkId analysed" else "walk $walkId stored; analysis: HTTP $c2 $b2")
        }
    } catch (e: Exception) {
        false to (e.message ?: e.toString())
    }

    private fun post(url: String, contentType: String, write: (java.io.OutputStream) -> Unit): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 5_000
            conn.readTimeout = 60_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", contentType)
            conn.outputStream.use(write)
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            return code to body
        } finally {
            conn.disconnect()
        }
    }

    /** Picker URIs carry no usable file name: the plan is named <floor_id>.<ext> in floor.image and in the upload. */
    private fun imageName(f: Floor): String {
        val ext = runCatching { MimeTypeMap.getSingleton().getExtensionFromMimeType(ctx.contentResolver.getType(f.imageUri)) }
            .getOrNull() ?: "png"
        return f.floorId.replace(Regex("[^A-Za-z0-9._-]"), "_") + "." + ext
    }

    /** A's floorplan.Floor -> schema "floor" object. Coordinates are already floor metres (y down, origin top-left). */
    private fun floorJson(f: Floor): JSONObject {
        fun pts(p: List<List<Double>>) = JSONArray(p.map { JSONArray(listOf(it[0], it[1])) })
        val area = f.accessibleArea.takeIf { it.size >= 3 } ?: imageRect(f)
        return JSONObject().put("floor_id", f.floorId).put("image", imageName(f)).put("w_px", f.wPx).put("h_px", f.hPx)
            .put("calibration", JSONObject()
                .put("points", JSONArray(f.calibPoints.map {
                    JSONObject().put("px", it.px).put("py", it.py).put("x_m", it.xM).put("y_m", it.yM)
                }))
                .put("affine", JSONArray(f.affine)).put("rmse_m", f.rmseM ?: JSONObject.NULL))
            .put("accessible_area", pts(area))
            .put("walls", JSONArray(f.walls.filter { it.size >= 2 }.map { pts(it) }))
            .put("rooms", JSONArray(f.rooms.filter { it.poly.size >= 3 }.map { JSONObject().put("id", it.id).put("poly", pts(it.poly)) }))
    }

    /** No walkable polygon drawn yet: the whole plan image through the affine (x = a·px + b·py + c, y = d·px + e·py + f). */
    private fun imageRect(f: Floor): List<List<Double>> {
        val (a, b, c, d, e) = f.affine
        val ff = f.affine[5]
        return listOf(0.0 to 0.0, f.wPx.toDouble() to 0.0, f.wPx.toDouble() to f.hPx.toDouble(), 0.0 to f.hPx.toDouble())
            .map { (px, py) -> listOf(a * px + b * py + c, d * px + e * py + ff) }
    }

    /** SINR identical on every serving row of a SIM (>= 10 rows) is a known modem quirk: flag, keep the value. */
    private fun flagStuck(cells: List<JSONObject>, field: String) {
        cells.filter { it.optBoolean("serving") && !it.isNull(field) }.groupBy { it.getInt("sub_id") }.values.forEach { rows ->
            if (rows.size >= 10 && rows.map { it.getInt(field) }.toSet().size == 1) {
                rows.forEach { r ->
                    val flags = r.getJSONArray("flags")
                    if ((0 until flags.length()).none { flags.getString(it) == QualityGate.SUSPECT_CONSTANT }) flags.put(QualityGate.SUSPECT_CONSTANT)
                }
            }
        }
    }

    private fun Cursor.cellJson(): JSONObject = JSONObject()
        .put("t_ms", long("t_ms")).put("modem_ts_ms", nLong("modem_ts_ms")).put("sub_id", int("sub_id"))
        .put("mcc_mnc", nStr("mcc_mnc") ?: JSONObject.NULL).put("operator", nStr("operator") ?: JSONObject.NULL)
        .put("rat", str("rat")).put("mode", str("mode")).put("serving", int("serving") == 1)
        .put("rsrp", nInt("rsrp")).put("rsrq", nInt("rsrq")).put("sinr", nInt("sinr"))
        .put("ss_rsrp", nInt("ss_rsrp")).put("ss_rsrq", nInt("ss_rsrq")).put("ss_sinr", nInt("ss_sinr"))
        .put("pci", nInt("pci")).put("arfcn", nInt("arfcn")).put("band", nStr("band") ?: JSONObject.NULL)
        .put("nr_reported", int("nr_reported") == 1).put("null_reason", nStr("null_reason") ?: JSONObject.NULL)
        .put("flags", flags())

    private fun Cursor.idx(c: String) = getColumnIndexOrThrow(c)
    private fun Cursor.str(c: String): String = getString(idx(c))
    private fun Cursor.nStr(c: String): String? = if (isNull(idx(c))) null else getString(idx(c))
    private fun Cursor.int(c: String): Int = getInt(idx(c))
    private fun Cursor.long(c: String): Long = getLong(idx(c))
    private fun Cursor.double(c: String): Double = getDouble(idx(c))
    private fun Cursor.nInt(c: String): Any = if (isNull(idx(c))) JSONObject.NULL else getInt(idx(c))
    private fun Cursor.nLong(c: String): Any = if (isNull(idx(c))) JSONObject.NULL else getLong(idx(c))
    private fun Cursor.nDouble(c: String): Any = if (isNull(idx(c))) JSONObject.NULL else getDouble(idx(c))
    private fun Cursor.flags(): JSONArray = JSONArray(nStr("flags")?.split(",")?.filter { it.isNotBlank() } ?: emptyList<String>())
}

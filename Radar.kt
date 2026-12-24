package com.forthing.dashcam

import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.math.abs

data class Hazard(
    val id: String,
    val lat: Double,
    val lon: Double,
    val type: String,
    val limit: Int?,
    val source: String,
    val direction: Float? = null,
    val time: Long = 0L
)

data class RadarAlert(val hazard: Hazard, val distance: Float, val over: Boolean)

object HazardType {
    const val CAMERA = "camera"
    const val MOBILE = "mobile"
    const val BUMP = "bump"
}

object RadarPrefs {
    private fun sp(c: Context) = c.getSharedPreferences("forthing_radar", Context.MODE_PRIVATE)

    fun distance(c: Context): Int = sp(c).getInt("distance", 700)
    fun setDistance(c: Context, v: Int) { sp(c).edit().putInt("distance", v).apply() }
    fun alerts(c: Context): Boolean = sp(c).getBoolean("alerts", true)
    fun setAlerts(c: Context, v: Boolean) { sp(c).edit().putBoolean("alerts", v).apply() }
    fun arabic(c: Context): Boolean = sp(c).getBoolean("arabic", false)
    fun setArabic(c: Context, v: Boolean) { sp(c).edit().putBoolean("arabic", v).apply() }
    fun bumps(c: Context): Boolean = sp(c).getBoolean("bumps", true)
    fun setBumps(c: Context, v: Boolean) { sp(c).edit().putBoolean("bumps", v).apply() }

    fun serverUrl(c: Context): String {
        val own = sp(c).getString("server_url", "") ?: ""
        return if (own.isNotBlank()) own else BuildConfig.SUPABASE_URL
    }
    fun serverKey(c: Context): String {
        val own = sp(c).getString("server_key", "") ?: ""
        return if (own.isNotBlank()) own else BuildConfig.SUPABASE_ANON_KEY
    }
    fun setServer(c: Context, url: String, key: String) {
        sp(c).edit().putString("server_url", url.trim()).putString("server_key", key.trim()).apply()
    }

    fun local(c: Context): JSONArray = try {
        JSONArray(sp(c).getString("local", "[]"))
    } catch (e: Exception) {
        JSONArray()
    }
    fun saveLocal(c: Context, arr: JSONArray) { sp(c).edit().putString("local", arr.toString()).apply() }
    fun clearLocal(c: Context) { sp(c).edit().remove("local").apply() }

    fun customUrl(c: Context): String = sp(c).getString("server_url", "") ?: ""
    fun customKey(c: Context): String = sp(c).getString("server_key", "") ?: ""
    fun clearCustomServer(c: Context) { sp(c).edit().remove("server_url").remove("server_key").apply() }
    fun pendingDeletes(c: Context): JSONArray = try {
        JSONArray(sp(c).getString("pending_deletes", "[]"))
    } catch (e: Exception) {
        JSONArray()
    }
    fun savePendingDeletes(c: Context, a: JSONArray) { sp(c).edit().putString("pending_deletes", a.toString()).apply() }
    /** Moves the saved car pin without changing the parking time. */
    fun movePark(c: Context, lat: Double, lon: Double) {
        sp(c).edit().putString("park_lat", lat.toString()).putString("park_lon", lon.toString()).apply()
    }

    fun parkLat(c: Context): Double? = sp(c).getString("park_lat", null)?.toDoubleOrNull()
    fun parkLon(c: Context): Double? = sp(c).getString("park_lon", null)?.toDoubleOrNull()
    fun parkTime(c: Context): Long = sp(c).getLong("park_time", 0L)
    fun setPark(c: Context, lat: Double, lon: Double) {
        sp(c).edit().putString("park_lat", lat.toString()).putString("park_lon", lon.toString())
            .putLong("park_time", System.currentTimeMillis()).apply()
    }
    fun clearPark(c: Context) { sp(c).edit().remove("park_lat").remove("park_lon").remove("park_time").apply() }
}

/**
 * Radar brain:
 *  - offline Egypt speed-camera database (OpenStreetMap / ODbL) bundled in the APK
 *  - live speed bumps & cameras from OpenStreetMap (Overpass) around the car
 *  - live driver reports shared through OpenStreetMap notes (#ForthingDashCam)
 *  - optional community server (Supabase/PostgREST) for live MOBILE radar reports
 */
class RadarEngine(
    private val ctx: Context,
    private val onAlert: (RadarAlert?) -> Unit,
    private val onStatus: (String) -> Unit
) : TextToSpeech.OnInitListener {

    companion object {
        const val TAG = "#ForthingDashCam"
        /** Hazards closer than this are already being passed – never announce "0 m". */
        const val MIN_ALERT_M = 15f
        /** Your own fresh report is not announced back to you for 10 minutes. */
        const val OWN_QUIET_MS = 10L * 60_000L

        fun validCoord(lat: Double, lon: Double): Boolean =
            !lat.isNaN() && !lon.isNaN() && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0 &&
                !(abs(lat) < 0.001 && abs(lon) < 0.001)
    }

    private val store = Any()
    @Volatile
    private var flushing = false

    private val main = Handler(Looper.getMainLooper())
    val offline = mutableListOf<Hazard>()
    private val live = mutableListOf<Hazard>()
    private var tts: TextToSpeech? = TextToSpeech(ctx.applicationContext, this)
    private var ttsReady = false
    private val spoken = mutableMapOf<String, Long>()
    private val spokenClose = mutableSetOf<String>()
    private var lastFetchAt = 0L
    private var lastFetchLoc: Location? = null
    private var fetching = false
    var liveCount = 0
        private set
    var status = "Loading radar database…"
        private set

    init {
        loadOffline()
        loadLocal()
        status = "${offline.size} mapped cameras (OpenStreetMap) · waiting for GPS"
    }

    override fun onInit(st: Int) {
        ttsReady = st == TextToSpeech.SUCCESS
    }

    private fun parseCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val b = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') {
                if (quoted && i + 1 < line.length && line[i + 1] == '"') {
                    b.append('"')
                    i++
                } else {
                    quoted = !quoted
                }
            } else if (ch == ',' && !quoted) {
                out.add(b.toString())
                b.setLength(0)
            } else {
                b.append(ch)
            }
            i++
        }
        out.add(b.toString())
        return out
    }

    private fun loadOffline() {
        try {
            val lines = ctx.assets.open("egypt_speed_cameras.csv").bufferedReader().use { it.readLines() }
            if (lines.isEmpty()) return
            val cols = parseCsv(lines[0].removePrefix("\uFEFF")).map { it.trim().lowercase(Locale.US) }
            fun idx(vararg names: String): Int {
                for (n in names) {
                    val i = cols.indexOf(n)
                    if (i >= 0) return i
                }
                return -1
            }
            val iLat = idx("latitude", "lat")
            val iLon = idx("longitude", "lon", "lng")
            val iId = idx("id", "osm_id")
            val iMax = idx("maxspeed", "speed_limit", "speed")
            val iDir = idx("direction", "heading", "bearing")
            if (iLat < 0 || iLon < 0) return
            for (n in 1 until lines.size) {
                val v = parseCsv(lines[n])
                val lat = v.getOrNull(iLat)?.trim()?.toDoubleOrNull() ?: continue
                val lon = v.getOrNull(iLon)?.trim()?.toDoubleOrNull() ?: continue
                if (!validCoord(lat, lon)) continue
                val limit = v.getOrNull(iMax)?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
                val dir = v.getOrNull(iDir)?.let { Regex("\\d+(\\.\\d+)?").find(it)?.value?.toFloatOrNull() }
                val rawId = v.getOrNull(iId)?.trim() ?: ""
                val id = "osm_" + (if (rawId.isEmpty()) n.toString() else rawId)
                offline.add(Hazard(id, lat, lon, HazardType.CAMERA, limit, "OSM", dir))
            }
        } catch (e: Exception) {
        }
    }

    private fun toHazard(o: JSONObject): Hazard = Hazard(
        o.optString("id"), o.optDouble("lat"), o.optDouble("lon"), o.optString("type", HazardType.CAMERA), null, "Me",
        if (o.has("heading") && !o.isNull("heading")) o.optDouble("heading").toFloat() else null, o.optLong("time", 0L)
    )

    private fun loadLocal() {
        val now = System.currentTimeMillis()
        synchronized(store) {
            val arr = RadarPrefs.local(ctx)
            val keep = JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = o.optString("type", HazardType.CAMERA)
                val t = o.optLong("time", 0L)
                val maxAge = if (type == HazardType.MOBILE) 3 * 3600_000L else 30L * 24 * 3600_000L
                if (now - t > maxAge) continue
                if (!validCoord(o.optDouble("lat"), o.optDouble("lon"))) continue
                if (!o.has("status")) {
                    // Reports from V8 never reached the server (HTTP 404) – queue them for upload.
                    o.put("status", "pending").put("attempts", 0).put("next_try", 0L)
                }
                keep.put(o)
                live.add(toHazard(o))
            }
            RadarPrefs.saveLocal(ctx, keep)
        }
    }

    private fun saveLocal(o: JSONObject) {
        synchronized(store) {
            val arr = RadarPrefs.local(ctx)
            arr.put(o)
            val trimmed = JSONArray()
            val start = if (arr.length() > 200) arr.length() - 200 else 0
            for (i in start until arr.length()) trimmed.put(arr.get(i))
            RadarPrefs.saveLocal(ctx, trimmed)
        }
    }

    private fun setFields(id: String, block: (JSONObject) -> Unit) {
        synchronized(store) {
            val arr = RadarPrefs.local(ctx)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == id) {
                    block(o)
                    break
                }
            }
            RadarPrefs.saveLocal(ctx, arr)
        }
    }

    /** Newest first. */
    fun myReports(): List<JSONObject> {
        val arr = synchronized(store) { RadarPrefs.local(ctx) }
        val out = mutableListOf<JSONObject>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(o)
        }
        return out
    }

    fun pendingCount(): Int = myReports().count { it.optString("status") == "pending" }

    fun statusLabel(o: JSONObject): String = when (o.optString("status")) {
        "sent" -> "shared ✓"
        "pending" -> if (o.optInt("attempts", 0) > 0) "pending upload · retry ${o.optInt("attempts", 0)}" else "pending upload"
        "local" -> "this phone only"
        "rejected" -> "rejected: " + o.optString("error", "").take(60)
        else -> o.optString("status", "")
    }

    fun statusLine(): String {
        val p = pendingCount()
        return if (p > 0) "$status · $p pending upload" else status
    }

    private fun isPermanent(e: Exception): Boolean {
        val m = e.message ?: return false
        return m.startsWith("HTTP 400") && !m.contains("too many", true)
    }

    private fun deleteRemote(url: String, key: String, clientId: String, device: String) {
        val body = JSONObject().put("p_client_id", clientId).put("p_device", device).toString()
        http("POST", url.trimEnd('/') + "/rest/v1/rpc/delete_my_report", body, auth(key))
    }

    /**
     * Uploads queued reports and deletions. Failed uploads stay "pending" and are retried with
     * back-off (30 s … 30 min) every minute while the app is open.
     */
    fun flushPending(force: Boolean, done: ((Map<String, String>) -> Unit)? = null) {
        if (flushing) {
            done?.invoke(emptyMap())
            return
        }
        flushing = true
        val url = RadarPrefs.serverUrl(ctx)
        val key = RadarPrefs.serverKey(ctx)
        thread {
            val results = mutableMapOf<String, String>()
            val device = Remote.deviceId()
            if (url.isNotBlank()) {
                val dels = synchronized(store) { RadarPrefs.pendingDeletes(ctx) }
                if (dels.length() > 0) {
                    val left = JSONArray()
                    for (i in 0 until dels.length()) {
                        val cid = dels.optString(i)
                        if (cid.isBlank()) continue
                        try {
                            deleteRemote(url, key, cid, device)
                        } catch (e: Exception) {
                            if (!isPermanent(e)) left.put(cid)
                        }
                    }
                    synchronized(store) { RadarPrefs.savePendingDeletes(ctx, left) }
                }
            }
            val now = System.currentTimeMillis()
            val todo = myReports().filter { it.optString("status") == "pending" && (force || it.optLong("next_try", 0L) <= now) }
            for (o in todo) {
                val id = o.optString("id")
                if (url.isBlank()) {
                    setFields(id) { it.put("status", "local") }
                    results[id] = "Saved on this phone (no cloud server in this build)"
                    continue
                }
                try {
                    val body = JSONObject()
                        .put("p_client_id", id)
                        .put("p_device", device)
                        .put("p_lat", o.optDouble("lat"))
                        .put("p_lon", o.optDouble("lon"))
                        .put("p_type", o.optString("type", HazardType.CAMERA))
                        .put("p_heading", if (o.has("heading") && !o.isNull("heading")) o.optDouble("heading") else JSONObject.NULL)
                        .toString()
                    val txt = http("POST", url.trimEnd('/') + "/rest/v1/rpc/submit_report", body, auth(key))
                    val sid = txt.trim().trim('"').toLongOrNull() ?: 0L
                    setFields(id) {
                        it.put("status", "sent")
                        it.put("server_id", sid)
                        it.remove("error")
                    }
                    results[id] = "Shared live with Forthing drivers ✓"
                } catch (e: Exception) {
                    val msg = (e.message ?: "error").take(140)
                    if (isPermanent(e)) {
                        setFields(id) {
                            it.put("status", "rejected")
                            it.put("error", msg)
                        }
                        results[id] = "Report rejected by the server: $msg"
                    } else {
                        val att = o.optInt("attempts", 0) + 1
                        val wait = minOf(30L * 60_000L, 30_000L * (1L shl minOf(att, 6)))
                        setFields(id) {
                            it.put("status", "pending")
                            it.put("attempts", att)
                            it.put("next_try", System.currentTimeMillis() + wait)
                            it.put("error", msg)
                        }
                        results[id] = "Saved – pending upload, will retry automatically ($msg)"
                    }
                }
            }
            main.post {
                flushing = false
                done?.invoke(results)
                onStatus(statusLine())
            }
        }
    }

    /** Deletes one of MY reports on this phone and (when it was uploaded) for all drivers. */
    fun deleteMyReport(id: String, done: (String) -> Unit) {
        var remote = false
        synchronized(store) {
            val arr = RadarPrefs.local(ctx)
            val out = JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == id) {
                    remote = o.optString("status") != "local"
                    continue
                }
                out.put(o)
            }
            RadarPrefs.saveLocal(ctx, out)
        }
        live.removeAll { it.id == id }
        val url = RadarPrefs.serverUrl(ctx)
        val key = RadarPrefs.serverKey(ctx)
        if (!remote || url.isBlank()) {
            done("Report deleted from this phone")
            return
        }
        thread {
            val msg = try {
                deleteRemote(url, key, id, Remote.deviceId())
                "Report deleted for all drivers ✓"
            } catch (e: Exception) {
                synchronized(store) {
                    val d = RadarPrefs.pendingDeletes(ctx)
                    d.put(id)
                    RadarPrefs.savePendingDeletes(ctx, d)
                }
                "Deleted on this phone – cloud deletion will retry automatically"
            }
            main.post {
                done(msg)
                onStatus(statusLine())
            }
        }
    }

    fun clearMyReports(done: (String) -> Unit) {
        val ids = myReports().filter { it.optString("status") != "local" }.map { it.optString("id") }
        live.removeAll { it.source == "Me" }
        synchronized(store) {
            RadarPrefs.clearLocal(ctx)
            if (ids.isNotEmpty()) {
                val d = RadarPrefs.pendingDeletes(ctx)
                for (x in ids) d.put(x)
                RadarPrefs.savePendingDeletes(ctx, d)
            }
        }
        if (ids.isEmpty() || RadarPrefs.serverUrl(ctx).isBlank()) {
            done("Your reports were cleared")
            return
        }
        flushPending(true) { done("Your reports were cleared and are being removed from the cloud") }
    }

    /** Called for every GPS fix. */
    fun check(loc: Location) {
        maybeFetch(loc)
        val range = RadarPrefs.distance(ctx).toFloat()
        val speed = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        val withBumps = RadarPrefs.bumps(ctx)
        var best: RadarAlert? = null
        val res = FloatArray(2)
        val nowMs = System.currentTimeMillis()
        for (h in offline.asSequence() + live.asSequence()) {
            if (!withBumps && h.type == HazardType.BUMP) continue
            if (!validCoord(h.lat, h.lon)) continue
            if (h.source == "Me" && nowMs - h.time < OWN_QUIET_MS) continue
            Location.distanceBetween(loc.latitude, loc.longitude, h.lat, h.lon, res)
            val d = res[0]
            if (d.isNaN() || d < MIN_ALERT_M || d > range) continue
            if (!ahead(loc, res[1], h)) continue
            val lim = h.limit
            val over = lim != null && speed > lim + 3
            val cur = best
            if (cur == null || d < cur.distance) best = RadarAlert(h, d, over)
        }
        val found = best
        if (!RadarPrefs.alerts(ctx)) {
            onAlert(found)
            return
        }
        onAlert(found)
        if (found != null) speakIfNeeded(found)
    }

    private fun angle(a: Float, b: Float): Float = abs(((a - b) % 360f + 540f) % 360f - 180f)

    private fun ahead(loc: Location, bearingTo: Float, h: Hazard): Boolean {
        if (!loc.hasBearing() || !loc.hasSpeed() || loc.speed < 3f) return true
        if (angle(bearingTo, loc.bearing) > 70f) return false
        val dir = h.direction
        if (dir != null && angle(dir, loc.bearing) > 75f) return false
        return true
    }

    private fun speakIfNeeded(a: RadarAlert) {
        val now = System.currentTimeMillis()
        val id = a.hazard.id
        val first = now - (spoken[id] ?: 0L) > 180_000L
        if (first) {
            spoken[id] = now
            spokenClose.remove(id)
            say(phrase(a, false))
            return
        }
        if (a.distance < 220f && !spokenClose.contains(id)) {
            spokenClose.add(id)
            say(phrase(a, true))
            return
        }
        val overKey = "over_$id"
        if (a.over && now - (spoken[overKey] ?: 0L) > 10_000L) {
            spoken[overKey] = now
            say(if (RadarPrefs.arabic(ctx)) "من فضلك هدّئ السرعة" else "Slow down")
        }
    }

    private fun phrase(a: RadarAlert, close: Boolean): String {
        val m = ((a.distance / 10f).toInt()) * 10
        val lim = a.hazard.limit
        return if (RadarPrefs.arabic(ctx)) {
            val what = when (a.hazard.type) {
                HazardType.BUMP -> "مطب"
                HazardType.MOBILE -> "رادار متحرك"
                else -> "رادار"
            }
            val sb = StringBuilder(if (close) "$what الآن." else "انتبه، $what على بعد $m متر.")
            if (lim != null && a.hazard.type != HazardType.BUMP) sb.append(" السرعة المحددة $lim كيلومتر.")
            if (a.over || a.hazard.type == HazardType.BUMP) sb.append(" من فضلك هدّئ السرعة.")
            sb.toString()
        } else {
            val what = when (a.hazard.type) {
                HazardType.BUMP -> "Speed bump"
                HazardType.MOBILE -> "Mobile radar reported"
                else -> "Speed camera"
            }
            val sb = StringBuilder(if (close) "$what now." else "$what ahead in $m metres.")
            if (lim != null && a.hazard.type != HazardType.BUMP) sb.append(" Limit $lim.")
            if (a.over || a.hazard.type == HazardType.BUMP) sb.append(" Please slow down.")
            sb.toString()
        }
    }

    fun say(s: String) {
        val t = tts ?: return
        if (!ttsReady) return
        try {
            t.setLanguage(if (RadarPrefs.arabic(ctx)) Locale("ar", "EG") else Locale.US)
            t.speak(s, TextToSpeech.QUEUE_FLUSH, null, "forthing_radar")
        } catch (e: Exception) {
        }
    }

    // ------------------------------------------------------------------ live data

    private fun http(method: String, url: String, body: String? = null, headers: Map<String, String> = emptyMap()): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 8000
        c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "ForthingDashCam/" + BuildConfig.VERSION_NAME + " (Android)")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        try {
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw RuntimeException("HTTP $code " + text.take(200))
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun auth(key: String): Map<String, String> =
        mapOf("apikey" to key, "Authorization" to "Bearer $key", "Content-Type" to "application/json")

    private fun iso(ms: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(ms))
    }

    fun refreshNow(loc: Location?) {
        lastFetchAt = 0L
        lastFetchLoc = null
        if (loc != null) maybeFetch(loc)
    }

    private fun maybeFetch(loc: Location) {
        val now = System.currentTimeMillis()
        val prev = lastFetchLoc
        val moved = prev == null || prev.distanceTo(loc) > 1500f
        if (fetching) return
        if (lastFetchAt != 0L && now - lastFetchAt < 45_000L) return
        if (!moved && now - lastFetchAt < 180_000L) return
        flushPending(false)
        fetching = true
        lastFetchAt = now
        lastFetchLoc = Location(loc)
        val lat = loc.latitude
        val lon = loc.longitude
        val url = RadarPrefs.serverUrl(ctx)
        val key = RadarPrefs.serverKey(ctx)
        thread {
            val got = mutableListOf<Hazard>()
            val notes = mutableListOf<String>()
            try {
                got.addAll(fetchOverpass(lat, lon))
                notes.add("OSM live ✓")
            } catch (e: Exception) {
                notes.add("offline")
            }
            try {
                got.addAll(fetchNotes(lat, lon))
            } catch (e: Exception) {
            }
            if (url.isNotBlank()) {
                try {
                    got.addAll(fetchServer(url, key, lat, lon))
                    notes.add("community ✓")
                } catch (e: Exception) {
                    val m = e.message ?: ""
                    notes.add(
                        if (m.startsWith("HTTP 404") || m.startsWith("HTTP 42")) "cloud tables missing – run backend/forthing_cloud_v9.sql"
                        else if (m.startsWith("HTTP 401") || m.startsWith("HTTP 403")) "cloud key rejected"
                        else "community server unreachable"
                    )
                }
            }
            val mine = myReports().filter { it.has("server_id") }.map { "srv_" + it.optLong("server_id") }.toSet()
            got.removeAll { it.id in mine || !validCoord(it.lat, it.lon) }
            main.post {
                fetching = false
                val res = FloatArray(1)
                val fresh = got.filter { h ->
                    if (h.type != HazardType.CAMERA) true
                    else offline.none { o ->
                        Location.distanceBetween(h.lat, h.lon, o.lat, o.lon, res)
                        res[0] < 40f
                    }
                }
                live.removeAll { it.source != "Me" }
                live.addAll(fresh)
                liveCount = live.size
                status = "${offline.size} mapped · ${fresh.size} live nearby · " + notes.joinToString(" · ")
                onStatus(statusLine())
            }
        }
    }

    private fun fetchOverpass(lat: Double, lon: Double): List<Hazard> {
        val q = String.format(
            Locale.US,
            "[out:json][timeout:20];(node(around:3000,%.6f,%.6f)[\"traffic_calming\"];node(around:3000,%.6f,%.6f)[\"highway\"=\"speed_camera\"];);out body;",
            lat, lon, lat, lon
        )
        val txt = http(
            "POST", "https://overpass-api.de/api/interpreter",
            "data=" + URLEncoder.encode(q, "UTF-8"),
            mapOf("Content-Type" to "application/x-www-form-urlencoded")
        )
        val arr = JSONObject(txt).optJSONArray("elements") ?: return emptyList()
        val bumps = setOf("bump", "hump", "table", "cushion", "yes", "rumble_strip", "dip", "mini_bumps")
        val out = mutableListOf<Hazard>()
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            val tags = e.optJSONObject("tags") ?: JSONObject()
            val tc = tags.optString("traffic_calming", "")
            val type = if (tc in bumps) HazardType.BUMP
            else if (tags.optString("highway", "") == "speed_camera") HazardType.CAMERA
            else continue
            val limit = Regex("\\d+").find(tags.optString("maxspeed", ""))?.value?.toIntOrNull()
            val dir = Regex("\\d+").find(tags.optString("direction", ""))?.value?.toFloatOrNull()
            out.add(Hazard("ovp_" + e.optLong("id"), e.optDouble("lat"), e.optDouble("lon"), type, limit, "OSM live", dir))
        }
        return out
    }

    private fun fetchNotes(lat: Double, lon: Double): List<Hazard> {
        val d = 0.03
        val url = String.format(
            Locale.US,
            "https://api.openstreetmap.org/api/0.6/notes.json?bbox=%.5f,%.5f,%.5f,%.5f&limit=100&closed=0",
            lon - d, lat - d, lon + d, lat + d
        )
        val feats = JSONObject(http("GET", url)).optJSONArray("features") ?: return emptyList()
        val out = mutableListOf<Hazard>()
        for (i in 0 until feats.length()) {
            val f = feats.optJSONObject(i) ?: continue
            val props = f.optJSONObject("properties") ?: continue
            val comments = props.optJSONArray("comments") ?: continue
            val first = comments.optJSONObject(0) ?: continue
            val text = first.optString("text", "")
            if (!text.contains(TAG)) continue
            val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: continue
            val type = if (text.contains("speed bump", true)) HazardType.BUMP else HazardType.CAMERA
            out.add(Hazard("note_" + props.optLong("id"), coords.optDouble(1), coords.optDouble(0), type, null, "Drivers"))
        }
        return out
    }

    private fun fetchServer(base: String, key: String, lat: Double, lon: Double): List<Hazard> {
        val d = 0.05
        val since = iso(System.currentTimeMillis() - 3 * 3600_000L)
        val url = base.trimEnd('/') + "/rest/v1/road_reports?select=id,lat,lon,type,heading,created_at" +
            String.format(Locale.US, "&lat=gte.%.5f&lat=lte.%.5f&lon=gte.%.5f&lon=lte.%.5f", lat - d, lat + d, lon - d, lon + d) +
            "&created_at=gte.$since"
        val arr = JSONArray(http("GET", url, null, auth(key)))
        val out = mutableListOf<Hazard>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                Hazard(
                    "srv_" + o.optString("id"), o.optDouble("lat"), o.optDouble("lon"),
                    o.optString("type", HazardType.MOBILE), null, "Community",
                    if (o.isNull("heading")) null else o.optDouble("heading").toFloat()
                )
            )
        }
        return out
    }

    /** Live report from the road – stored first, then uploaded (with automatic retries). */
    fun report(type: String, loc: Location, done: (String) -> Unit) {
        val now = System.currentTimeMillis()
        val id = "me_" + now + "_" + UUID.randomUUID().toString().take(8)
        val o = JSONObject()
            .put("id", id)
            .put("lat", loc.latitude)
            .put("lon", loc.longitude)
            .put("type", type)
            .put("time", now)
            .put("heading", if (loc.hasBearing()) loc.bearing.toDouble() else JSONObject.NULL)
            .put("status", "pending")
            .put("attempts", 0)
            .put("next_try", 0L)
        live.add(toHazard(o))
        saveLocal(o)
        flushPending(true) { results ->
            done(results[id] ?: "Saved – pending upload, will retry automatically")
        }
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (e: Exception) {
        }
        tts = null
    }
}

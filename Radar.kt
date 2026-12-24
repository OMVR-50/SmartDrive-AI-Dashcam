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

    fun serverUrl(c: Context): String = sp(c).getString("server_url", "") ?: ""
    fun serverKey(c: Context): String = sp(c).getString("server_key", "") ?: ""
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
    }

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
                val limit = v.getOrNull(iMax)?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }
                val dir = v.getOrNull(iDir)?.let { Regex("\\d+(\\.\\d+)?").find(it)?.value?.toFloatOrNull() }
                val rawId = v.getOrNull(iId)?.trim() ?: ""
                val id = "osm_" + (if (rawId.isEmpty()) n.toString() else rawId)
                offline.add(Hazard(id, lat, lon, HazardType.CAMERA, limit, "OSM", dir))
            }
        } catch (e: Exception) {
        }
    }

    private fun loadLocal() {
        val arr = RadarPrefs.local(ctx)
        val now = System.currentTimeMillis()
        val keep = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val type = o.optString("type", HazardType.CAMERA)
            val t = o.optLong("time", 0L)
            val maxAge = if (type == HazardType.MOBILE) 3 * 3600_000L else 30L * 24 * 3600_000L
            if (now - t > maxAge) continue
            keep.put(o)
            live.add(Hazard(o.optString("id"), o.optDouble("lat"), o.optDouble("lon"), type, null, "Me", null, t))
        }
        RadarPrefs.saveLocal(ctx, keep)
    }

    private fun saveLocal(h: Hazard) {
        val arr = RadarPrefs.local(ctx)
        arr.put(JSONObject().put("id", h.id).put("lat", h.lat).put("lon", h.lon).put("type", h.type).put("time", h.time))
        val trimmed = JSONArray()
        val start = if (arr.length() > 200) arr.length() - 200 else 0
        for (i in start until arr.length()) trimmed.put(arr.get(i))
        RadarPrefs.saveLocal(ctx, trimmed)
    }

    fun clearMyReports() {
        live.removeAll { it.source == "Me" }
        RadarPrefs.clearLocal(ctx)
    }

    /** Called for every GPS fix. */
    fun check(loc: Location) {
        maybeFetch(loc)
        val range = RadarPrefs.distance(ctx).toFloat()
        val speed = if (loc.hasSpeed()) loc.speed * 3.6f else 0f
        val withBumps = RadarPrefs.bumps(ctx)
        var best: RadarAlert? = null
        val res = FloatArray(2)
        for (h in offline.asSequence() + live.asSequence()) {
            if (!withBumps && h.type == HazardType.BUMP) continue
            Location.distanceBetween(loc.latitude, loc.longitude, h.lat, h.lon, res)
            val d = res[0]
            if (!d.isFinite() || d < 5f || d > range) continue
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
        c.setRequestProperty("User-Agent", "ForthingDashCam/7.1 (Android)")
        for ((k, v) in headers) c.setRequestProperty(k, v)
        try {
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw RuntimeException("HTTP $code")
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
                    notes.add("community server error")
                }
            }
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
                onStatus(status)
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
        val url = base.trimEnd('/') + "/rest/v1/road_reports?select=*" +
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

    /** Live report from the road. */
    fun report(type: String, loc: Location, done: (String) -> Unit) {
        val now = System.currentTimeMillis()
        val h = Hazard("me_$now", loc.latitude, loc.longitude, type, null, "Me", if (loc.hasBearing()) loc.bearing else null, now)
        live.add(h)
        saveLocal(h)
        val url = RadarPrefs.serverUrl(ctx)
        val key = RadarPrefs.serverKey(ctx)
        thread {
            val msg = try {
                if (url.isNotBlank()) {
                    val body = JSONObject().put("lat", h.lat).put("lon", h.lon).put("type", type)
                        .put("heading", h.direction ?: JSONObject.NULL).toString()
                    http("POST", url.trimEnd('/') + "/rest/v1/road_reports", body, auth(key) + ("Prefer" to "return=minimal"))
                    "Shared live with Forthing drivers ✓"
                } else if (type != HazardType.MOBILE) {
                    val text = (if (type == HazardType.BUMP) "Speed bump" else "Fixed speed camera") +
                        " at this location (reported from the road). $TAG"
                    val u = String.format(
                        Locale.US, "https://api.openstreetmap.org/api/0.6/notes.json?lat=%.6f&lon=%.6f&text=%s",
                        h.lat, h.lon, URLEncoder.encode(text, "UTF-8")
                    )
                    http("POST", u, "")
                    "Shared live on OpenStreetMap ✓ – other Forthing drivers will see it"
                } else {
                    "Mobile radar saved for 3 hours. Add a community server in Settings to share mobile radars live."
                }
            } catch (e: Exception) {
                "No internet – saved on this phone (${e.message ?: "error"})"
            }
            main.post { done(msg) }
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

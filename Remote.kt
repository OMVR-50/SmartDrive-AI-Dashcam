package com.forthing.dashcam

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

/** Small HTTPS helper for the Forthing cloud (Supabase REST). */
object Net {
    fun call(method: String, url: String, body: String? = null, headers: Map<String, String> = emptyMap()): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "ForthingDashCam/" + BuildConfig.VERSION_NAME)
        for ((k, v) in headers) c.setRequestProperty(k, v)
        try {
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try {
                    val j = JSONObject(text)
                    j.optString("msg", j.optString("message", j.optString("error_description", text)))
                } catch (e: Exception) {
                    text
                }
                val hint = if (code == 404 && (msg.contains("schema cache") || msg.contains("Could not find")))
                    " – Forthing cloud tables are missing: run backend/forthing_cloud_v9.sql in Supabase → SQL Editor" else ""
                throw RuntimeException("HTTP $code ${msg.take(160)}$hint")
            }
            return text
        } finally {
            c.disconnect()
        }
    }
}

/** Every feature the developer can switch between Free / Premium / Off. */
object Features {
    val ALL = listOf(
        "selfie_camera" to "Selfie camera",
        "dual_camera" to "Dual camera recording",
        "dvr_live" to "Factory DVR live view",
        "dvr_sd" to "DVR SD-card browser",
        "radar_alerts" to "Radar & bump alerts",
        "live_reports" to "Live radar / bump reports",
        "mobile_reports" to "Mobile-radar reports",
        "parking" to "Find My Car",
        "voice" to "Voice commands",
        "themes" to "Personal accent colour"
    )

    fun defaultMode(key: String): String = if (key == "themes") Remote.PREMIUM else Remote.FREE

    fun label(key: String): String = ALL.firstOrNull { it.first == key }?.second ?: key
}

/**
 * Live remote control: the latest configuration published from the Developer Center
 * and this phone's licence tier. Synced every minute while the app is open and cached offline.
 */
object Remote {
    const val FREE = "free"
    const val PREMIUM = "premium"
    const val DEV = "developer"
    const val OFF = "off"
    private const val GRACE_MS = 7L * 24 * 3600_000L

    private val main = Handler(Looper.getMainLooper())
    private lateinit var app: Context
    var config: JSONObject = defaultConfig()
        private set
    var configId = 0L
        private set
    @Volatile
    var adminUnlocked = false
    private var syncing = false

    val configured: Boolean
        get() = BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()

    fun defaultConfig(): JSONObject {
        val f = JSONObject()
        for ((k, _) in Features.ALL) f.put(k, Features.defaultMode(k))
        return JSONObject()
            .put("features", f)
            .put("accent", "red")
            .put("announcement", "")
            .put("announcement_level", "info")
            .put("min_version_code", 0)
            .put("update_url", "")
    }

    private fun sp() = app.getSharedPreferences("forthing_remote", Context.MODE_PRIVATE)

    fun init(c: Context) {
        app = c.applicationContext
        val cached = sp().getString("config", null)
        if (cached != null) {
            try {
                config = merge(JSONObject(cached))
                configId = sp().getLong("config_id", 0L)
            } catch (e: Exception) {
            }
        }
    }

    private fun merge(incoming: JSONObject): JSONObject {
        val base = defaultConfig()
        val keys = incoming.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "features") {
                val f = base.getJSONObject("features")
                val inf = incoming.optJSONObject("features") ?: continue
                val fk = inf.keys()
                while (fk.hasNext()) {
                    val n = fk.next()
                    f.put(n, inf.optString(n, Features.defaultMode(n)))
                }
            } else {
                base.put(k, incoming.get(k))
            }
        }
        return base
    }

    fun deviceId(): String {
        var id = sp().getString("device_id", null)
        if (id == null) {
            id = "FDC-" + UUID.randomUUID().toString()
            sp().edit().putString("device_id", id).apply()
        }
        return id
    }

    /** Licence tier with a 7-day offline grace period for paid tiers. */
    fun tier(): String {
        val t = sp().getString("tier", FREE) ?: FREE
        if (t == FREE) return FREE
        val verified = sp().getLong("tier_verified", 0L)
        if (System.currentTimeMillis() - verified > GRACE_MS) return FREE
        val exp = sp().getLong("tier_expires", 0L)
        if (exp > 0L && System.currentTimeMillis() > exp) return FREE
        return t
    }

    fun tierLabel(): String = when (tier()) {
        PREMIUM -> "Premium 👑"
        DEV -> "Developer 🛠"
        else -> "Free"
    }

    fun mode(key: String): String = config.optJSONObject("features")?.optString(key, Features.defaultMode(key)) ?: Features.defaultMode(key)

    fun allowed(key: String): Boolean {
        if (adminUnlocked) return true
        val t = tier()
        if (t == DEV) return true
        return when (mode(key)) {
            FREE -> true
            PREMIUM -> t == PREMIUM
            else -> false
        }
    }

    fun accent(c: Context): String {
        val own = c.getSharedPreferences("forthing_remote", Context.MODE_PRIVATE).getString("my_accent", "") ?: ""
        if (own.isNotEmpty() && allowed("themes")) return own
        return config.optString("accent", "red")
    }

    fun setMyAccent(c: Context, name: String) {
        c.getSharedPreferences("forthing_remote", Context.MODE_PRIVATE).edit().putString("my_accent", name).apply()
    }

    val announcement: String get() = config.optString("announcement", "")
    val announcementWarning: Boolean get() = config.optString("announcement_level", "info") == "warning"
    val minVersionCode: Int get() = config.optInt("min_version_code", 0)
    val updateUrl: String get() = config.optString("update_url", "")

    fun anonHeaders(): Map<String, String> = mapOf(
        "apikey" to BuildConfig.SUPABASE_ANON_KEY,
        "Authorization" to "Bearer " + BuildConfig.SUPABASE_ANON_KEY,
        "Content-Type" to "application/json"
    )

    /** Pulls the latest published configuration and this phone's licence. done(changed) runs on the main thread. */
    fun sync(done: (Boolean) -> Unit) {
        if (!configured || syncing) return
        syncing = true
        val device = deviceId()
        thread {
            var changed = false
            try {
                val body = JSONObject()
                    .put("p_device", device)
                    .put("p_version", BuildConfig.VERSION_NAME)
                    .put("p_model", Build.MANUFACTURER + " " + Build.MODEL)
                    .toString()
                val lic = JSONObject(Net.call("POST", BuildConfig.SUPABASE_URL + "/rest/v1/rpc/ping_device", body, anonHeaders()))
                val newTier = lic.optString("tier", FREE)
                val expires = lic.optString("expires_at", "")
                val expMs = parseIso(expires)
                val oldTier = sp().getString("tier", FREE)
                sp().edit().putString("tier", newTier).putLong("tier_verified", System.currentTimeMillis())
                    .putLong("tier_expires", expMs).apply()
                if (oldTier != newTier) changed = true
            } catch (e: Exception) {
            }
            try {
                val arr = JSONArray(
                    Net.call(
                        "GET", BuildConfig.SUPABASE_URL + "/rest/v1/config_versions?select=id,config&order=id.desc&limit=1",
                        null, anonHeaders()
                    )
                )
                val row = arr.optJSONObject(0)
                if (row != null) {
                    val id = row.optLong("id")
                    val cfg = row.optJSONObject("config")
                    if (cfg != null && id != configId) {
                        val merged = merge(cfg)
                        main.post {
                            config = merged
                            configId = id
                        }
                        sp().edit().putString("config", cfg.toString()).putLong("config_id", id).apply()
                        changed = true
                    }
                }
            } catch (e: Exception) {
            }
            val result = changed
            main.post {
                syncing = false
                done(result)
            }
        }
    }

    /** Checks every cloud endpoint this version needs. Network – call from a background thread. */
    fun selfTest(): String {
        if (!configured) return "✗ This APK has no cloud keys.\nAdd GitHub secrets FORTHING_SUPABASE_URL and FORTHING_SUPABASE_ANON_KEY, then rebuild."
        val base = BuildConfig.SUPABASE_URL
        val sb = StringBuilder()
        fun step(name: String, block: () -> Unit) {
            try {
                block()
                sb.append("✓ ").append(name).append('\n')
            } catch (e: Exception) {
                sb.append("✗ ").append(name).append(": ").append((e.message ?: "error").take(200)).append('\n')
            }
        }
        step("Cloud schema version 9") {
            val v = Net.call("POST", "$base/rest/v1/rpc/forthing_cloud_version", "{}", anonHeaders()).trim()
            if (v != "9") throw RuntimeException("found $v – run backend/forthing_cloud_v9.sql")
        }
        step("Device check-in & licence (ping_device)") {
            val body = JSONObject().put("p_device", deviceId()).put("p_version", BuildConfig.VERSION_NAME)
                .put("p_model", Build.MANUFACTURER + " " + Build.MODEL).toString()
            Net.call("POST", "$base/rest/v1/rpc/ping_device", body, anonHeaders())
        }
        step("Live configuration (config_versions)") {
            Net.call("GET", "$base/rest/v1/config_versions?select=id&order=id.desc&limit=1", null, anonHeaders())
        }
        step("Live radar reports (road_reports)") {
            Net.call("GET", "$base/rest/v1/road_reports?select=id&limit=1", null, anonHeaders())
        }
        sb.append("\nDevice ID: ").append(deviceId()).append("\nPlan: ").append(tierLabel())
        return sb.toString()
    }

    fun parseIso(s: String): Long {
        if (s.isBlank() || s == "null") return 0L
        return try {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
            f.timeZone = java.util.TimeZone.getTimeZone("UTC")
            f.parse(s.take(19))?.time ?: 0L
        } catch (e: Exception) {
            0L
        }
    }
}

/** Administrator session – Supabase account + server-side admin check (Row Level Security). */
object AdminApi {
    var token: String? = null
        private set
    var email = ""
        private set
    @Volatile
    var lastActive = 0L
    private val base get() = BuildConfig.SUPABASE_URL

    fun touch() {
        lastActive = System.currentTimeMillis()
    }

    private fun headers(): Map<String, String> = mapOf(
        "apikey" to BuildConfig.SUPABASE_ANON_KEY,
        "Authorization" to "Bearer " + (token ?: ""),
        "Content-Type" to "application/json"
    )

    /** Returns null on success or an error message. Runs network – call from a background thread. */
    fun login(mail: String, password: String): String? {
        return try {
            val body = JSONObject().put("email", mail.trim()).put("password", password).toString()
            val res = JSONObject(
                Net.call(
                    "POST", "$base/auth/v1/token?grant_type=password", body,
                    mapOf("apikey" to BuildConfig.SUPABASE_ANON_KEY, "Content-Type" to "application/json")
                )
            )
            val t = res.optString("access_token", "")
            if (t.isEmpty()) return "Sign-in failed"
            token = t
            val rows = JSONArray(Net.call("GET", "$base/rest/v1/admins?select=user_id,email", null, headers()))
            if (rows.length() == 0) {
                token = null
                return "This account is not a Forthing administrator"
            }
            email = mail.trim()
            touch()
            log("login", JSONObject().put("device", Remote.deviceId()))
            null
        } catch (e: Exception) {
            token = null
            e.message ?: "Sign-in failed"
        }
    }

    fun logout() {
        token = null
        email = ""
    }

    fun publish(cfg: JSONObject, note: String) {
        val body = JSONObject().put("config", cfg).put("note", note).put("admin_email", email).toString()
        Net.call("POST", "$base/rest/v1/config_versions", body, headers() + ("Prefer" to "return=minimal"))
        log("publish", JSONObject().put("note", note))
    }

    fun history(): JSONArray =
        JSONArray(Net.call("GET", "$base/rest/v1/config_versions?select=id,created_at,note,admin_email,config&order=id.desc&limit=25", null, headers()))

    fun devices(): JSONArray =
        JSONArray(Net.call("GET", "$base/rest/v1/devices?select=*&order=last_seen.desc&limit=200", null, headers()))

    fun licenses(): JSONArray =
        JSONArray(Net.call("GET", "$base/rest/v1/licenses?select=*", null, headers()))

    fun auditLog(): JSONArray =
        JSONArray(Net.call("GET", "$base/rest/v1/admin_log?select=*&order=id.desc&limit=40", null, headers()))

    fun setLicense(device: String, tier: String, days: Int?, note: String) {
        val o = JSONObject().put("device_id", device.trim()).put("tier", tier).put("note", note).put("updated_by", email)
        if (days != null) {
            val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
            f.timeZone = java.util.TimeZone.getTimeZone("UTC")
            o.put("expires_at", f.format(java.util.Date(System.currentTimeMillis() + days * 86_400_000L)))
        } else {
            o.put("expires_at", JSONObject.NULL)
        }
        Net.call(
            "POST", "$base/rest/v1/licenses?on_conflict=device_id", o.toString(),
            headers() + ("Prefer" to "resolution=merge-duplicates,return=minimal")
        )
        log("licence", JSONObject().put("device", device).put("tier", tier).put("days", days ?: JSONObject.NULL))
    }

    private fun log(action: String, detail: JSONObject) {
        try {
            val body = JSONObject().put("admin_email", email).put("action", action).put("detail", detail).toString()
            Net.call("POST", "$base/rest/v1/admin_log", body, headers() + ("Prefer" to "return=minimal"))
        } catch (e: Exception) {
        }
    }
}

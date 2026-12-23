package com.smartdrive.dashcam

import android.content.Context

class AppSettings(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("smartdrive_settings", Context.MODE_PRIVATE)

    var arabic: Boolean
        get() = sp.getBoolean("arabic", false)
        set(v) { sp.edit().putBoolean("arabic", v).apply() }
    var segmentMinutes: Int
        get() = sp.getInt("segment", 3)
        set(v) { sp.edit().putInt("segment", v).apply() }
    var quality: String
        get() = sp.getString("quality", "FHD") ?: "FHD"
        set(v) { sp.edit().putString("quality", v).apply() }
    var audio: Boolean
        get() = sp.getBoolean("audio", false)
        set(v) { sp.edit().putBoolean("audio", v).apply() }
    var storageLimitGb: Int
        get() = sp.getInt("storage_gb", 8)
        set(v) { sp.edit().putInt("storage_gb", v).apply() }
    var impactLevel: Int
        get() = sp.getInt("impact", 1)
        set(v) { sp.edit().putInt("impact", v).apply() }
    var kmh: Boolean
        get() = sp.getBoolean("kmh", true)
        set(v) { sp.edit().putBoolean("kmh", v).apply() }
    var autoStart: Boolean
        get() = sp.getBoolean("auto_start", false)
        set(v) { sp.edit().putBoolean("auto_start", v).apply() }
    var keepScreenOn: Boolean
        get() = sp.getBoolean("screen_on", true)
        set(v) { sp.edit().putBoolean("screen_on", v).apply() }
    var wifiUrl: String
        get() = sp.getString("wifi_url", "") ?: ""
        set(v) { sp.edit().putString("wifi_url", v).apply() }
    var wifiTcp: Boolean
        get() = sp.getBoolean("wifi_tcp", true)
        set(v) { sp.edit().putBoolean("wifi_tcp", v).apply() }

    fun t(en: String, ar: String): String = if (arabic) ar else en
}

package com.forthing.dashcam

import android.content.Context
import android.content.SharedPreferences
import android.os.Environment
import java.io.File

enum class CamMode { REAR, SELFIE, DUAL }

object Prefs {
    private fun sp(c: Context): SharedPreferences = c.getSharedPreferences("forthing", Context.MODE_PRIVATE)

    fun segment(c: Context): Int = sp(c).getInt("segment", 3)
    fun setSegment(c: Context, v: Int) { sp(c).edit().putInt("segment", v).apply() }

    fun limitGb(c: Context): Int = sp(c).getInt("limit", 5)
    fun setLimitGb(c: Context, v: Int) { sp(c).edit().putInt("limit", v).apply() }

    /** 0 = low, 1 = medium, 2 = high */
    fun sensitivity(c: Context): Int = sp(c).getInt("sens", 1)
    fun setSensitivity(c: Context, v: Int) { sp(c).edit().putInt("sens", v).apply() }
    fun impactG(c: Context): Float = when (sensitivity(c)) {
        0 -> 3.5f
        2 -> 1.9f
        else -> 2.6f
    }

    /** 0 = Dark, 1 = Light, 2 = Follow system */
    fun theme(c: Context): Int = sp(c).getInt("theme", 0)
    fun setTheme(c: Context, v: Int) { sp(c).edit().putInt("theme", v).apply() }

    fun audio(c: Context): Boolean = sp(c).getBoolean("audio", true)
    fun setAudio(c: Context, v: Boolean) { sp(c).edit().putBoolean("audio", v).apply() }

    fun mode(c: Context): CamMode {
        val s = sp(c).getString("mode", "REAR") ?: "REAR"
        return try { CamMode.valueOf(s) } catch (e: Exception) { CamMode.REAR }
    }
    fun setMode(c: Context, m: CamMode) { sp(c).edit().putString("mode", m.name).apply() }

    fun livePath(c: Context): String? = sp(c).getString("live_path", null)
    fun liveTcp(c: Context): Boolean = sp(c).getBoolean("live_tcp", false)
    fun saveLive(c: Context, path: String, tcp: Boolean) {
        sp(c).edit().putString("live_path", path).putBoolean("live_tcp", tcp).apply()
    }
    fun clearLive(c: Context) { sp(c).edit().remove("live_path").remove("live_tcp").apply() }
}

object Storage {
    fun dir(c: Context): File {
        val base = c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: c.filesDir
        val d = File(base, "Forthing")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun list(c: Context): List<File> {
        val files = dir(c).listFiles() ?: return emptyList()
        return files.filter { it.isFile && it.length() > 0 }.sortedByDescending { it.lastModified() }
    }

    fun lock(f: File): File {
        if (f.name.startsWith("LOCKED_")) return f
        val t = File(f.parentFile, "LOCKED_" + f.name)
        return if (f.renameTo(t)) t else f
    }

    fun unlock(f: File) {
        if (f.name.startsWith("LOCKED_")) f.renameTo(File(f.parentFile, f.name.removePrefix("LOCKED_")))
    }

    fun enforceLimit(c: Context) {
        val limit = Prefs.limitGb(c).toLong() * 1073741824L
        val files = list(c).sortedBy { it.lastModified() }
        var total = files.sumOf { it.length() }
        val now = System.currentTimeMillis()
        for (f in files) {
            if (total <= limit) break
            if (f.name.startsWith("LOCKED_")) continue
            if (now - f.lastModified() < 20000) continue
            total -= f.length()
            f.delete()
        }
    }

    fun summary(c: Context): String {
        val files = list(c)
        val used = files.sumOf { it.length() }
        return "${files.size} clips · ${fmtSize(used)} of ${Prefs.limitGb(c)} GB"
    }
}

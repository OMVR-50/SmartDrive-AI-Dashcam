package com.smartdrive.dashcam

import android.location.Location
import android.os.SystemClock
import java.io.BufferedWriter
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class TripSummary(
    val gpx: File,
    val summary: File,
    val distanceM: Double,
    val maxKmh: Float,
    val durationSec: Long,
    val points: Int,
    val startMs: Long,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double
)

class TripLogger(private val dir: File) {
    var distanceM = 0.0
        private set
    var maxSpeedKmh = 0f
        private set
    private var writer: BufferedWriter? = null
    private var file: File? = null
    private var startMs = 0L
    private var points = 0
    private var first: Location? = null
    private var last: Location? = null

    fun start() {
        startMs = System.currentTimeMillis()
        val name = "trip_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startMs)) + ".gpx"
        val f = File(dir, name)
        file = f
        writer = try {
            f.bufferedWriter().also { it.write(HEADER) }
        } catch (e: Exception) {
            null
        }
    }

    fun add(loc: Location, kmh: Float) {
        val w = writer ?: return
        if (loc.hasAccuracy() && loc.accuracy > 40f) return
        val prev = last
        if (prev != null) {
            val d = prev.distanceTo(loc)
            val dt = (loc.time - prev.time) / 1000.0
            if (d < 3f) return
            if (dt > 0 && d / dt > 70.0) return
            distanceM += d
        }
        if (first == null) first = loc
        last = loc
        if (kmh > maxSpeedKmh) maxSpeedKmh = kmh
        try {
            w.write(
                "<trkpt lat=\"${loc.latitude}\" lon=\"${loc.longitude}\"><ele>${loc.altitude}</ele>" +
                    "<time>${iso().format(Date(loc.time))}</time><speed>${loc.speed}</speed></trkpt>\n"
            )
            points++
            if (points % 10 == 0) w.flush()
        } catch (e: Exception) {
        }
    }

    fun stop() {
        val w = writer ?: return
        writer = null
        try {
            w.write("</trkseg></trk></gpx>\n")
            w.close()
        } catch (e: Exception) {
        }
        val f = file ?: return
        val a = first
        val b = last
        if (points < 2 || a == null || b == null) {
            f.delete()
            return
        }
        val duration = (System.currentTimeMillis() - startMs) / 1000L
        val line = listOf(
            distanceM.toString(), maxSpeedKmh.toString(), duration.toString(), points.toString(), startMs.toString(),
            a.latitude.toString(), a.longitude.toString(), b.latitude.toString(), b.longitude.toString()
        ).joinToString("|")
        try {
            File(dir, f.nameWithoutExtension + ".txt").writeText(line)
        } catch (e: Exception) {
        }
    }

    companion object {
        private const val HEADER =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<gpx version=\"1.1\" creator=\"SmartDrive AI\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n" +
                "<trk><name>SmartDrive trip</name><trkseg>\n"

        private fun iso(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

        fun list(dir: File): List<TripSummary> {
            val files = dir.listFiles() ?: return emptyList()
            return files.filter { it.name.endsWith(".txt") }.mapNotNull { s ->
                try {
                    val p = s.readText().trim().split("|")
                    TripSummary(
                        File(dir, s.nameWithoutExtension + ".gpx"), s,
                        p[0].toDouble(), p[1].toFloat(), p[2].toLong(), p[3].toInt(), p[4].toLong(),
                        p[5].toDouble(), p[6].toDouble(), p[7].toDouble(), p[8].toDouble()
                    )
                } catch (e: Exception) {
                    null
                }
            }.sortedByDescending { it.startMs }
        }
    }
}

class SrtWriter(file: File) {
    private val writer: BufferedWriter? = try { file.bufferedWriter() } catch (e: Exception) { null }
    private val start = SystemClock.elapsedRealtime()
    private var index = 0

    fun tick(text: String) {
        val w = writer ?: return
        val t = SystemClock.elapsedRealtime() - start
        index++
        try {
            w.write("$index\n${fmt(t)} --> ${fmt(t + 1000)}\n$text\n\n")
            if (index % 5 == 0) w.flush()
        } catch (e: Exception) {
        }
    }

    fun close() {
        try { writer?.close() } catch (e: Exception) { }
    }

    private fun fmt(ms: Long): String =
        String.format(Locale.US, "%02d:%02d:%02d,%03d", ms / 3_600_000L, ms / 60_000L % 60L, ms / 1000L % 60L, ms % 1000L)
}

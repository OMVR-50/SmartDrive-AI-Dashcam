#!/usr/bin/env python3
"""Forthing Dash-Cam V6 build-time upgrade.

Runs inside GitHub Actions AFTER the earlier V5 / camera-mode / dual scripts.
Adds: exact Forthing logo (from tools/forthing_logo.*), black/red theme, animations,
LibVLC + Media3 smart live connect for the factory DVR, read-only DVR SD explorer,
connection log sharing, version 6.0.0.
"""
from pathlib import Path
import re, sys

ROOT = Path('.')
PKG = ROOT / 'app/src/main/java/com/smartdrive/dashcam'
RES = ROOT / 'app/src/main/res'
MAIN = PKG / 'MainActivity.kt'
UI = PKG / 'Ui.kt'
SERVICE = PKG / 'DashcamService.kt'
MANIFEST = ROOT / 'app/src/main/AndroidManifest.xml'
GRADLE = ROOT / 'app/build.gradle.kts'

def fail(msg):
    print('V6 ERROR: ' + msg)
    sys.exit(1)

def warn(msg):
    print('V6 WARNING: ' + msg)

# ------------------------------------------------------------------ 1. Logo / icons
def make_icons():
    try:
        from PIL import Image, ImageDraw
    except ImportError:
        fail('Pillow is missing. Keep the "Set up Python" step in the workflow.')
    logo_file = None
    for name in ['forthing_logo.png', 'forthing_logo.jpg', 'forthing_logo.jpeg', 'forthing_logo.webp',
                 'Forthing_logo.png', 'image.png']:
        p = ROOT / 'tools' / name
        if p.exists():
            logo_file = p
            break
    if logo_file is None:
        fail('Upload your Forthing logo image to the tools folder as tools/forthing_logo.png')
    print('Using logo: ' + str(logo_file))
    img = Image.open(logo_file).convert('RGBA')
    # Remove the white background around the shield (flood fill from the corners only,
    # so the white lion inside the shield is kept).
    rgb = img.convert('RGB')
    w, h = rgb.size
    magic = (255, 0, 255)
    for corner in [(0, 0), (w - 1, 0), (0, h - 1), (w - 1, h - 1)]:
        px = rgb.getpixel(corner)
        if sum(px) > 600:
            ImageDraw.floodfill(rgb, corner, magic, thresh=60)
    data = []
    src = list(img.getdata())
    for i, px in enumerate(rgb.getdata()):
        if px == magic:
            data.append((0, 0, 0, 0))
        else:
            r, g, b, a = src[i]
            data.append((r, g, b, a))
    clean = Image.new('RGBA', (w, h))
    clean.putdata(data)
    bbox = clean.getbbox()
    if bbox:
        clean = clean.crop(bbox)

    def fit(im, box_w, box_h):
        im = im.copy()
        im.thumbnail((box_w, box_h), Image.LANCZOS)
        return im

    nodpi = RES / 'drawable-nodpi'
    nodpi.mkdir(parents=True, exist_ok=True)
    big = fit(clean, 512, 512)
    big.save(nodpi / 'forthing_logo_v6.png')

    # Adaptive icon foreground: 432x432, logo inside the 66% safe zone.
    fg = Image.new('RGBA', (432, 432), (0, 0, 0, 0))
    lg = fit(clean, 230, 250)
    fg.alpha_composite(lg, ((432 - lg.width) // 2, (432 - lg.height) // 2))
    fg.save(nodpi / 'ic_launcher_fg_v6.png')

    bg_color = (10, 10, 12, 255)
    red = (225, 6, 0, 255)
    for dens, size in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
        d = RES / ('mipmap-' + dens)
        d.mkdir(parents=True, exist_ok=True)
        for old in list(d.glob('ic_launcher*.webp')) + list(d.glob('ic_launcher*.xml')):
            old.unlink()
        scale = 4
        S = size * scale
        for shape in ['square', 'round']:
            canvas = Image.new('RGBA', (S, S), (0, 0, 0, 0))
            dr = ImageDraw.Draw(canvas)
            if shape == 'round':
                dr.ellipse([0, 0, S - 1, S - 1], fill=bg_color)
                dr.ellipse([S * 0.03, S * 0.03, S * 0.97, S * 0.97], outline=red, width=max(2, S // 40))
            else:
                dr.rounded_rectangle([0, 0, S - 1, S - 1], radius=S // 5, fill=bg_color)
                dr.rounded_rectangle([S * 0.03, S * 0.03, S * 0.97, S * 0.97], radius=S // 6, outline=red, width=max(2, S // 40))
            lg = fit(clean, int(S * 0.58), int(S * 0.66))
            canvas.alpha_composite(lg, ((S - lg.width) // 2, (S - lg.height) // 2))
            canvas = canvas.resize((size, size), Image.LANCZOS)
            canvas.save(d / ('ic_launcher.png' if shape == 'square' else 'ic_launcher_round.png'))

    any_dir = RES / 'mipmap-anydpi-v26'
    any_dir.mkdir(parents=True, exist_ok=True)
    adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n'
                '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@color/v6_icon_bg" />\n'
                '    <foreground android:drawable="@drawable/ic_launcher_fg_v6" />\n'
                '</adaptive-icon>\n')
    (any_dir / 'ic_launcher.xml').write_text(adaptive)
    (any_dir / 'ic_launcher_round.xml').write_text(adaptive)
    other_any = RES / 'mipmap-anydpi'
    if other_any.exists():
        for old in other_any.glob('ic_launcher*.xml'):
            old.unlink()
    values = RES / 'values'
    values.mkdir(parents=True, exist_ok=True)
    (values / 'v6_colors.xml').write_text('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                                          '    <color name="v6_icon_bg">#0A0A0C</color>\n</resources>\n')
    print('Icons generated from your logo')

# ------------------------------------------------------------------ 2. New Kotlin file
V6KIT = r'''package com.smartdrive.dashcam

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URL
import kotlin.math.PI
import kotlin.math.sin

data class V6Attempt(val engine: String, val url: String, val transport: String)

object V6Anim {
    private fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density + 0.5f).toInt()

    fun logoView(c: Context): View {
        val iv = ImageView(c)
        iv.setImageResource(R.drawable.forthing_logo_v6)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.contentDescription = "Forthing"
        ObjectAnimator.ofPropertyValuesHolder(
            iv,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.08f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.08f)
        ).apply {
            duration = 1600L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
        return iv
    }

    fun breathe(v: View) {
        ObjectAnimator.ofPropertyValuesHolder(
            v,
            PropertyValuesHolder.ofFloat("scaleX", 1f, 1.03f),
            PropertyValuesHolder.ofFloat("scaleY", 1f, 1.03f)
        ).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    fun entrance(v: View) {
        v.alpha = 0f
        v.translationY = dp(v.context, 28).toFloat()
        v.animate().alpha(1f).translationY(0f).setDuration(420L).setInterpolator(DecelerateInterpolator()).start()
    }

    fun popIn(v: View) {
        v.scaleX = 0.85f
        v.scaleY = 0.85f
        v.animate().scaleX(1f).scaleY(1f).setDuration(260L).setInterpolator(OvershootInterpolator()).start()
    }

    fun scanLine(line: View, frame: View) {
        frame.post {
            val h = frame.height.toFloat()
            if (h > 0f) {
                ObjectAnimator.ofFloat(line, "translationY", 0f, h - dp(frame.context, 2)).apply {
                    duration = 2200L
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    interpolator = LinearInterpolator()
                    start()
                }
            }
        }
    }

    fun splash(a: Activity) {
        val root = FrameLayout(a)
        root.setBackgroundColor(Color.parseColor("#0A0A0C"))
        root.isClickable = true
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER
        val logo = ImageView(a)
        logo.setImageResource(R.drawable.forthing_logo_v6)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        col.addView(logo, LinearLayout.LayoutParams(dp(a, 130), dp(a, 150)))
        val title = TextView(a)
        title.text = "FORTHING"
        title.setTextColor(Color.WHITE)
        title.textSize = 26f
        title.letterSpacing = 0.45f
        title.typeface = Typeface.DEFAULT_BOLD
        title.gravity = Gravity.CENTER
        col.addView(title, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(a, 18) })
        val bar = View(a)
        bar.setBackgroundColor(Color.parseColor("#E10600"))
        bar.scaleX = 0f
        col.addView(bar, LinearLayout.LayoutParams(dp(a, 190), dp(a, 3)).apply { topMargin = dp(a, 12) })
        val sub = TextView(a)
        sub.text = "DASH-CAM  ·  Developed by Omar Montaser Omara"
        sub.setTextColor(Color.parseColor("#A9A3A6"))
        sub.textSize = 12f
        sub.gravity = Gravity.CENTER
        col.addView(sub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(a, 12) })
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        a.addContentView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        logo.alpha = 0f
        logo.scaleX = 0.55f
        logo.scaleY = 0.55f
        logo.rotationY = -90f
        logo.animate().alpha(1f).scaleX(1f).scaleY(1f).rotationY(0f).setDuration(800L).setInterpolator(OvershootInterpolator()).start()
        title.alpha = 0f
        title.translationY = dp(a, 22).toFloat()
        title.animate().alpha(1f).translationY(0f).setStartDelay(420L).setDuration(520L).start()
        bar.animate().scaleX(1f).setStartDelay(700L).setDuration(650L).start()
        sub.alpha = 0f
        sub.animate().alpha(1f).setStartDelay(950L).setDuration(450L).start()
        root.animate().alpha(0f).setStartDelay(2100L).setDuration(500L).withEndAction {
            (root.parent as? ViewGroup)?.removeView(root)
        }.start()
    }

    fun roadView(c: Context): View = RoadView(c)
}

/** Animated road with moving red lane lines and a driving car silhouette. */
class RoadView(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 900L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#141417")
        canvas.drawRoundRect(0f, 0f, w, h, h * 0.22f, h * 0.22f, paint)
        val dash = w / 9f
        val laneY = h * 0.80f
        paint.color = Color.parseColor("#E10600")
        var x = -phase * dash * 2f
        while (x < w) {
            canvas.drawRect(x, laneY, x + dash, laneY + h * 0.05f, paint)
            x += dash * 2f
        }
        val bounce = sin(phase * 2f * PI.toFloat()) * h * 0.015f
        val carW = w * 0.24f
        val carH = h * 0.26f
        val left = w * 0.38f
        val top = h * 0.40f + bounce
        paint.color = Color.parseColor("#2A2A30")
        canvas.drawRoundRect(left + carW * 0.18f, top - carH * 0.55f, left + carW * 0.78f, top + carH * 0.2f, carH * 0.3f, carH * 0.3f, paint)
        paint.color = Color.parseColor("#E8E8EC")
        canvas.drawRoundRect(left, top, left + carW, top + carH, carH * 0.35f, carH * 0.35f, paint)
        paint.color = Color.parseColor("#E10600")
        canvas.drawRect(left, top + carH * 0.25f, left + carW * 0.07f, top + carH * 0.55f, paint)
        paint.color = Color.argb(110, 255, 230, 160)
        canvas.drawRect(left + carW, top + carH * 0.30f, left + carW * 1.55f, top + carH * 0.55f, paint)
        paint.color = Color.parseColor("#0A0A0C")
        val r = carH * 0.28f
        canvas.drawCircle(left + carW * 0.22f, top + carH, r, paint)
        canvas.drawCircle(left + carW * 0.78f, top + carH, r, paint)
        paint.color = Color.parseColor("#E10600")
        canvas.drawCircle(left + carW * 0.22f, top + carH, r * 0.35f, paint)
        canvas.drawCircle(left + carW * 0.78f, top + carH, r * 0.35f, paint)
        paint.color = Color.WHITE
        paint.textSize = h * 0.17f
        paint.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText("FORTHING  LIVE", w * 0.04f, h * 0.24f, paint)
    }
}

/** Live view using LibVLC (handles RTSP streams that the default Android player rejects). */
class DvrVlcPlayer(private val ctx: Context, private val layout: VLCVideoLayout) {
    private var libVlc: LibVLC? = null
    private var mp: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var timeout: Runnable? = null

    fun play(url: String, transport: String, timeoutMs: Long, onResult: (Boolean, String) -> Unit) {
        stop()
        val opts = arrayListOf("--network-caching=350", "--live-caching=350", "--no-audio", "--drop-late-frames", "--skip-frames")
        if (transport == "TCP") opts.add("--rtsp-tcp")
        val lib = LibVLC(ctx, opts)
        val player = MediaPlayer(lib)
        libVlc = lib
        mp = player
        player.attachViews(layout, null, false, false)
        val media = Media(lib, Uri.parse(url))
        media.setHWDecoderEnabled(true, false)
        media.addOption(":network-caching=350")
        if (transport == "TCP") media.addOption(":rtsp-tcp")
        player.setMedia(media)
        media.release()
        var finished = false
        fun finish(ok: Boolean, msg: String) {
            if (finished || mp !== player) return
            finished = true
            timeout?.let { handler.removeCallbacks(it) }
            onResult(ok, msg)
        }
        player.setEventListener { ev ->
            val type = ev.type
            if (type == MediaPlayer.Event.Vout && ev.voutCount > 0) {
                handler.post { finish(true, "video output started") }
            } else if (type == MediaPlayer.Event.EncounteredError) {
                handler.post { finish(false, "VLC could not open the stream") }
            } else if (type == MediaPlayer.Event.EndReached) {
                handler.post { finish(false, "stream ended") }
            }
            Unit
        }
        val t = Runnable { finish(false, "no video within " + (timeoutMs / 1000) + " s") }
        timeout = t
        handler.postDelayed(t, timeoutMs)
        player.play()
    }

    fun stop() {
        timeout?.let { handler.removeCallbacks(it) }
        timeout = null
        val p = mp
        mp = null
        if (p != null) {
            try { p.setEventListener(null) } catch (e: Throwable) { }
            try { p.stop() } catch (e: Throwable) { }
            try { p.detachViews() } catch (e: Throwable) { }
            try { p.release() } catch (e: Throwable) { }
        }
        try { libVlc?.release() } catch (e: Throwable) { }
        libVlc = null
    }
}

/** Read-only discovery of recordings stored on the factory DVR SD card. Never deletes or changes settings. */
object DvrProbe {
    data class DvrFile(val name: String, val path: String, val info: String, val urls: List<String>)

    class Result {
        val log = mutableListOf<String>()
        val files = mutableListOf<DvrFile>()
        var device = ""
    }

    private val mediaExt = listOf(".mp4", ".mov", ".ts", ".avi", ".mkv", ".jpg", ".jpeg")
    private fun isMedia(name: String): Boolean {
        val n = name.lowercase()
        return mediaExt.any { n.endsWith(it) }
    }

    private val mediaRegex = Regex("(?i)[A-Za-z0-9_\\-./%]+\\.(mp4|mov|ts|avi|mkv|jpg|jpeg)")

    private val httpPaths = listOf(
        "/", "/SD0/", "/tmp/SD0/", "/tmp/fuse_d/", "/DCIM/", "/sd/", "/SD/", "/sdcard/", "/mnt/sd/", "/mnt/sdcard/",
        "/NORMAL/", "/Normal/", "/normal/", "/EVENT/", "/Event/", "/event/", "/EMR/", "/Emergency/", "/PARK/", "/Parking/",
        "/Record/", "/record/", "/RECORD/", "/Video/", "/video/", "/VIDEO/", "/Movie/", "/MOVIE/", "/Photo/", "/PHOTO/",
        "/files/", "/media/", "/data/",
        "/?custom=1&cmd=3015",
        "/app/getfilelist?folder=loop&start=0&end=99", "/app/getfilelist?folder=event&start=0&end=99",
        "/cgi-bin/Config.cgi?action=dir&property=Normal&format=all&count=99",
        "/cgi-bin/Config.cgi?action=dir&property=DCIM&format=all&count=99",
        "/cgi-bin/hisnet/getdirfilelist.cgi?-dir=norm&-start=0&-end=99",
        "/api/filelist", "/filelist", "/getfilelist", "/list"
    )

    fun scan(host: String): Result {
        val r = Result()
        amba(host, r)
        http(host, r)
        return r
    }

    private fun readMsg(inp: InputStream, msgId: Int, r: Result, waitMs: Long): JSONObject? {
        val end = System.currentTimeMillis() + waitMs
        val sb = StringBuilder()
        var depth = 0
        var inString = false
        var escape = false
        while (System.currentTimeMillis() < end) {
            val c = try { inp.read() } catch (e: SocketTimeoutException) { -2 }
            if (c == -2) continue
            if (c < 0) return null
            val ch = c.toChar()
            if (depth == 0) {
                if (ch == '{') {
                    depth = 1
                    sb.setLength(0)
                    sb.append(ch)
                }
                continue
            }
            sb.append(ch)
            if (inString) {
                if (escape) {
                    escape = false
                } else if (ch == '\\') {
                    escape = true
                } else if (ch == '"') {
                    inString = false
                }
            } else if (ch == '"') {
                inString = true
            } else if (ch == '{') {
                depth++
            } else if (ch == '}') {
                depth--
                if (depth == 0) {
                    val txt = sb.toString()
                    r.log.add("<- " + txt.take(400))
                    val o = try { JSONObject(txt) } catch (e: Exception) { null }
                    if (o != null && o.optInt("msg_id", -1) == msgId) return o
                }
            }
        }
        return null
    }

    private fun urlsFor(host: String, path: String): List<String> {
        val rel = path.removePrefix("/tmp/fuse_d/").removePrefix("/tmp/SD0/").removePrefix("/")
        return listOf(
            "http://$host/SD0/$rel", "http://$host/$rel", "http://$host/DCIM/$rel", "http://$host/tmp/SD0/$rel"
        ).distinct()
    }

    private fun amba(host: String, r: Result) {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(host, 7878), 2500)
            s.soTimeout = 700
            r.log.add("TCP 7878 connected")
            val out = s.getOutputStream()
            val inp = s.getInputStream()
            fun send(json: String) {
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
                r.log.add("-> " + json.trim())
            }
            var start: JSONObject? = null
            for (variant in listOf("{\"msg_id\":257,\"token\":0}", "{\"msg_id\":257,\"token\":0,\"param\":0}", "{\"msg_id\":257,\"token\":0}\n")) {
                send(variant)
                start = readMsg(inp, 257, r, 3500L)
                if (start != null) break
            }
            if (start == null) {
                r.log.add("7878: no JSON session reply (DVR is not using the Ambarella-style protocol, or another app holds the session)")
                return
            }
            val token = start.optInt("param", 1)
            r.log.add("Session token $token (rval ${start.optInt("rval", -99)})")
            send("{\"msg_id\":11,\"token\":$token}")
            readMsg(inp, 11, r, 3000L)?.let { r.device = it.toString() }
            send("{\"msg_id\":5,\"token\":$token,\"type\":\"free\"}")
            readMsg(inp, 5, r, 2500L)
            val queue = ArrayDeque<String>()
            queue.addAll(listOf("/tmp/SD0/", "/tmp/fuse_d/", "/tmp/SD0/DCIM/", "/tmp/fuse_d/DCIM/"))
            val seen = HashSet<String>()
            var budget = 40
            while (queue.isNotEmpty() && budget > 0 && r.files.size < 400) {
                budget--
                val dir = queue.removeFirst()
                if (!seen.add(dir)) continue
                send("{\"msg_id\":1282,\"token\":$token,\"param\":\"$dir -D -S\"}")
                var o = readMsg(inp, 1282, r, 3000L)
                if (o == null || o.optInt("rval", -1) != 0) {
                    send("{\"msg_id\":1283,\"token\":$token,\"param\":\"$dir\"}")
                    readMsg(inp, 1283, r, 2500L)
                    send("{\"msg_id\":1282,\"token\":$token,\"param\":\" -D -S\"}")
                    o = readMsg(inp, 1282, r, 3000L)
                }
                val listing = o?.optJSONArray("listing") ?: continue
                for (i in 0 until listing.length()) {
                    val item = listing.optJSONObject(i) ?: continue
                    val keys = item.keys()
                    while (keys.hasNext()) {
                        val name = keys.next()
                        val info = item.optString(name)
                        if (name.endsWith("/")) {
                            if (dir.count { it == '/' } < 7) queue.add(dir + name)
                        } else if (isMedia(name)) {
                            r.files.add(DvrFile(name, dir + name, info, urlsFor(host, dir + name)))
                        }
                    }
                }
            }
            send("{\"msg_id\":258,\"token\":$token}")
        } catch (e: Exception) {
            r.log.add("7878 error: " + (e.message ?: e.javaClass.simpleName))
        } finally {
            try { s.close() } catch (e: Exception) { }
        }
    }

    private fun http(host: String, r: Result) {
        val found = HashSet<String>()
        r.files.forEach { found.addAll(it.urls) }
        for (p in httpPaths) {
            try {
                val c = URL("http://$host$p").openConnection() as HttpURLConnection
                c.connectTimeout = 2000
                c.readTimeout = 2500
                val code = c.responseCode
                val server = c.getHeaderField("Server") ?: "-"
                val type = c.getHeaderField("Content-Type") ?: "-"
                var body = ""
                if (code == 200) {
                    val bytes = c.inputStream.use { it.readBytes() }
                    body = String(bytes, 0, minOf(bytes.size, 200000), Charsets.UTF_8)
                }
                c.disconnect()
                r.log.add("HTTP $p -> $code · $server · $type · ${body.length} chars")
                if (body.isNotEmpty()) {
                    r.log.add("   " + body.take(300).replace("\n", " "))
                    val base = p.substringBefore('?').let { if (it.endsWith("/")) it else "$it/" }
                    for (m in mediaRegex.findAll(body)) {
                        val ref = m.value
                        val abs = if (ref.startsWith("/")) "http://$host$ref" else "http://$host$base$ref"
                        if (found.add(abs) && r.files.size < 400) {
                            r.files.add(DvrFile(ref.substringAfterLast('/'), ref, "found via HTTP $p", listOf(abs)))
                        }
                    }
                }
            } catch (e: Exception) {
                r.log.add("HTTP $p -> error " + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    /** Returns null when the download succeeded, otherwise the error text. */
    fun download(f: DvrFile, dest: File, progress: (Long) -> Unit): String? {
        var last = "not found"
        for (u in f.urls) {
            try {
                val c = URL(u).openConnection() as HttpURLConnection
                c.connectTimeout = 4000
                c.readTimeout = 10000
                if (c.responseCode != 200) {
                    last = "HTTP " + c.responseCode + " at " + u
                    c.disconnect()
                    continue
                }
                var total = 0L
                c.inputStream.use { inp ->
                    dest.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            total += n
                            progress(total)
                        }
                    }
                }
                c.disconnect()
                if (total > 0) return null
                last = "empty file at $u"
            } catch (e: Exception) {
                last = (e.message ?: e.javaClass.simpleName) + " at " + u
            }
        }
        dest.delete()
        return last
    }
}
'''

# ------------------------------------------------------------------ 3. MainActivity code
FIELDS = r'''    private var processBound = false
    // V6_FORTHING fields
    private var vlcLayout: org.videolan.libvlc.util.VLCVideoLayout? = null
    private var vlcPlayer: DvrVlcPlayer? = null
    private var v6ScanLine: View? = null
    private var v6Gen = 0
    private val v6LogLines = mutableListOf<String>()'''

PLAYER_BLOCK_OLD = '''        val pv = PlayerView(this).apply { useController = false }
        frame.addView(pv, FrameLayout.LayoutParams(MATCH, MATCH))
        wifiPlayerView = pv'''

PLAYER_BLOCK_NEW = r'''        val pv = PlayerView(this).apply { useController = false }
        frame.addView(pv, FrameLayout.LayoutParams(MATCH, MATCH))
        wifiPlayerView = pv
        val vlcView = org.videolan.libvlc.util.VLCVideoLayout(this).apply { visibility = View.GONE }
        frame.addView(vlcView, FrameLayout.LayoutParams(MATCH, MATCH))
        vlcLayout = vlcView
        val v6Line = View(this).apply { setBackgroundColor(Color.argb(150, 225, 6, 0)) }
        frame.addView(v6Line, FrameLayout.LayoutParams(MATCH, ui.dp(2)))
        v6ScanLine = v6Line
        V6Anim.scanLine(v6Line, frame)'''

STATUS_OLD = '''        wifiStatus = st
        list.addView(st, ui.lpMW(10))'''

STATUS_NEW = r'''        wifiStatus = st
        list.addView(st, ui.lpMW(10))

        val v6Card = ui.card(14)
        v6Card.addView(ui.text("⚡ Smart Live Connect", 17f, Palette.RED, true))
        v6Card.addView(ui.text("Tries two video engines (VLC and Media3), Auto/TCP transport and several stream paths on 192.168.42.1, then saves the first one that shows real video.", 12f, Palette.MUTED))
        val v6TrOptions = listOf("AUTO", "TCP", "UDP")
        val v6TrIndex = v6TrOptions.indexOf(v6Prefs().getString("pref_transport", "AUTO")).let { if (it < 0) 0 else it }
        v6Card.addView(choiceRow(listOf("Auto", "TCP", "UDP"), v6TrIndex) { i ->
            v6Prefs().edit().putString("pref_transport", v6TrOptions[i]).apply()
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(8); bottomMargin = ui.dp(8) })
        v6Card.addView(ui.button("▶  SMART CONNECT LIVE VIEW", Palette.RED, Color.WHITE) { v6SmartConnect(input) }, ui.lpMW(8))
        v6Card.addView(ui.button("⇪  Share connection log", Palette.SURFACE2, Palette.RED) { v6ShareLog() })
        list.addView(v6Card, ui.lpMW(10))

        val v6Ex = ui.card(14)
        v6Ex.addView(ui.text("🗂 DVR SD-card recordings (read-only)", 17f, Palette.RED, true))
        v6Ex.addView(ui.text("DVR HW SX5G-3602050_A_V00 · SW SX5G-3602050_A_P00", 11f, Palette.MUTED))
        val v6ExStatus = ui.text("Reads the recordings list from the car DVR. Nothing on the DVR is changed or deleted. Downloads are saved to this phone (Clips tab).", 12f, Palette.MUTED)
        v6Ex.addView(v6ExStatus)
        val v6ExList = ui.column()
        v6Ex.addView(ui.button("Scan DVR recordings", Palette.SURFACE2, Palette.RED) { v6Scan(v6ExStatus, v6ExList) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(8); bottomMargin = ui.dp(8) })
        v6Ex.addView(v6ExList)
        list.addView(v6Ex, ui.lpMW(10))

        handler.postDelayed({
            if (tab == 3 && wifiStatus === st && vlcPlayer == null && player == null) v6SmartConnect(input)
        }, 900L)'''

FUNCS = r'''    // V6_FORTHING: smart DVR live connect + read-only SD explorer
    private fun connectWifi(raw: String) {
        val url = raw.trim()
        val scheme = Uri.parse(url).scheme?.lowercase(Locale.US)
        if (scheme == null || (scheme != "rtsp" && scheme != "http" && scheme != "https")) {
            wifiStatus?.text = t("Enter a valid rtsp:// or http:// URL", "أدخل رابطاً صحيحاً يبدأ بـ rtsp:// أو http://")
            return
        }
        settings.wifiUrl = url
        v6Gen++
        val tr = v6Prefs().getString("pref_transport", "AUTO") ?: "AUTO"
        v6RunAttempts(listOf(V6Attempt("VLC", url, tr), V6Attempt("MEDIA3", url, tr)), 0, v6Gen, null)
    }

    private fun v6Prefs() = getSharedPreferences("v6_dvr", Context.MODE_PRIVATE)

    private fun v6Log(line: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        v6LogLines.add("$stamp  $line")
        while (v6LogLines.size > 800) v6LogLines.removeAt(0)
    }

    private fun v6SmartConnect(input: EditText) {
        v6Gen++
        val gen = v6Gen
        val host = "192.168.42.1"
        if (!bindProcessToWifi()) {
            wifiStatus?.text = "Connect this phone to the FORTHING-… Wi-Fi first, then tap Smart connect."
            return
        }
        wifiStatus?.text = "Checking the DVR at $host…"
        v6ScanLine?.visibility = View.VISIBLE
        Thread {
            val reachable = try {
                java.net.Socket().use { s ->
                    s.connect(java.net.InetSocketAddress(host, 554), 1800)
                    true
                }
            } catch (e: Exception) {
                false
            }
            runOnUiThread {
                if (gen != v6Gen || tab != 3) return@runOnUiThread
                v6Log("RTSP port 554 reachable: $reachable")
                if (!reachable) {
                    wifiStatus?.text = "DVR not reachable at $host:554. Turn the car on and connect the phone to the FORTHING Wi-Fi."
                    return@runOnUiThread
                }
                val prefs = v6Prefs()
                val attempts = mutableListOf<V6Attempt>()
                val sEngine = prefs.getString("engine", null)
                val sUrl = prefs.getString("url", null)
                val sTr = prefs.getString("transport", null)
                if (sEngine != null && sUrl != null && sTr != null) attempts.add(V6Attempt(sEngine, sUrl, sTr))
                val typed = input.text.toString().trim()
                val main = if (typed.startsWith("rtsp://", true)) typed else "rtsp://$host:554/live"
                for (engine in listOf("VLC", "MEDIA3")) {
                    for (tr in listOf("AUTO", "TCP")) attempts.add(V6Attempt(engine, main, tr))
                }
                for (path in listOf("/live", "/", "/live/ch00_0", "/stream", "/ch0")) {
                    attempts.add(V6Attempt("VLC", "rtsp://$host:554$path", "AUTO"))
                    attempts.add(V6Attempt("VLC", "rtsp://$host:554$path", "TCP"))
                }
                v6RunAttempts(attempts.distinct(), 0, gen, input)
            }
        }.start()
    }

    private fun v6RunAttempts(list: List<V6Attempt>, index: Int, gen: Int, input: EditText?) {
        if (gen != v6Gen || tab != 3) return
        if (index >= list.size) {
            wifiStatus?.text = "No video yet after ${list.size} attempts. Tap ‘Share connection log’ and send the file so the DVR protocol can be added."
            v6Log("All ${list.size} live attempts failed")
            return
        }
        val a = list[index]
        wifiStatus?.text = "Connecting ${index + 1}/${list.size} · ${a.engine} · ${a.transport} · ${a.url.removePrefix("rtsp://")}"
        releasePlayer()
        bindProcessToWifi()
        val callback: (Boolean, String) -> Unit = { ok, msg ->
            if (gen == v6Gen && tab == 3) {
                v6Log(a.engine + " " + a.transport + " " + a.url + " -> " + (if (ok) "VIDEO OK" else "failed: $msg"))
                if (ok) {
                    v6Prefs().edit().putString("engine", a.engine).putString("url", a.url).putString("transport", a.transport).apply()
                    settings.wifiUrl = a.url
                    input?.setText(a.url)
                    v6ScanLine?.visibility = View.GONE
                    wifiStatus?.text = "● LIVE · " + a.engine + " · " + a.transport + " · saved for next time"
                } else {
                    handler.postDelayed({ v6RunAttempts(list, index + 1, gen, input) }, 300L)
                }
            }
        }
        if (a.engine == "VLC") v6PlayVlc(a, callback) else v6PlayMedia3(a, callback)
    }

    private fun v6PlayVlc(a: V6Attempt, done: (Boolean, String) -> Unit) {
        val layout = vlcLayout
        if (layout == null) {
            done(false, "no video surface")
            return
        }
        wifiPlayerView?.visibility = View.INVISIBLE
        layout.visibility = View.VISIBLE
        val p = DvrVlcPlayer(this, layout)
        vlcPlayer = p
        try {
            p.play(a.url, a.transport, 8000L, done)
        } catch (e: Throwable) {
            done(false, "VLC init: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun v6PlayMedia3(a: V6Attempt, done: (Boolean, String) -> Unit) {
        vlcLayout?.visibility = View.GONE
        wifiPlayerView?.visibility = View.VISIBLE
        val p = ExoPlayer.Builder(this).build()
        player = p
        wifiPlayerView?.player = p
        var finished = false
        val timeout = Runnable {
            if (!finished) {
                finished = true
                done(false, "Media3: no video frame within 9 s")
            }
        }
        p.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (!finished) {
                    finished = true
                    handler.removeCallbacks(timeout)
                    done(true, "Media3 first frame")
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (!finished) {
                    finished = true
                    handler.removeCallbacks(timeout)
                    done(false, "Media3: " + (error.message ?: error.errorCodeName) + " / " + (error.cause?.message ?: "-"))
                }
            }
        })
        val item = MediaItem.fromUri(a.url)
        if (a.url.startsWith("rtsp", true)) {
            val factory = RtspMediaSource.Factory().setTimeoutMs(6000L)
            if (a.transport == "TCP") factory.setForceUseRtpTcp(true)
            p.setMediaSource(factory.createMediaSource(item))
        } else {
            p.setMediaItem(item)
        }
        p.prepare()
        p.playWhenReady = true
        handler.postDelayed(timeout, 9000L)
    }

    private fun v6ShareLog() {
        try {
            val f = File(filesDir, "forthing_dvr_log.txt")
            val sb = StringBuilder()
            sb.append("Forthing Dash-Cam V6 - DVR diagnostic log\n")
            sb.append("DVR: HW SX5G-3602050_A_V00 / SW SX5G-3602050_A_P00 / Wi-Fi FORTHING-A501680 / 192.168.42.1\n")
            sb.append("Phone: " + Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + ")\n\n")
            v6LogLines.forEach { sb.append(it).append('\n') }
            f.writeText(sb.toString())
            shareFile(f, "text/plain")
        } catch (e: Exception) {
            toast("Log error: " + (e.message ?: ""))
        }
    }

    private fun v6Scan(status: TextView, box: LinearLayout) {
        if (!bindProcessToWifi()) {
            status.text = "Connect this phone to the FORTHING-… Wi-Fi first."
            return
        }
        status.text = "Scanning the DVR (read-only)… this can take up to a minute."
        box.removeAllViews()
        Thread {
            val res = try {
                DvrProbe.scan("192.168.42.1")
            } catch (e: Throwable) {
                DvrProbe.Result().also { it.log.add("scan error: " + (e.message ?: e.javaClass.simpleName)) }
            }
            runOnUiThread {
                res.log.forEach { v6Log(it) }
                if (res.device.isNotEmpty()) v6Log("DVR device info: " + res.device)
                status.text = if (res.files.isEmpty()) {
                    "No recordings list found yet (" + res.log.size + " checks). Tap ‘Share connection log’ in Smart Live Connect and send the file so the DVR file protocol can be added."
                } else {
                    res.files.size.toString() + " DVR files found" + (if (res.device.isNotEmpty()) "\n" + res.device.take(160) else "")
                }
                res.files.take(200).forEach { f -> box.addView(v6FileRow(f), ui.lpMW(8)) }
            }
        }.start()
    }

    private fun v6FileRow(f: DvrProbe.DvrFile): View {
        val c = ui.card(10)
        c.addView(ui.text(f.name, 13f, Palette.TEXT, true))
        val meta = ui.text(f.info, 11f, Palette.MUTED)
        c.addView(meta)
        val row = ui.row()
        row.addView(ui.smallButton("⬇ Download", Palette.RED) { v6Download(f, meta) }, ui.lpWeight(end = 4))
        row.addView(ui.smallButton("▶ Stream", Palette.TEXT) { v6StreamFile(f) }, ui.lpWeight(start = 4))
        c.addView(row)
        return c
    }

    private fun v6Download(f: DvrProbe.DvrFile, meta: TextView) {
        val base = f.name.substringAfterLast('/')
        val fileName = ClipStore.PROTECTED_PREFIX + "DVR_" + (if (base.lowercase(Locale.US).endsWith(".mp4")) base else "$base.mp4")
        val dest = File(ClipStore.dir(this), fileName)
        meta.text = "Downloading…"
        var lastUpdate = 0L
        Thread {
            val err = DvrProbe.download(f, dest) { bytes ->
                val now = System.currentTimeMillis()
                if (now - lastUpdate > 500L) {
                    lastUpdate = now
                    runOnUiThread { meta.text = String.format(Locale.US, "Downloading… %.1f MB", bytes / 1048576.0) }
                }
            }
            runOnUiThread {
                meta.text = if (err == null) "Saved to this phone · open the Clips tab" else "Download failed: $err"
                v6Log("Download " + f.name + " -> " + (err ?: "OK"))
            }
        }.start()
    }

    private fun v6StreamFile(f: DvrProbe.DvrFile) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val pv = PlayerView(this)
        val p = ExoPlayer.Builder(this).build()
        pv.player = p
        p.setMediaItem(MediaItem.fromUri(f.urls.first()))
        p.prepare()
        p.playWhenReady = true
        dialog.setContentView(pv)
        dialog.setOnDismissListener { p.release() }
        dialog.show()
    }

'''

def patch_main():
    if not MAIN.exists():
        fail('MainActivity.kt not found')
    s = MAIN.read_text(encoding='utf-8')
    if 'V6_FORTHING' in s:
        print('MainActivity already has V6')
        return
    # required: replace connectWifi with V6 version
    a = s.find('    private fun connectWifi(raw: String) {')
    b = s.find('    private fun bindProcessToWifi(): Boolean {')
    if a < 0 or b < 0 or b < a:
        fail('connectWifi / bindProcessToWifi not found in MainActivity.kt')
    s = s[:a] + FUNCS + s[b:]
    if '    private var processBound = false' not in s:
        fail('processBound field not found')
    s = s.replace('    private var processBound = false', FIELDS, 1)
    if PLAYER_BLOCK_OLD not in s:
        fail('Factory DVR player block not found')
    s = s.replace(PLAYER_BLOCK_OLD, PLAYER_BLOCK_NEW, 1)
    if STATUS_OLD not in s:
        fail('Factory DVR status line not found')
    s = s.replace(STATUS_OLD, STATUS_NEW, 1)
    old = '    private fun releasePlayer() {\n        player?.release()'
    if old not in s:
        fail('releasePlayer not found')
    s = s.replace(old, '    private fun releasePlayer() {\n        vlcPlayer?.stop()\n        vlcPlayer = null\n        player?.release()', 1)

    # optional: tab handling, animations, branding
    def opt(old, new, label):
        nonlocal s
        if old in s:
            s = s.replace(old, new, 1)
        else:
            warn('optional change skipped: ' + label)
    opt('        if (tab == 3 && i != 3) releasePlayer()',
        '        if (tab == 3 && i != 3) {\n            v6Gen++\n            releasePlayer()\n        }', 'cancel live on tab change')
    opt('        wifiPlayerView = null\n        wifiStatus = null',
        '        wifiPlayerView = null\n        wifiStatus = null\n        vlcLayout = null\n        v6ScanLine = null', 'reset V6 views')
    opt('        handler.removeCallbacks(statsLoop)\n        releasePlayer()',
        '        handler.removeCallbacks(statsLoop)\n        v6Gen++\n        releasePlayer()', 'stop on background')
    opt('        content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))',
        '        content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))\n        V6Anim.entrance(v)', 'tab entrance animation')
    opt('        content.removeAllViews()',
        '        navButtons.forEach { b -> if (b.background != null) V6Anim.popIn(b) }\n        content.removeAllViews()', 'nav pop animation')
    opt('        recButton = recBtn', '        recButton = recBtn\n        V6Anim.breathe(recBtn)', 'record button animation')
    opt('        buildShell()\n        requestCorePermissions()',
        '        buildShell()\n        if (savedInstanceState == null) V6Anim.splash(this)\n        requestCorePermissions()', 'splash animation')
    s2, n = re.subn(r'header\.addView\(ui\.text\("◉", 26f, Palette\.\w+, true\), LinearLayout\.LayoutParams\(WRAP, WRAP\)\.apply \{ marginEnd = ui\.dp\(8\) \}\)',
                    'header.addView(V6Anim.logoView(this), LinearLayout.LayoutParams(ui.dp(40), ui.dp(46)).apply { marginEnd = ui.dp(10) })', s, count=1)
    if n:
        s = s2
    else:
        warn('header logo not replaced')
    # Factory DVR road animation + title
    w = s.find('private fun buildWifi(): View')
    if w >= 0:
        lc = s.find('val list = ui.column()', w)
        if lc >= 0:
            eol = s.find('\n', lc)
            s = s[:eol + 1] + '        list.addView(V6Anim.roadView(this), LinearLayout.LayoutParams(MATCH, ui.dp(78)).apply { bottomMargin = ui.dp(10) })\n' + s[eol + 1:]
    s = s.replace('t("Wi-Fi Dashcam", "كاميرا واي فاي")', 't("Forthing Factory DVR", "كاميرا فورثينج")')
    s = s.replace('"SmartDrive AI"', '"Forthing Dash-Cam"').replace('Exclude SmartDrive', 'Exclude Forthing Dash-Cam')
    s = s.replace('Omar monttaser omara', 'Omar Montaser Omara')
    s = s.replace('t("Smart dashcam", "كاميرا قيادة ذكية")', 't("Factory DVR · Phone dashcam", "كاميرا السيارة · كاميرا الهاتف")')
    MAIN.write_text(s, encoding='utf-8')
    print('MainActivity patched for V6')

def patch_ui():
    if not UI.exists():
        warn('Ui.kt not found, theme colors unchanged')
        return
    u = UI.read_text(encoding='utf-8')
    colors = {'BG': '#0A0A0C', 'SURFACE': '#16161A', 'SURFACE2': '#23232A', 'STROKE': '#3A1C20',
              'ACCENT': '#FF2D3D', 'RED': '#E10600', 'TEXT': '#F5F2F2', 'MUTED': '#A9A3A6'}
    for name, val in colors.items():
        u = re.sub(r'(val\s+' + name + r'\s*=\s*Color\.parseColor\(")#[0-9A-Fa-f]{6,8}("\))', r'\g<1>' + val + r'\g<2>', u)
    i = u.find('object Palette')
    if i >= 0:
        j = u.find('{', i) + 1
        add = ''.join('\n    val %s = Color.parseColor("%s")' % (n, v) for n, v in colors.items()
                      if not re.search(r'val\s+' + n + r'\b', u))
        u = u[:j] + add + u[j:]
    else:
        warn('object Palette not found in Ui.kt')
    UI.write_text(u, encoding='utf-8')
    print('Theme set to black / red')

def patch_service():
    if SERVICE.exists():
        t = SERVICE.read_text(encoding='utf-8').replace('SmartDrive AI', 'Forthing Dash-Cam')
        SERVICE.write_text(t, encoding='utf-8')

def patch_manifest():
    m = MANIFEST.read_text(encoding='utf-8')
    a = m.find('<application')
    b = m.find('>', a)
    if a < 0:
        fail('application element missing in AndroidManifest.xml')
    tag = m[a:b]
    for attr, value in [('android:label', 'Forthing Dash-Cam'), ('android:icon', '@mipmap/ic_launcher'),
                        ('android:roundIcon', '@mipmap/ic_launcher_round')]:
        if attr + '=' in tag:
            tag = re.sub(attr + r'="[^"]*"', attr + '="' + value + '"', tag)
        else:
            tag += '\n        ' + attr + '="' + value + '"'
    m = m[:a] + tag + m[b:]
    if 'android.permission.INTERNET' not in m:
        m = m.replace('<application', '<uses-permission android:name="android.permission.INTERNET" />\n    <application', 1)
    MANIFEST.write_text(m, encoding='utf-8')
    print('Manifest: name, icon and round icon set')

def patch_gradle():
    g = GRADLE.read_text(encoding='utf-8')
    g, n1 = re.subn(r'\bversionCode\s*=\s*\d+', 'versionCode = 6', g, count=1)
    g, n2 = re.subn(r'\bversionName\s*=\s*"[^"]*"', 'versionName = "6.0.0"', g, count=1)
    if n1 != 1 or n2 != 1:
        fail('versionCode / versionName not found in app/build.gradle.kts')
    if 'libvlc-all' not in g:
        anchor = re.search(r'implementation\("androidx\.media3:media3-ui:[^\n]*\n', g)
        if anchor:
            g = g[:anchor.end()] + '    implementation("org.videolan.android:libvlc-all:3.5.1")\n' + g[anchor.end():]
        else:
            d = g.find('dependencies {')
            if d < 0:
                fail('dependencies block not found')
            e = g.find('\n', d)
            g = g[:e + 1] + '    implementation("org.videolan.android:libvlc-all:3.5.1")\n' + g[e + 1:]
    if 'abiFilters' not in g:
        d = g.find('defaultConfig {')
        if d >= 0:
            e = g.find('\n', d)
            g = g[:e + 1] + '        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }\n' + g[e + 1:]
    GRADLE.write_text(g, encoding='utf-8')
    print('Gradle: version 6.0.0 + LibVLC 3.5.1')

def verify():
    s = MAIN.read_text(encoding='utf-8')
    m = MANIFEST.read_text(encoding='utf-8')
    g = GRADLE.read_text(encoding='utf-8')
    checks = [
        ('V6 live connect', 'v6SmartConnect' in s),
        ('DVR SD explorer', 'v6Scan(' in s),
        ('VLC video surface', 'VLCVideoLayout(this)' in s),
        ('splash animation', 'V6Anim.splash' in s),
        ('app name', 'android:label="Forthing Dash-Cam"' in m),
        ('round icon', 'android:roundIcon="@mipmap/ic_launcher_round"' in m),
        ('logo resource', (RES / 'drawable-nodpi/forthing_logo_v6.png').exists()),
        ('launcher icons', (RES / 'mipmap-xxxhdpi/ic_launcher.png').exists()),
        ('version 6', 'versionName = "6.0.0"' in g),
        ('LibVLC', 'libvlc-all' in g),
        ('V6Kit.kt', (PKG / 'V6Kit.kt').exists()),
    ]
    ok = True
    for name, passed in checks:
        print(('PASS  ' if passed else 'FAIL  ') + name)
        ok = ok and passed
    if not ok:
        fail('V6 verification failed')

make_icons()
(PKG / 'V6Kit.kt').write_text(V6KIT, encoding='utf-8')
patch_main()
patch_ui()
patch_service()
patch_manifest()
patch_gradle()
verify()
print('Forthing Dash-Cam V6 applied successfully')

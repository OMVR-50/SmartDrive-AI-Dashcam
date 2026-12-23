package com.forthing.dashcam

import android.Manifest
import android.animation.Animator
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private val navItems = mutableListOf<LinearLayout>()
    private var tab = -1
    private val handler = Handler(Looper.getMainLooper())
    private val dateFmt = SimpleDateFormat("dd MMM yyyy  HH:mm", Locale.US)

    // phone camera
    private lateinit var mainPreview: PreviewView
    private lateinit var pipPreview: PreviewView
    private lateinit var cam: PhoneCam
    private var cameraStarted = false
    private var camView: View? = null
    private var recBtn: TextView? = null
    private var recBadge: TextView? = null
    private var recPulse: Animator? = null
    private var badgeBlink: Animator? = null
    private var camStatus: TextView? = null
    private val modeChips = mutableListOf<TextView>()
    private var recStart = 0L

    // dashboard
    private var speedo: SpeedometerView? = null
    private var dashRec: TextView? = null
    private var dashGps: TextView? = null
    private var dashDvr: TextView? = null
    private var dashStorage: TextView? = null
    private var dashRecBtn: TextView? = null
    private var speedKmh = 0f
    private var gpsText = "Searching…"

    // factory DVR
    private var dvrView: View? = null
    private var dvrFrame: FrameLayout? = null
    private var vlcLayout: VLCVideoLayout? = null
    private var player: DvrPlayer? = null
    private var dvrStatus: TextView? = null
    private var dvrOverlay: TextView? = null
    private var liveBadge: TextView? = null
    private var liveBlink: Animator? = null
    private var formatBtn: TextView? = null
    private var logText: TextView? = null
    private val logLines = mutableListOf<String>()
    private var liveGen = 0
    private var dvrLive = false
    private var dvrFormatAllowed = false
    private var fullScreen = false

    // sensors
    private var sensorManager: SensorManager? = null
    private var lastImpact = 0L
    private var locationOn = false

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        startCameraIfAllowed()
        startLocation()
    }

    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (said != null) handleVoice(said.lowercase(Locale.getDefault()))
    }

    private val tick = object : Runnable {
        override fun run() {
            if (cam.recording) {
                val s = (System.currentTimeMillis() - recStart) / 1000
                recBadge?.text = String.format(Locale.US, "● REC %02d:%02d", s / 60, s % 60)
            }
            handler.postDelayed(this, 1000)
        }
    }

    private val locListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            speedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
            gpsText = "Fixed · ±${location.accuracy.toInt()} m"
            speedo?.setSpeed(speedKmh)
            dashGps?.text = gpsText
        }

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {
            gpsText = "GPS off"
            dashGps?.text = gpsText
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        root = FrameLayout(this)
        root.setBackgroundColor(Palette.BG)
        val shell = Ui.column(this)
        shell.addView(buildHeader(), LinearLayout.LayoutParams(MATCH, WRAP))
        content = FrameLayout(this)
        shell.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        shell.addView(buildNav(), LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(shell, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(shell) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        mainPreview = PreviewView(this)
        mainPreview.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        mainPreview.scaleType = PreviewView.ScaleType.FILL_CENTER
        pipPreview = PreviewView(this)
        pipPreview.implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        pipPreview.scaleType = PreviewView.ScaleType.FILL_CENTER
        pipPreview.visibility = View.GONE
        cam = PhoneCam(this, mainPreview, pipPreview) { s -> runOnUiThread { onCamState(s) } }

        sensorManager = getSystemService(SensorManager::class.java)
        showTab(0)
        if (savedInstanceState == null) Anim.splash(root) { askPermissions() } else askPermissions()
        handler.post(tick)
    }

    override fun onResume() {
        super.onResume()
        sensorManager?.let { sm ->
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
    }

    override fun onPause() {
        sensorManager?.unregisterListener(this)
        super.onPause()
    }

    override fun onStop() {
        if (cam.recording) {
            cam.stopRecording()
            refreshRecUi()
        }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        liveGen++
        player?.release()
        cam.release()
        Dvr.unbind(this)
        try { getSystemService(LocationManager::class.java).removeUpdates(locListener) } catch (e: Exception) { }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (fullScreen) {
            toggleFullScreen()
            return
        }
        if (tab != 0) {
            showTab(0)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ------------------------------------------------------------------ permissions / sensors

    private fun hasPerm(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

    private fun askPermissions() {
        val need = listOf(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION
        ).filter { !hasPerm(it) }
        if (need.isEmpty()) {
            startCameraIfAllowed()
            startLocation()
        } else {
            permLauncher.launch(need.toTypedArray())
        }
    }

    private fun startCameraIfAllowed() {
        if (!hasPerm(Manifest.permission.CAMERA)) {
            camStatus?.text = "Camera permission is needed for phone recording"
            return
        }
        if (!cameraStarted) {
            cameraStarted = true
            cam.start(Prefs.mode(this))
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (locationOn || !hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) return
        try {
            val lm = getSystemService(LocationManager::class.java)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
            locationOn = true
        } catch (e: Exception) {
            gpsText = "GPS unavailable"
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!cam.recording) return
        val x = event.values[0]
        val y = event.values[1]
        val z = event.values[2]
        val g = sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH
        val now = System.currentTimeMillis()
        if (g > Prefs.impactG(this) && now - lastImpact > 5000) {
            lastImpact = now
            if (cam.markImpact()) {
                Anim.flash(root, Palette.RED)
                toast("Impact detected – this clip is protected 🔒")
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ------------------------------------------------------------------ shell

    private fun buildHeader(): View {
        val h = Ui.row(this)
        h.setPadding(dp(14), dp(10), dp(12), dp(8))
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.forthing_logo)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        h.addView(logo, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) })
        Anim.badgeSpin(logo)
        val titles = Ui.column(this)
        val t = Ui.text(this, "FORTHING DASH-CAM", 17f, Palette.TEXT, true)
        t.letterSpacing = 0.08f
        titles.addView(t)
        titles.addView(Ui.text(this, "v${BuildConfig.VERSION_NAME} · by Omar Montaser Omara", 11f, Palette.MUTED))
        h.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        val mic = Ui.text(this, "🎤", 19f, Color.WHITE)
        mic.gravity = Gravity.CENTER
        mic.background = Ui.bg(this, Palette.RED, 23)
        mic.setOnClickListener { v ->
            Anim.press(v)
            startVoice()
        }
        h.addView(mic, LinearLayout.LayoutParams(dp(46), dp(46)))
        Anim.pulse(mic)
        return h
    }

    private val tabs = listOf("🚗" to "Drive", "📷" to "Camera", "📡" to "DVR", "🎞" to "Clips", "⚙" to "Settings")

    private fun buildNav(): View {
        val bar = Ui.row(this)
        bar.setPadding(dp(6), dp(6), dp(6), dp(8))
        bar.background = Ui.bg(this, Palette.SURFACE, 0, Palette.STROKE)
        tabs.forEachIndexed { i, pair ->
            val item = Ui.column(this)
            item.gravity = Gravity.CENTER
            item.setPadding(0, dp(6), 0, dp(6))
            item.setOnClickListener { showTab(i) }
            val icon = Ui.text(this, pair.first, 19f, Palette.TEXT)
            icon.gravity = Gravity.CENTER
            val label = Ui.text(this, pair.second, 10f, Palette.MUTED)
            label.gravity = Gravity.CENTER
            item.addView(icon)
            item.addView(label)
            bar.addView(item, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            })
            navItems.add(item)
        }
        return bar
    }

    private fun showTab(i: Int) {
        if (i == tab) return
        if (tab == 2 && i != 2) stopLive()
        tab = i
        navItems.forEachIndexed { idx, item ->
            val sel = idx == i
            item.background = if (sel) Ui.bg(this, Palette.RED, 14) else null
            (item.getChildAt(1) as TextView).setTextColor(if (sel) Color.WHITE else Palette.MUTED)
            if (sel) Anim.pop(item)
        }
        val v = when (i) {
            0 -> buildDashboard()
            1 -> cameraView()
            2 -> dvrViewGet()
            3 -> buildClips()
            else -> buildSettings()
        }
        content.removeAllViews()
        (v.parent as? ViewGroup)?.removeView(v)
        content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        Anim.enter(v)
        v.findViewWithTag<ViewGroup>("stagger")?.let { Anim.stagger(it) }
    }

    private fun refreshTab() {
        val t = tab
        tab = -1
        showTab(t)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun section(parent: LinearLayout, title: String) {
        val t = Ui.text(this, title, 16f, Palette.RED_LIGHT, true)
        parent.addView(t, Ui.lp(this, 0, 6))
    }

    // ------------------------------------------------------------------ dashboard (opening screen)

    private fun buildDashboard(): View {
        val list = Ui.column(this)
        list.setPadding(dp(14), dp(6), dp(14), dp(20))
        list.tag = "stagger"

        val hero = FrameLayout(this)
        hero.background = Ui.bg(this, Palette.SURFACE, 26, Palette.STROKE)
        hero.clipToOutline = true
        hero.addView(RoadView(this), FrameLayout.LayoutParams(MATCH, dp(96), Gravity.BOTTOM))
        val sp = SpeedometerView(this)
        speedo = sp
        hero.addView(sp, FrameLayout.LayoutParams(MATCH, dp(240), Gravity.TOP))
        val badge = Ui.text(this, "FORTHING", 11f, Palette.RED_LIGHT, true)
        badge.letterSpacing = 0.3f
        hero.addView(badge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
        list.addView(hero, LinearLayout.LayoutParams(MATCH, dp(320)).apply { bottomMargin = dp(12) })
        sp.setSpeed(speedKmh, false)
        sp.startupSweep()

        val r1 = Ui.row(this)
        val r2 = Ui.row(this)
        dashRec = statusTile(r1, "PHONE CAM", if (cam.recording) "● Recording" else "Standby · ${modeName(cam.mode)}")
        dashGps = statusTile(r1, "GPS", gpsText)
        dashDvr = statusTile(r2, "FACTORY DVR", if (dvrLive) "Live ✓" else "Not connected")
        dashStorage = statusTile(r2, "STORAGE", Storage.summary(this))
        list.addView(r1, Ui.lp(this, 0, 8))
        list.addView(r2, Ui.lp(this, 0, 12))

        val a1 = Ui.row(this)
        val rb = Ui.button(this, if (cam.recording) "■ STOP REC" else "● START REC") { toggleRecord() }
        dashRecBtn = rb
        a1.addView(rb, Ui.weight(this))
        a1.addView(Ui.button(this, "📡 LIVE DVR", Palette.SURFACE2, Palette.RED_LIGHT) {
            showTab(2)
            smartConnect()
        }, Ui.weight(this))
        list.addView(a1, Ui.lp(this, 0, 8))

        val a2 = Ui.row(this)
        a2.addView(Ui.button(this, "🤳 Selfie", Palette.SURFACE2, Palette.TEXT) {
            setMode(CamMode.SELFIE)
            showTab(1)
        }, Ui.weight(this))
        a2.addView(Ui.button(this, "⧉ Dual", Palette.SURFACE2, Palette.TEXT) {
            setMode(CamMode.DUAL)
            showTab(1)
        }, Ui.weight(this))
        a2.addView(Ui.button(this, "🎤 Voice", Palette.SURFACE2, Palette.TEXT) { startVoice() }, Ui.weight(this))
        list.addView(a2, Ui.lp(this, 0, 8))

        val credit = Ui.text(this, "Forthing Dash-Cam ${BuildConfig.VERSION_NAME} · Developed by Omar Montaser Omara", 11f, Palette.MUTED)
        credit.gravity = Gravity.CENTER
        list.addView(credit, Ui.lp(this, 10, 0))
        return Ui.scroll(this, list)
    }

    private fun statusTile(parent: LinearLayout, title: String, value: String): TextView {
        val c = Ui.card(this, 12)
        val t = Ui.text(this, title, 10f, Palette.RED_LIGHT, true)
        t.letterSpacing = 0.12f
        c.addView(t)
        val v = Ui.text(this, value, 14f, Palette.TEXT, true)
        c.addView(v)
        parent.addView(c, Ui.weight(this))
        return v
    }

    private fun modeName(m: CamMode) = when (m) {
        CamMode.REAR -> "Rear"
        CamMode.SELFIE -> "Selfie"
        CamMode.DUAL -> "Dual"
    }

    // ------------------------------------------------------------------ phone camera

    private fun cameraView(): View {
        camView?.let { return it }
        val col = Ui.column(this)
        col.setPadding(dp(12), dp(4), dp(12), dp(10))
        val frame = FrameLayout(this)
        frame.background = Ui.bg(this, Color.BLACK, 22, Palette.STROKE)
        frame.clipToOutline = true
        frame.addView(mainPreview, FrameLayout.LayoutParams(MATCH, MATCH))
        pipPreview.background = Ui.bg(this, Color.BLACK, 14, Palette.RED)
        frame.addView(pipPreview, FrameLayout.LayoutParams(dp(112), dp(150), Gravity.TOP or Gravity.END).apply {
            setMargins(dp(10), dp(10), dp(10), dp(10))
        })
        val badge = Ui.text(this, "● REC 00:00", 13f, Color.WHITE, true)
        badge.background = Ui.bg(this, Palette.RED, 12)
        badge.setPadding(dp(10), dp(4), dp(10), dp(4))
        badge.visibility = View.GONE
        recBadge = badge
        frame.addView(badge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(12), dp(12), 0, 0)
        })
        col.addView(frame, LinearLayout.LayoutParams(MATCH, 0, 1f))

        val chips = Ui.row(this)
        modeChips.clear()
        listOf(CamMode.REAR to "Rear", CamMode.SELFIE to "Selfie", CamMode.DUAL to "Dual").forEach { pair ->
            val chip = Ui.text(this, pair.second, 14f, Palette.TEXT, true)
            chip.gravity = Gravity.CENTER
            chip.setPadding(0, dp(10), 0, dp(10))
            chip.tag = pair.first
            chip.setOnClickListener { v ->
                Anim.press(v)
                setMode(pair.first)
            }
            chips.addView(chip, Ui.weight(this))
            modeChips.add(chip)
        }
        col.addView(chips, Ui.lp(this, 10, 6))
        val status = Ui.text(this, if (hasPerm(Manifest.permission.CAMERA)) "Starting camera…" else "Camera permission needed", 12f, Palette.MUTED)
        status.gravity = Gravity.CENTER
        camStatus = status
        col.addView(status, Ui.lp(this, 0, 6))
        val rb = Ui.button(this, "● START RECORDING") { toggleRecord() }
        recBtn = rb
        col.addView(rb, Ui.lp(this, 0, 2))
        camView = col
        refreshModeChips()
        refreshRecUi()
        return col
    }

    private fun setMode(m: CamMode) {
        Prefs.setMode(this, m)
        if (!hasPerm(Manifest.permission.CAMERA)) {
            askPermissions()
            return
        }
        cameraStarted = true
        cam.start(m)
        refreshModeChips()
    }

    private fun refreshModeChips() {
        for (chip in modeChips) {
            val sel = chip.tag == cam.mode
            chip.background = Ui.bg(this, if (sel) Palette.RED else Palette.SURFACE2, 12, if (sel) 0 else Palette.STROKE)
            chip.setTextColor(if (sel) Color.WHITE else Palette.MUTED)
        }
    }

    private fun onCamState(s: String) {
        if (s != "REC") camStatus?.text = s
        if (s.startsWith("This phone cannot")) toast(s)
        refreshModeChips()
        refreshRecUi()
    }

    private fun toggleRecord() {
        if (!hasPerm(Manifest.permission.CAMERA)) {
            askPermissions()
            return
        }
        if (!cameraStarted) {
            cameraStarted = true
            cam.start(Prefs.mode(this))
        }
        if (cam.recording) {
            cam.stopRecording()
        } else {
            recStart = System.currentTimeMillis()
            cam.startRecording()
            toast("Recording ${modeName(cam.mode)} camera")
        }
        refreshRecUi()
    }

    private fun refreshRecUi() {
        val rec = cam.recording
        if (rec) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (recStart == 0L) recStart = System.currentTimeMillis()
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            recStart = 0L
        }
        recBtn?.let { b ->
            b.text = if (rec) "■ STOP RECORDING" else "● START RECORDING"
            recPulse?.cancel()
            b.scaleX = 1f
            b.scaleY = 1f
            if (rec) recPulse = Anim.pulse(b)
        }
        recBadge?.let { b ->
            b.visibility = if (rec) View.VISIBLE else View.GONE
            badgeBlink?.cancel()
            b.alpha = 1f
            if (rec) badgeBlink = Anim.blink(b)
        }
        dashRecBtn?.text = if (rec) "■ STOP REC" else "● START REC"
        dashRec?.text = if (rec) "● Recording" else "Standby · ${modeName(cam.mode)}"
        dashStorage?.text = Storage.summary(this)
    }

    // ------------------------------------------------------------------ factory DVR

    private fun dvrViewGet(): View {
        dvrView?.let { return it }
        val list = Ui.column(this)
        list.setPadding(dp(14), dp(4), dp(14), dp(24))
        list.tag = "stagger"
        list.addView(RoadView(this), LinearLayout.LayoutParams(MATCH, dp(64)).apply { bottomMargin = dp(8) })
        list.addView(Ui.text(this, "Forthing Factory DVR", 20f, Palette.TEXT, true))
        list.addView(Ui.text(this, "Wi-Fi ${Dvr.SSID} · ${Dvr.IP} · RTSP 554", 11f, Palette.MUTED), Ui.lp(this, 0, 10))

        val frame = FrameLayout(this)
        frame.background = Ui.bg(this, Color.BLACK, 20, Palette.STROKE)
        frame.clipToOutline = true
        val vlc = VLCVideoLayout(this)
        vlcLayout = vlc
        frame.addView(vlc, FrameLayout.LayoutParams(MATCH, MATCH))
        val scanLine = View(this)
        scanLine.setBackgroundColor(Color.argb(170, 225, 6, 0))
        frame.addView(scanLine, FrameLayout.LayoutParams(MATCH, dp(2)))
        Anim.scan(scanLine, dp(218).toFloat())
        val overlay = Ui.text(this, "Tap ▶ SMART LIVE to watch the car camera", 13f, Palette.TEXT)
        overlay.gravity = Gravity.CENTER
        dvrOverlay = overlay
        frame.addView(overlay, FrameLayout.LayoutParams(MATCH, MATCH))
        val live = Ui.text(this, "● LIVE", 12f, Color.WHITE, true)
        live.background = Ui.bg(this, Palette.RED, 10)
        live.setPadding(dp(8), dp(3), dp(8), dp(3))
        live.visibility = View.GONE
        liveBadge = live
        frame.addView(live, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(10), dp(10), 0, 0)
        })
        dvrFrame = frame
        list.addView(frame, LinearLayout.LayoutParams(MATCH, dp(220)).apply { bottomMargin = dp(8) })

        val st = Ui.text(this, "Not connected", 12f, Palette.MUTED)
        dvrStatus = st
        list.addView(st, Ui.lp(this, 0, 8))

        val r = Ui.row(this)
        r.addView(Ui.button(this, "▶ SMART LIVE") { smartConnect() }, Ui.weight(this))
        r.addView(Ui.button(this, "■ STOP", Palette.SURFACE2, Palette.TEXT) {
            stopLive()
            setDvrStatus("Stopped")
        }, Ui.weight(this))
        list.addView(r, Ui.lp(this, 0, 8))
        val r2 = Ui.row(this)
        r2.addView(Ui.button(this, "⛶ Full screen", Palette.SURFACE2, Palette.TEXT) { toggleFullScreen() }, Ui.weight(this))
        r2.addView(Ui.button(this, "🩺 DVR check", Palette.SURFACE2, Palette.TEXT) { runDiagnostics() }, Ui.weight(this))
        list.addView(r2, Ui.lp(this, 0, 10))

        val sd = Ui.card(this)
        section(sd, "💾 DVR SD card")
        sd.addView(Ui.text(this, "Browse and download recordings saved on the car DVR. Erasing stays locked until the DVR confirms it accepts the command.", 12f, Palette.MUTED))
        val sdStatus = Ui.text(this, "", 12f, Palette.TEXT)
        val sdList = Ui.column(this)
        sd.addView(Ui.button(this, "🔍 Scan DVR recordings", Palette.SURFACE2, Palette.RED_LIGHT) { scanSd(sdStatus, sdList) }, Ui.lp(this, 10, 8))
        sd.addView(sdStatus, Ui.lp(this, 0, 6))
        sd.addView(sdList)
        val fmt = Ui.button(this, "🔒 ERASE DVR SD CARD", Palette.SURFACE2, Palette.MUTED) { confirmFormat(sdStatus) }
        formatBtn = fmt
        sd.addView(fmt, Ui.lp(this, 8, 0))
        list.addView(sd, Ui.lp(this, 4, 10))

        val logCard = Ui.card(this)
        section(logCard, "Connection log")
        val lt = Ui.text(this, "—", 11f, Palette.MUTED)
        lt.typeface = Typeface.MONOSPACE
        logText = lt
        logCard.addView(lt)
        logCard.addView(Ui.button(this, "⇪ Share log", Palette.SURFACE2, Palette.TEXT) { shareLog() }, Ui.lp(this, 10, 0))
        list.addView(logCard, Ui.lp(this, 0, 10))

        val sv = Ui.scroll(this, list)
        dvrView = sv
        return sv
    }

    private fun setDvrStatus(s: String) {
        dvrStatus?.text = s
    }

    private fun log(s: String) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "  " + s
        logLines.add(line)
        while (logLines.size > 120) logLines.removeAt(0)
        logText?.text = logLines.takeLast(25).joinToString("\n")
    }

    private fun shareLog() {
        val text = "Forthing Dash-Cam ${BuildConfig.VERSION_NAME}\nDVR ${Dvr.SSID} HW ${Dvr.HW} SW ${Dvr.SW}\n\n" + logLines.joinToString("\n")
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(i, "Share DVR log"))
    }

    private fun smartConnect() {
        if (dvrView == null) dvrViewGet()
        val gen = ++liveGen
        player?.release()
        dvrLive = false
        liveBadge?.visibility = View.GONE
        dvrOverlay?.visibility = View.VISIBLE
        dvrOverlay?.text = "Connecting to ${Dvr.SSID}…"
        setDvrStatus("Connecting to DVR Wi-Fi…")
        log("Smart Live started")
        Dvr.bindWifi(this) { ok ->
            if (gen != liveGen) return@bindWifi
            log(if (ok) "Using DVR Wi-Fi network" else "Could not confirm DVR Wi-Fi – check the phone is connected to ${Dvr.SSID}")
            tryAttempt(gen, buildAttempts(), 0)
        }
    }

    private fun buildAttempts(): List<Pair<String, Boolean>> {
        val list = mutableListOf<Pair<String, Boolean>>()
        val saved = Prefs.livePath(this)
        if (saved != null) list.add(saved to Prefs.liveTcp(this))
        for (p in listOf("/live", "/", "/ch0", "/stream")) {
            for (tcp in listOf(false, true)) {
                val a = p to tcp
                if (!list.contains(a)) list.add(a)
            }
        }
        return list
    }

    private fun tryAttempt(gen: Int, attempts: List<Pair<String, Boolean>>, idx: Int) {
        if (gen != liveGen) return
        if (idx >= attempts.size) {
            setDvrStatus("No video. Connect the phone to ${Dvr.SSID}, turn mobile data off, then tap SMART LIVE again.")
            dvrOverlay?.text = "No video received"
            log("All attempts failed – tap Share log")
            return
        }
        val path = attempts[idx].first
        val tcp = attempts[idx].second
        val url = "rtsp://${Dvr.IP}:554$path"
        val label = "${idx + 1}/${attempts.size}  $url  (${if (tcp) "TCP" else "UDP"})"
        setDvrStatus("Trying $label")
        dvrOverlay?.text = "Opening stream ${idx + 1} of ${attempts.size}…"
        log("Trying $label")
        val layout = vlcLayout ?: return
        val p = player ?: DvrPlayer(this, layout).also { player = it }
        var done = false
        val timeout = Runnable {
            if (!done && gen == liveGen) {
                done = true
                log("   no picture within 8 s")
                p.release()
                tryAttempt(gen, attempts, idx + 1)
            }
        }
        handler.postDelayed(timeout, 8000)
        try {
            p.play(url, tcp,
                onVideo = {
                    runOnUiThread {
                        if (!done && gen == liveGen) {
                            done = true
                            handler.removeCallbacks(timeout)
                            onLive(path, tcp)
                        }
                    }
                },
                onError = { msg ->
                    runOnUiThread {
                        if (gen != liveGen) return@runOnUiThread
                        if (!done) {
                            done = true
                            handler.removeCallbacks(timeout)
                            log("   $msg")
                            p.release()
                            handler.postDelayed({ tryAttempt(gen, attempts, idx + 1) }, 300)
                        } else if (dvrLive) {
                            dvrLive = false
                            liveBadge?.visibility = View.GONE
                            setDvrStatus("Stream stopped – tap SMART LIVE to reconnect")
                            log("Stream stopped: $msg")
                        }
                    }
                })
        } catch (e: Throwable) {
            done = true
            handler.removeCallbacks(timeout)
            log("   player failed: ${e.message}")
            tryAttempt(gen, attempts, idx + 1)
        }
    }

    private fun onLive(path: String, tcp: Boolean) {
        Prefs.saveLive(this, path, tcp)
        dvrLive = true
        dvrOverlay?.visibility = View.GONE
        liveBadge?.let { b ->
            b.visibility = View.VISIBLE
            liveBlink?.cancel()
            liveBlink = Anim.blink(b)
            Anim.pop(b)
        }
        setDvrStatus("Live ✓  rtsp://${Dvr.IP}:554$path (${if (tcp) "TCP" else "UDP"}) – saved for next time")
        log("LIVE OK on $path")
        dashDvr?.text = "Live ✓"
        toast("Factory DVR live view connected")
    }

    private fun stopLive() {
        liveGen++
        player?.release()
        dvrLive = false
        liveBlink?.cancel()
        liveBadge?.visibility = View.GONE
        dvrOverlay?.visibility = View.VISIBLE
        dvrOverlay?.text = "Tap ▶ SMART LIVE to watch the car camera"
        dashDvr?.text = "Not connected"
        if (fullScreen) toggleFullScreen()
    }

    private fun toggleFullScreen() {
        val frame = dvrFrame ?: return
        fullScreen = !fullScreen
        if (fullScreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            frame.post {
                frame.layoutParams = frame.layoutParams.apply { height = content.height - dp(8) }
                (dvrView as? ViewGroup)?.scrollTo(0, frame.top)
            }
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            frame.layoutParams = frame.layoutParams.apply { height = dp(220) }
        }
    }

    private fun runDiagnostics() {
        log("— DVR check —")
        setDvrStatus("Checking DVR…")
        Dvr.bindWifi(this) { ok ->
            log(if (ok) "DVR Wi-Fi bound" else "DVR Wi-Fi not confirmed")
            thread {
                val lines = Dvr.diagnose()
                runOnUiThread {
                    lines.forEach { log(it) }
                    setDvrStatus("DVR check finished – see log below")
                }
            }
        }
    }

    private fun scanSd(status: TextView, box: LinearLayout) {
        status.text = "Scanning the DVR…"
        box.removeAllViews()
        Dvr.bindWifi(this) { _ ->
            thread {
                val res = Dvr.scan { m -> runOnUiThread { log(m) } }
                runOnUiThread {
                    dvrFormatAllowed = res.formatSupported
                    formatBtn?.let { b ->
                        b.text = if (res.formatSupported) "⚠ ERASE DVR SD CARD" else "🔒 ERASE DVR SD CARD"
                        b.setTextColor(if (res.formatSupported) Palette.RED_LIGHT else Palette.MUTED)
                    }
                    if (res.files.isEmpty()) {
                        status.text = "No recordings listed. ${res.note}"
                    } else {
                        status.text = "${res.files.size} recordings on the DVR (${res.source})"
                        res.files.take(200).forEach { f -> box.addView(sdRow(f, status), Ui.lp(this, 0, 6)) }
                        Anim.stagger(box)
                    }
                }
            }
        }
    }

    private fun sdRow(f: DvrFile, status: TextView): View {
        val r = Ui.row(this)
        r.background = Ui.bg(this, Palette.SURFACE2, 12, Palette.STROKE)
        r.setPadding(dp(10), dp(8), dp(8), dp(8))
        val info = Ui.column(this)
        info.addView(Ui.text(this, f.name, 13f, Palette.TEXT, true))
        info.addView(Ui.text(this, if (f.size > 0) fmtSize(f.size) else "size unknown", 11f, Palette.MUTED))
        r.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
        r.addView(Ui.button(this, "⬇", Palette.RED) {
            val dest = File(Storage.dir(this), "DVR_" + f.name)
            status.text = "Downloading ${f.name}…"
            thread {
                val ok = Dvr.download(f, dest) { pct -> runOnUiThread { status.text = "Downloading ${f.name}  $pct%" } }
                runOnUiThread {
                    status.text = if (ok) "Saved to phone: ${dest.name} (Clips tab)" else "Download failed for ${f.name}"
                    log(status.text.toString())
                }
            }
        }, LinearLayout.LayoutParams(dp(52), WRAP))
        return r
    }

    private fun confirmFormat(status: TextView) {
        if (!dvrFormatAllowed) {
            AlertDialog.Builder(this)
                .setTitle("Erase is locked")
                .setMessage("The DVR has not confirmed that it accepts the erase command over Wi-Fi. Tap 'Scan DVR recordings' first while connected to ${Dvr.SSID}. If it stays locked, format the card from the car screen / DVR menu.")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Erase the DVR SD card?")
            .setMessage("This permanently deletes ALL recordings on the car DVR, including emergency / protected clips. It cannot be undone.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> confirmFormat2(status) }
            .show()
    }

    private fun confirmFormat2(status: TextView) {
        val input = EditText(this)
        input.hint = "Type FORMAT"
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        AlertDialog.Builder(this)
            .setTitle("Final confirmation")
            .setMessage("Type FORMAT to erase the DVR SD card.")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Erase") { _, _ ->
                if (input.text.toString().trim().uppercase(Locale.US) != "FORMAT") {
                    toast("Not confirmed – nothing was erased")
                } else {
                    stopLive()
                    status.text = "Erasing… keep the car switched on"
                    log("Format requested")
                    thread {
                        val r = Dvr.format()
                        runOnUiThread {
                            status.text = r
                            log("Format result: $r")
                        }
                    }
                }
            }
            .show()
    }

    // ------------------------------------------------------------------ clips

    private fun buildClips(): View {
        val list = Ui.column(this)
        list.setPadding(dp(14), dp(6), dp(14), dp(20))
        list.tag = "stagger"
        list.addView(Ui.text(this, "Phone recordings", 20f, Palette.TEXT, true))
        list.addView(Ui.text(this, Storage.summary(this) + " · 🔒 = protected by impact", 11f, Palette.MUTED), Ui.lp(this, 0, 12))
        val files = Storage.list(this)
        if (files.isEmpty()) {
            val c = Ui.card(this)
            c.addView(Ui.text(this, "No clips yet. Start recording from the Drive or Camera tab, or download clips from the DVR tab.", 13f, Palette.MUTED))
            list.addView(c)
        }
        files.take(150).forEach { f -> list.addView(clipRow(f), Ui.lp(this, 0, 8)) }
        return Ui.scroll(this, list)
    }

    private fun clipRow(f: File): View {
        val c = Ui.card(this, 12)
        val locked = f.name.startsWith("LOCKED_")
        c.addView(Ui.text(this, (if (locked) "🔒 " else "🎬 ") + f.name, 13f, Palette.TEXT, true))
        c.addView(Ui.text(this, fmtSize(f.length()) + " · " + dateFmt.format(Date(f.lastModified())), 11f, Palette.MUTED))
        val r = Ui.row(this)
        r.addView(Ui.button(this, "▶ Play", Palette.SURFACE2, Palette.TEXT) { openFile(f, false) }, Ui.weight(this, 3))
        r.addView(Ui.button(this, "Share", Palette.SURFACE2, Palette.TEXT) { openFile(f, true) }, Ui.weight(this, 3))
        r.addView(Ui.button(this, if (locked) "Unlock" else "Delete", Palette.SURFACE2, Palette.RED_LIGHT) {
            if (locked) {
                Storage.unlock(f)
                refreshTab()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("Delete clip?")
                    .setMessage(f.name)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        f.delete()
                        refreshTab()
                    }
                    .show()
            }
        }, Ui.weight(this, 3))
        c.addView(r, Ui.lp(this, 8, 0))
        return c
    }

    private fun openFile(f: File, share: Boolean) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
            val i = if (share) {
                Intent(Intent.ACTION_SEND).apply {
                    type = "video/mp4"
                    putExtra(Intent.EXTRA_STREAM, uri)
                }
            } else {
                Intent(Intent.ACTION_VIEW).apply { setDataAndType(uri, "video/mp4") }
            }
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(i, if (share) "Share clip" else "Play clip"))
        } catch (e: Exception) {
            toast("Cannot open: ${e.message}")
        }
    }

    // ------------------------------------------------------------------ settings

    private fun buildSettings(): View {
        val list = Ui.column(this)
        list.setPadding(dp(14), dp(6), dp(14), dp(24))
        list.tag = "stagger"

        val about = Ui.card(this, 18)
        about.gravity = Gravity.CENTER_HORIZONTAL
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.forthing_logo)
        about.addView(logo, LinearLayout.LayoutParams(dp(88), dp(88)))
        Anim.badgeSpin(logo)
        val name = Ui.text(this, "Forthing Dash-Cam", 21f, Palette.TEXT, true)
        name.gravity = Gravity.CENTER
        about.addView(name)
        val ver = Ui.text(this, "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", 13f, Palette.RED_LIGHT, true)
        ver.gravity = Gravity.CENTER
        about.addView(ver)
        val dev = Ui.text(this, "Developed by Omar Montaser Omara", 14f, Palette.TEXT)
        dev.gravity = Gravity.CENTER
        about.addView(dev, Ui.lp(this, 6, 0))
        list.addView(about, Ui.lp(this, 0, 12))

        val rc = Ui.card(this)
        section(rc, "Phone recording")
        rc.addView(Ui.text(this, "Default camera", 12f, Palette.MUTED))
        val modes = listOf(CamMode.REAR, CamMode.SELFIE, CamMode.DUAL)
        rc.addView(choiceRow(listOf("Rear", "Selfie", "Dual"), modes.indexOf(Prefs.mode(this))) { i -> setMode(modes[i]) }, Ui.lp(this, 4, 10))
        rc.addView(Ui.text(this, "Loop segment length", 12f, Palette.MUTED))
        val segs = listOf(1, 3, 5)
        rc.addView(choiceRow(listOf("1 min", "3 min", "5 min"), segs.indexOf(Prefs.segment(this))) { i -> Prefs.setSegment(this, segs[i]) }, Ui.lp(this, 4, 10))
        rc.addView(Ui.text(this, "Storage limit (oldest unprotected clips are replaced)", 12f, Palette.MUTED))
        val lims = listOf(2, 5, 10, 20)
        rc.addView(choiceRow(listOf("2 GB", "5 GB", "10 GB", "20 GB"), lims.indexOf(Prefs.limitGb(this))) { i -> Prefs.setLimitGb(this, lims[i]) }, Ui.lp(this, 4, 10))
        rc.addView(Ui.text(this, "Impact protection sensitivity", 12f, Palette.MUTED))
        rc.addView(choiceRow(listOf("Low", "Medium", "High"), Prefs.sensitivity(this)) { i -> Prefs.setSensitivity(this, i) }, Ui.lp(this, 4, 10))
        rc.addView(Ui.text(this, "Record sound", 12f, Palette.MUTED))
        rc.addView(choiceRow(listOf("On", "Off"), if (Prefs.audio(this)) 0 else 1) { i -> Prefs.setAudio(this, i == 0) }, Ui.lp(this, 4, 0))
        list.addView(rc, Ui.lp(this, 0, 12))

        val dc = Ui.card(this)
        section(dc, "Factory DVR")
        val saved = Prefs.livePath(this)
        val info = "Wi-Fi: ${Dvr.SSID}\nAddress: ${Dvr.IP}\nHW: ${Dvr.HW}\nSW: ${Dvr.SW}\nLive stream: " +
            (if (saved != null) "rtsp://${Dvr.IP}:554$saved (${if (Prefs.liveTcp(this)) "TCP" else "UDP"})" else "auto-detect")
        dc.addView(Ui.text(this, info, 12f, Palette.TEXT))
        dc.addView(Ui.button(this, "Reset saved live stream", Palette.SURFACE2, Palette.TEXT) {
            Prefs.clearLive(this)
            toast("Live stream will be auto-detected again")
            refreshTab()
        }, Ui.lp(this, 10, 0))
        list.addView(dc, Ui.lp(this, 0, 12))

        val vc = Ui.card(this)
        section(vc, "🎤 Voice commands")
        vc.addView(Ui.text(this,
            "Tap the red mic, then say:\n• \"Start recording\" / \"Stop recording\"\n• \"Rear camera\" / \"Selfie\" / \"Dual camera\"\n• \"Live DVR\" / \"Car camera\"\n• \"Dashboard\" / \"Clips\" / \"Settings\"\nArabic also works: سجل، وقف، سيلفي، خلفي، الكاميرا، الرئيسية",
            12f, Palette.TEXT))
        list.addView(vc, Ui.lp(this, 0, 12))
        return Ui.scroll(this, list)
    }

    private fun choiceRow(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = Ui.row(this)
        val chips = mutableListOf<TextView>()
        options.forEachIndexed { i, label ->
            val chip = Ui.text(this, label, 13f, Palette.TEXT, true)
            chip.gravity = Gravity.CENTER
            chip.setPadding(0, dp(9), 0, dp(9))
            chip.setOnClickListener { v ->
                Anim.press(v)
                chips.forEachIndexed { j, c -> styleChip(c, j == i) }
                onPick(i)
            }
            chips.add(chip)
            row.addView(chip, Ui.weight(this, 3))
            styleChip(chip, i == selected)
        }
        return row
    }

    private fun styleChip(c: TextView, sel: Boolean) {
        c.background = Ui.bg(this, if (sel) Palette.RED else Palette.SURFACE2, 12, if (sel) 0 else Palette.STROKE)
        c.setTextColor(if (sel) Color.WHITE else Palette.MUTED)
    }

    // ------------------------------------------------------------------ voice

    private fun startVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a Forthing Dash-Cam command")
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        try {
            voiceLauncher.launch(i)
        } catch (e: Exception) {
            toast("Voice recognition is not available on this phone")
        }
    }

    private fun has(s: String, vararg words: String) = words.any { s.contains(it) }

    private fun handleVoice(s: String) {
        toast("🎤 \"$s\"")
        when {
            has(s, "stop", "وقف", "اوقف", "إيقاف") -> {
                if (cam.recording) toggleRecord() else stopLive()
            }
            has(s, "start", "record", "سجل", "تسجيل", "ابدأ") -> {
                if (!cam.recording) toggleRecord()
            }
            has(s, "selfie", "front", "سيلفي", "امامي", "أمامي") -> {
                setMode(CamMode.SELFIE)
                showTab(1)
            }
            has(s, "dual", "both", "مزدوج", "الاثنين") -> {
                setMode(CamMode.DUAL)
                showTab(1)
            }
            has(s, "rear", "back", "خلفي", "الخلفية") -> {
                setMode(CamMode.REAR)
                showTab(1)
            }
            has(s, "dvr", "live", "car camera", "كاميرا العربية", "كاميرا السيارة", "مباشر", "الكاميرا") -> {
                showTab(2)
                smartConnect()
            }
            has(s, "clip", "video", "فيديو", "الفيديوهات", "تسجيلات") -> showTab(3)
            has(s, "setting", "اعدادات", "الإعدادات") -> showTab(4)
            has(s, "dashboard", "home", "الرئيسية", "العداد") -> showTab(0)
            else -> toast("Command not recognised – try \"start recording\" or \"live DVR\"")
        }
    }
}

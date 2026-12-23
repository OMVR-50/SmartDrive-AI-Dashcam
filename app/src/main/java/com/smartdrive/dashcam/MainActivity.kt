package com.smartdrive.dashcam

import android.Manifest
import android.app.AlertDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var settings: AppSettings
    private lateinit var ui: Ui
    private val handler = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val thumbs = Executors.newSingleThreadExecutor()
    private val thumbCache = LruCache<String, Bitmap>(48)
    private val durationCache = HashMap<String, Long>()

    private var service: DashcamService? = null
    private var bound = false
    private var tab = 0
    private var autoStarted = false
    private var startAfterPermission = false
    private var lastState: DashState? = null

    private lateinit var content: FrameLayout
    private val navButtons = mutableListOf<TextView>()
    private lateinit var recChip: TextView
    private lateinit var gpsChip: TextView
    private lateinit var batteryChip: TextView

    // Drive tab views
    private var previewView: PreviewView? = null
    private var ovRec: TextView? = null
    private var ovTime: TextView? = null
    private var ovSpeed: TextView? = null
    private var speedValue: TextView? = null
    private var speedUnit: TextView? = null
    private var gpsDetail: TextView? = null
    private var tripValue: TextView? = null
    private var tripSub: TextView? = null
    private var timeValue: TextView? = null
    private var timeSub: TextView? = null
    private var storageValue: TextView? = null
    private var storageSub: TextView? = null
    private var storageBar: ProgressBar? = null
    private var clipsValue: TextView? = null
    private var clipsSub: TextView? = null
    private var recButton: TextView? = null
    private var statusLine: TextView? = null

    // Clips tab
    private var clipsProtectedOnly = false
    private var clipLimit = 30

    // Wi-Fi tab
    private var player: ExoPlayer? = null
    private var wifiPlayerView: PlayerView? = null
    private var wifiStatus: TextView? = null
    private var processBound = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onPermissionsResult() }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = (binder as? DashcamService.LocalBinder)?.service ?: return
            service = s
            s.setTargetRotation(displayRotation())
            s.onClientReady()
            s.listener = { state -> render(state) }
            if (tab == 0) attachPreview()
            if (settings.autoStart && !autoStarted && !s.isRecording()) {
                autoStarted = true
                startRecording()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
        }
    }

    private val statsLoop = object : Runnable {
        override fun run() {
            refreshStats()
            handler.postDelayed(this, 3000L)
        }
    }

    private fun t(en: String, ar: String) = settings.t(en, ar)
    private fun granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ================= Lifecycle =================
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = AppSettings(this)
        ui = Ui(this)
        tab = savedInstanceState?.getInt("tab") ?: 0
        autoStarted = savedInstanceState?.getBoolean("auto") ?: false
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applyScreenOn()
        buildShell()
        requestCorePermissions()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
        outState.putBoolean("auto", autoStarted)
    }

    override fun onStart() {
        super.onStart()
        if (granted(Manifest.permission.CAMERA)) bindDashcam()
        handler.post(statsLoop)
    }

    override fun onStop() {
        handler.removeCallbacks(statsLoop)
        releasePlayer()
        wifiStatus?.text = t("Disconnected", "غير متصل")
        service?.let {
            it.listener = null
            it.attachPreview(null)
        }
        if (bound) {
            try { unbindService(connection) } catch (e: Exception) { }
            bound = false
        }
        service = null
        super.onStop()
    }

    override fun onDestroy() {
        io.shutdown()
        thumbs.shutdown()
        super.onDestroy()
    }

    private fun applyScreenOn() {
        if (settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int = windowManager.defaultDisplay.rotation

    // ================= Permissions & service =================
    private fun corePermissions(): List<String> {
        val list = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        if (settings.audio) list.add(Manifest.permission.RECORD_AUDIO)
        return list
    }

    private fun requestCorePermissions() {
        val missing = corePermissions().filter { !granted(it) }
        if (missing.isEmpty()) onPermissionsResult() else permissionLauncher.launch(missing.toTypedArray())
    }

    private fun onPermissionsResult() {
        if (granted(Manifest.permission.CAMERA)) {
            bindDashcam()
            service?.onClientReady()
            if (startAfterPermission) {
                startAfterPermission = false
                startRecording()
            }
        } else {
            statusLine?.text = t(
                "Camera permission is required. Tap Settings › App permissions.",
                "إذن الكاميرا مطلوب. افتح الإعدادات › أذونات التطبيق."
            )
        }
    }

    private fun bindDashcam() {
        if (bound) return
        bound = bindService(Intent(this, DashcamService::class.java), connection, Context.BIND_AUTO_CREATE)
    }

    private fun attachPreview() {
        val pv = previewView ?: return
        service?.attachPreview(pv.surfaceProvider)
    }

    private fun startRecording() {
        if (!granted(Manifest.permission.CAMERA)) {
            startAfterPermission = true
            permissionLauncher.launch(corePermissions().filter { !granted(it) }.toTypedArray())
            return
        }
        try {
            ContextCompat.startForegroundService(
                this, Intent(this, DashcamService::class.java).setAction(DashcamService.ACTION_START)
            )
        } catch (e: Exception) {
            toast(e.message ?: "Error")
        }
    }

    private fun toggleRecording() {
        val s = service
        if (s != null && s.isRecording()) s.stopRecording() else startRecording()
    }

    // ================= Shell =================
    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BG)
            layoutDirection = if (settings.arabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        val header = ui.row()
        header.addView(ui.text("◉", 26f, Palette.ACCENT, true), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = ui.dp(8) })
        val titles = ui.column()
        titles.addView(ui.text("SmartDrive AI", 19f, Palette.TEXT, true))
        titles.addView(ui.text(t("Smart dashcam", "كاميرا قيادة ذكية"), 11f, Palette.MUTED))
        header.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        recChip = ui.chip(t("● READY", "● جاهز"), Palette.SURFACE2, Palette.GREEN)
        gpsChip = ui.chip("GPS …", Palette.SURFACE2, Palette.AMBER)
        batteryChip = ui.chip("--%", Palette.SURFACE2, Palette.TEXT)
        listOf(recChip, gpsChip, batteryChip).forEach {
            header.addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ui.dp(5) })
        }
        root.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f).apply {
            topMargin = ui.dp(10); bottomMargin = ui.dp(10)
        })

        val nav = ui.row().apply {
            background = ui.bg(Palette.SURFACE, 20)
            setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4))
        }
        val tabs = listOf(
            "●" to t("Drive", "القيادة"),
            "▶" to t("Clips", "المقاطع"),
            "⌖" to t("Trips", "الرحلات"),
            "≋" to t("Wi-Fi Cam", "واي فاي"),
            "⚙" to t("Settings", "الإعدادات")
        )
        navButtons.clear()
        tabs.forEachIndexed { i, (icon, label) ->
            val b = TextView(this).apply {
                text = "$icon\n$label"
                gravity = Gravity.CENTER
                textSize = 11f
                setPadding(0, ui.dp(7), 0, ui.dp(7))
                setOnClickListener { showTab(i) }
            }
            navButtons.add(b)
            nav.addView(b, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        root.addView(nav, LinearLayout.LayoutParams(MATCH, WRAP))

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(b.left + ui.dp(12), b.top + ui.dp(8), b.right + ui.dp(12), maxOf(b.bottom, ime.bottom) + ui.dp(8))
            insets
        }
        setContentView(root)
        showTab(tab)
    }

    private fun clearDriveRefs() {
        previewView = null; ovRec = null; ovTime = null; ovSpeed = null
        speedValue = null; speedUnit = null; gpsDetail = null
        tripValue = null; tripSub = null; timeValue = null; timeSub = null
        storageValue = null; storageSub = null; storageBar = null
        clipsValue = null; clipsSub = null; recButton = null; statusLine = null
    }

    private fun showTab(i: Int) {
        if (tab == 0) service?.attachPreview(null)
        if (tab == 3 && i != 3) releasePlayer()
        tab = i
        navButtons.forEachIndexed { idx, b ->
            b.setTextColor(if (idx == i) Palette.ACCENT else Palette.MUTED)
            b.background = if (idx == i) ui.bg(Palette.SURFACE2, 16, null) else null
        }
        content.removeAllViews()
        clearDriveRefs()
        wifiPlayerView = null
        wifiStatus = null
        val v = when (i) {
            0 -> buildDrive()
            1 -> buildClips()
            2 -> buildTrips()
            3 -> buildWifi()
            else -> buildSettings()
        }
        content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        if (i == 0) {
            attachPreview()
            refreshStats()
        }
        lastState?.let { render(it) }
    }

    // ================= Drive =================
    private fun overlay(s: String, bgColor: Int, textColor: Int, gravity: Int): Pair<TextView, FrameLayout.LayoutParams> {
        val v = ui.chip(s, bgColor, textColor)
        val lp = FrameLayout.LayoutParams(WRAP, WRAP, gravity).apply {
            setMargins(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10))
        }
        return v to lp
    }

    private fun metricCard(title: String, value: String): Triple<LinearLayout, TextView, TextView> {
        val c = ui.card(12)
        c.addView(ui.label(title))
        val v = ui.text(value, 22f, Palette.TEXT, true).apply { setPadding(0, ui.dp(4), 0, ui.dp(2)) }
        val s = ui.text("", 11f, Palette.MUTED)
        c.addView(v)
        c.addView(s)
        return Triple(c, v, s)
    }

    private fun buildDrive(): View {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val container = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val frame = FrameLayout(this).apply {
            background = ui.bg(Color.BLACK, 22, Palette.STROKE)
            clipToOutline = true
        }
        frame.addView(
            ui.text(t("Starting camera…", "جارٍ تشغيل الكاميرا…"), 13f, Palette.MUTED).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(MATCH, MATCH)
        )
        val pv = PreviewView(this).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
        frame.addView(pv, FrameLayout.LayoutParams(MATCH, MATCH))
        previewView = pv
        val shade = Color.argb(150, 0, 0, 0)
        val (rec, recLp) = overlay("● REC", Palette.RED, Color.WHITE, Gravity.TOP or Gravity.START)
        rec.visibility = View.GONE
        frame.addView(rec, recLp); ovRec = rec
        val (time, timeLp) = overlay("00:00:00", shade, Color.WHITE, Gravity.TOP or Gravity.END)
        frame.addView(time, timeLp); ovTime = time
        val (spd, spdLp) = overlay("0 km/h", shade, Color.WHITE, Gravity.BOTTOM or Gravity.START)
        spd.textSize = 18f
        frame.addView(spd, spdLp); ovSpeed = spd
        val (brand, brandLp) = overlay("SmartDrive AI", shade, Palette.ACCENT, Gravity.BOTTOM or Gravity.END)
        frame.addView(brand, brandLp)

        val panel = ui.column()
        // Speed card
        val speedCard = ui.card()
        speedCard.addView(ui.label(t("SPEED", "السرعة")))
        val speedRow = ui.row().apply { gravity = Gravity.BOTTOM }
        val sv = ui.text("0", 52f, Palette.TEXT, true).apply { includeFontPadding = false }
        val su = ui.text("km/h", 15f, Palette.MUTED).apply { setPadding(ui.dp(8), 0, ui.dp(8), ui.dp(8)) }
        speedRow.addView(sv); speedRow.addView(su)
        speedCard.addView(speedRow)
        val gd = ui.text(t("Waiting for GPS signal…", "بانتظار إشارة GPS…"), 12f, Palette.MUTED)
        speedCard.addView(gd)
        speedValue = sv; speedUnit = su; gpsDetail = gd
        panel.addView(speedCard, ui.lpMW(10))

        val r1 = ui.row()
        val (tripCard, tv, ts) = metricCard(t("TRIP", "الرحلة"), "0.00 km")
        val (timeCard, tmv, tms) = metricCard(t("RECORDING TIME", "مدة التسجيل"), "00:00:00")
        r1.addView(tripCard, ui.lpWeight(end = 5)); r1.addView(timeCard, ui.lpWeight(start = 5))
        tripValue = tv; tripSub = ts; timeValue = tmv; timeSub = tms
        panel.addView(r1, ui.lpMW(10))

        val r2 = ui.row()
        val (storageCard, stv, sts) = metricCard(t("STORAGE", "التخزين"), "--")
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(Palette.ACCENT)
        }
        storageCard.addView(bar, LinearLayout.LayoutParams(MATCH, ui.dp(8)).apply { topMargin = ui.dp(4) })
        val (clipsCard, cv, cs) = metricCard(t("CLIPS", "المقاطع"), "0")
        r2.addView(storageCard, ui.lpWeight(end = 5)); r2.addView(clipsCard, ui.lpWeight(start = 5))
        storageValue = stv; storageSub = sts; storageBar = bar; clipsValue = cv; clipsSub = cs
        panel.addView(r2, ui.lpMW(12))

        val recBtn = ui.button(t("●  START RECORDING", "●  بدء التسجيل"), Palette.RED, Color.WHITE) { toggleRecording() }
        recBtn.textSize = 16f
        recBtn.setPadding(ui.dp(12), ui.dp(17), ui.dp(12), ui.dp(17))
        recButton = recBtn
        panel.addView(recBtn, ui.lpMW(10))

        val r3 = ui.row()
        r3.addView(ui.button(t("◆ Protect clip", "◆ حماية المقطع"), Palette.SURFACE2, Palette.AMBER) {
            val s = service
            if (s != null) s.protectNow(false) else toast(t("Service not connected", "الخدمة غير متصلة"))
        }, ui.lpWeight(end = 5))
        r3.addView(ui.button(t("▶ Recordings", "▶ التسجيلات"), Palette.SURFACE2, Palette.ACCENT) { showTab(1) }, ui.lpWeight(start = 5))
        panel.addView(r3, ui.lpMW(6))

        val st = ui.text(t("Ready", "جاهز"), 12f, Palette.MUTED).apply { setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(4)) }
        statusLine = st
        panel.addView(st)
        panel.addView(
            ui.text(t("Mount the phone securely and don't operate it while driving.", "ثبّت الهاتف جيداً ولا تستخدمه أثناء القيادة."), 11f, Palette.MUTED)
                .apply { setPadding(ui.dp(4), 0, ui.dp(4), ui.dp(8)) }
        )

        val scroll = ScrollView(this).apply { addView(panel) }
        if (landscape) {
            container.addView(frame, LinearLayout.LayoutParams(0, MATCH, 1.5f).apply { marginEnd = ui.dp(10) })
            container.addView(scroll, LinearLayout.LayoutParams(0, MATCH, 1f))
        } else {
            val w = resources.displayMetrics.widthPixels - ui.dp(24)
            container.addView(frame, LinearLayout.LayoutParams(MATCH, w * 9 / 16).apply { bottomMargin = ui.dp(10) })
            container.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        }
        return container
    }

    private fun render(s: DashState) {
        lastState = s
        val rec = s.recording
        recChip.text = if (rec) "● REC" else t("● READY", "● جاهز")
        recChip.setTextColor(if (rec) Color.WHITE else Palette.GREEN)
        recChip.background = ui.bg(if (rec) Palette.RED else Palette.SURFACE2, 12, null)
        gpsChip.text = if (s.hasFix) "GPS ✓" else "GPS …"
        gpsChip.setTextColor(if (s.hasFix) Palette.GREEN else Palette.AMBER)

        val factor = if (settings.kmh) 1f else 0.621371f
        val unit = if (settings.kmh) "km/h" else "mph"
        val speed = s.speedKmh * factor
        speedValue?.text = String.format(Locale.US, "%.0f", speed)
        speedUnit?.text = unit
        ovSpeed?.text = String.format(Locale.US, "%.0f %s", speed, unit)
        gpsDetail?.text = if (s.hasFix) String.format(Locale.US, "±%.0f m · %.5f, %.5f", s.accuracy, s.lat, s.lon)
        else t("Waiting for GPS signal…", "بانتظار إشارة GPS…")
        tripValue?.text = String.format(Locale.US, "%.2f %s", s.tripKm * factor, if (settings.kmh) "km" else "mi")
        tripSub?.text = t("Max ", "الأقصى ") + String.format(Locale.US, "%.0f %s", s.maxKmh * factor, unit)
        timeValue?.text = formatDuration(s.elapsedMs)
        timeSub?.text = t("Segment ", "المقطع ") + s.segment + " · " + t("Events ", "أحداث ") + s.impacts
        ovTime?.text = formatDuration(s.elapsedMs)
        ovRec?.visibility = if (rec) View.VISIBLE else View.GONE
        ovRec?.alpha = if ((System.currentTimeMillis() / 1000L) % 2L == 0L) 1f else 0.4f
        recButton?.let { b ->
            b.text = if (rec) t("■  STOP RECORDING", "■  إيقاف التسجيل") else t("●  START RECORDING", "●  بدء التسجيل")
            b.background = ui.pressable(if (rec) Palette.SURFACE2 else Palette.RED, 14)
            b.setTextColor(if (rec) Palette.RED else Color.WHITE)
        }
        statusLine?.text = s.message
    }

    private fun refreshStats() {
        val battery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery != null) {
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val temp = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10f
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else 0
            batteryChip.text = String.format(Locale.US, "%d%% · %.0f°C", pct, temp)
            batteryChip.setTextColor(if (temp >= 42f) Palette.RED else if (temp >= 38f) Palette.AMBER else Palette.TEXT)
        }
        if (tab != 0 || io.isShutdown) return
        val limitGb = settings.storageLimitGb
        val ctx = applicationContext
        io.execute {
            val used = ClipStore.usedBytes(ctx)
            val clips = ClipStore.clips(ctx)
            val prot = clips.count { ClipStore.isProtected(it) }
            val free = ClipStore.dir(ctx).usableSpace
            runOnUiThread {
                storageValue?.text = String.format(Locale.US, "%.1f / %d GB", used / ClipStore.GB, limitGb)
                storageSub?.text = t("Free on device: ", "المتاح بالجهاز: ") + String.format(Locale.US, "%.1f GB", free / ClipStore.GB)
                storageBar?.progress = ((used / ClipStore.GB) * 100.0 / limitGb).toInt().coerceIn(0, 100)
                clipsValue?.text = clips.size.toString()
                clipsSub?.text = "$prot " + t("protected", "محمي")
            }
        }
    }

    // ================= Clips =================
    private fun buildClips(): View {
        val list = ui.column()
        val header = ui.row()
        header.addView(ui.text(t("Recordings", "التسجيلات"), 20f, Palette.TEXT, true), LinearLayout.LayoutParams(0, WRAP, 1f))
        header.addView(choiceRow(listOf(t("All", "الكل"), t("Protected", "المحمية")), if (clipsProtectedOnly) 1 else 0) { i ->
            clipsProtectedOnly = i == 1
            clipLimit = 30
            showTab(1)
        })
        list.addView(header, ui.lpMW(10))

        val recordingFile = service?.currentRecordingFile()
        val all = ClipStore.clips(this).filter { it != recordingFile }
        val files = if (clipsProtectedOnly) all.filter { ClipStore.isProtected(it) } else all
        val summary = ui.card(12)
        summary.addView(
            ui.text(
                String.format(
                    Locale.US, "%d %s · %.2f GB · %d %s", all.size, t("clips", "مقطع"),
                    all.sumOf { it.length() } / ClipStore.GB, all.count { ClipStore.isProtected(it) }, t("protected", "محمي")
                ), 13f, Palette.MUTED
            )
        )
        summary.addView(
            ui.text(
                t("Oldest unprotected clips are replaced automatically when the storage limit is reached.",
                    "يتم استبدال أقدم المقاطع غير المحمية تلقائياً عند الوصول لحد التخزين."), 11f, Palette.MUTED
            )
        )
        list.addView(summary, ui.lpMW(10))

        if (files.isEmpty()) {
            val empty = ui.card(20)
            empty.addView(ui.text(t("No recordings yet", "لا توجد تسجيلات بعد"), 16f, Palette.TEXT, true).apply { gravity = Gravity.CENTER })
            empty.addView(ui.text(t("Start recording from the Drive tab.", "ابدأ التسجيل من تبويب القيادة."), 13f, Palette.MUTED).apply { gravity = Gravity.CENTER })
            list.addView(empty, ui.lpMW(10))
        }
        files.take(clipLimit).forEach { list.addView(clipRow(it), ui.lpMW(10)) }
        if (files.size > clipLimit) {
            list.addView(ui.button(t("Show more", "عرض المزيد"), Palette.SURFACE2, Palette.ACCENT) {
                clipLimit += 30
                showTab(1)
            }, ui.lpMW(10))
        }
        return ScrollView(this).apply { addView(list) }
    }

    private fun clipRow(f: File): View {
        val card = ui.card(12)
        val top = ui.row()
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = ui.bg(Color.BLACK, 10, null)
            clipToOutline = true
        }
        top.addView(thumb, LinearLayout.LayoutParams(ui.dp(112), ui.dp(63)).apply { marginEnd = ui.dp(12) })
        val info = ui.column()
        val prot = ClipStore.isProtected(f)
        info.addView(ui.text(dateLabel(f.lastModified()), 14f, Palette.TEXT, true))
        val meta = ui.text(sizeLabel(f.length()), 12f, Palette.MUTED)
        info.addView(meta)
        if (prot) info.addView(ui.text("🔒 " + t("Protected", "محمي"), 12f, Palette.AMBER, true))
        if (ClipStore.srtOf(f).exists()) info.addView(ui.text("⌖ " + t("GPS & speed data", "بيانات GPS والسرعة"), 11f, Palette.ACCENT))
        top.addView(info, LinearLayout.LayoutParams(0, WRAP, 1f))
        card.addView(top)

        val actions = ui.row().apply { setPadding(0, ui.dp(10), 0, 0) }
        val buttons = listOf(
            ui.smallButton("▶ " + t("Play", "تشغيل"), Palette.ACCENT) { playClip(f) },
            ui.smallButton("⇪ " + t("Share", "مشاركة"), Palette.TEXT) { shareFile(f, "video/mp4") },
            ui.smallButton("⬇ " + t("Save", "حفظ"), Palette.TEXT) { saveToGallery(f) },
            ui.smallButton(if (prot) "🔓" else "🔒", Palette.AMBER) {
                if (prot) ClipStore.unprotect(f) else ClipStore.protect(f)
                showTab(1)
            },
            ui.smallButton("🗑", Palette.RED) { confirmDelete(f) }
        )
        buttons.forEachIndexed { i, b ->
            actions.addView(b, LinearLayout.LayoutParams(0, WRAP, if (i < 3) 1.3f else 0.8f).apply {
                if (i < buttons.size - 1) marginEnd = ui.dp(6)
            })
        }
        card.addView(actions)
        loadThumb(f, thumb, meta)
        return card
    }

    private fun dateLabel(ms: Long): String {
        val locale = if (settings.arabic) Locale.forLanguageTag("ar") else Locale.US
        return SimpleDateFormat("EEE d MMM yyyy · HH:mm:ss", locale).format(Date(ms))
    }

    private fun sizeLabel(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

    private fun loadThumb(f: File, iv: ImageView, meta: TextView) {
        val key = f.absolutePath + ":" + f.lastModified()
        iv.tag = key
        val cached = thumbCache.get(key)
        val dur = durationCache[key]
        if (cached != null) iv.setImageBitmap(cached)
        if (dur != null) meta.text = sizeLabel(f.length()) + " · " + formatDuration(dur)
        if (cached != null && dur != null) return
        if (thumbs.isShutdown) return
        thumbs.execute {
            var bmp: Bitmap? = null
            var duration = 0L
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(f.absolutePath)
                duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val frame = r.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null) bmp = Bitmap.createScaledBitmap(frame, 224, 126, true)
            } catch (e: Exception) {
            } finally {
                try { r.release() } catch (e: Exception) { }
            }
            runOnUiThread {
                durationCache[key] = duration
                val b = bmp
                if (b != null) thumbCache.put(key, b)
                if (iv.tag == key) {
                    if (b != null) iv.setImageBitmap(b)
                    meta.text = sizeLabel(f.length()) + " · " + formatDuration(duration)
                }
            }
        }
    }

    private fun playClip(f: File) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val pv = PlayerView(this)
        val p = ExoPlayer.Builder(this).build()
        pv.player = p
        p.setMediaItem(MediaItem.fromUri(Uri.fromFile(f)))
        p.prepare()
        p.playWhenReady = true
        dialog.setContentView(pv)
        dialog.setOnDismissListener { p.release() }
        dialog.show()
    }

    private fun shareFile(f: File, mime: String) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", f)
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, t("Share", "مشاركة")))
        } catch (e: Exception) {
            toast(t("Cannot share: ", "تعذرت المشاركة: ") + (e.message ?: ""))
        }
    }

    private fun saveToGallery(f: File) {
        if (Build.VERSION.SDK_INT < 29) {
            shareFile(f, "video/mp4")
            return
        }
        toast(t("Saving to Gallery…", "جارٍ الحفظ في المعرض…"))
        val resolver = contentResolver
        io.execute {
            val ok = try {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, f.name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/SmartDrive")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                if (uri == null) false else {
                    resolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
                    val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    true
                }
            } catch (e: Exception) {
                false
            }
            runOnUiThread {
                toast(if (ok) t("Saved to Gallery › Movies/SmartDrive", "تم الحفظ في المعرض › Movies/SmartDrive") else t("Save failed", "فشل الحفظ"))
            }
        }
    }

    private fun confirmDelete(f: File) {
        val msg = if (ClipStore.isProtected(f)) t("This clip is PROTECTED. Delete it permanently?", "هذا المقطع محمي. هل تريد حذفه نهائياً؟")
        else t("Delete this clip?", "حذف هذا المقطع؟")
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setMessage(msg)
            .setPositiveButton(t("Delete", "حذف")) { _, _ ->
                ClipStore.delete(f)
                showTab(1)
            }
            .setNegativeButton(t("Cancel", "إلغاء"), null)
            .show()
    }

    // ================= Trips =================
    private fun buildTrips(): View {
        val list = ui.column()
        list.addView(ui.text(t("Trips", "الرحلات"), 20f, Palette.TEXT, true), ui.lpMW(10))
        val trips = TripLogger.list(ClipStore.tripsDir(this))
        val factor = if (settings.kmh) 1.0 else 0.621371
        val dUnit = if (settings.kmh) "km" else "mi"
        val sUnit = if (settings.kmh) "km/h" else "mph"

        val totals = ui.row()
        val totalDist = trips.sumOf { it.distanceM } / 1000.0 * factor
        val totalSec = trips.sumOf { it.durationSec }
        listOf(
            t("TRIPS", "الرحلات") to trips.size.toString(),
            t("DISTANCE", "المسافة") to String.format(Locale.US, "%.1f %s", totalDist, dUnit),
            t("DRIVE TIME", "وقت القيادة") to formatDuration(totalSec * 1000L)
        ).forEachIndexed { i, (title, value) ->
            val c = ui.card(12)
            c.addView(ui.label(title))
            c.addView(ui.text(value, 17f, Palette.TEXT, true))
            totals.addView(c, ui.lpWeight(start = if (i > 0) 4 else 0, end = if (i < 2) 4 else 0))
        }
        list.addView(totals, ui.lpMW(10))

        if (trips.isEmpty()) {
            val empty = ui.card(20)
            empty.addView(ui.text(t("No trips yet", "لا توجد رحلات بعد"), 16f, Palette.TEXT, true))
            empty.addView(ui.text(t("Trips are logged automatically while recording with GPS enabled.", "تُسجل الرحلات تلقائياً أثناء التسجيل مع تفعيل GPS."), 13f, Palette.MUTED))
            list.addView(empty, ui.lpMW(10))
        }
        trips.take(60).forEach { tr ->
            val c = ui.card(14)
            c.addView(ui.text(dateLabel(tr.startMs), 15f, Palette.TEXT, true))
            val km = tr.distanceM / 1000.0 * factor
            val avg = if (tr.durationSec > 0) km / (tr.durationSec / 3600.0) else 0.0
            c.addView(
                ui.text(
                    String.format(Locale.US, "%.2f %s · %s · %s %.0f · %s %.0f %s",
                        km, dUnit, formatDuration(tr.durationSec * 1000L),
                        t("avg", "متوسط"), avg, t("max", "أقصى"), tr.maxKmh * factor, sUnit),
                    13f, Palette.MUTED
                ).apply { setPadding(0, ui.dp(4), 0, ui.dp(8)) }
            )
            val actions = ui.row()
            actions.addView(ui.smallButton("⌖ " + t("Map", "الخريطة"), Palette.ACCENT) {
                val url = "https://www.google.com/maps/dir/?api=1&origin=${tr.startLat},${tr.startLon}" +
                    "&destination=${tr.endLat},${tr.endLon}&travelmode=driving"
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: ActivityNotFoundException) { toast("No map app") }
            }, ui.lpWeight(end = 4))
            actions.addView(ui.smallButton("⇪ GPX", Palette.TEXT) {
                if (tr.gpx.exists()) shareFile(tr.gpx, "application/gpx+xml") else toast("GPX missing")
            }, ui.lpWeight(start = 4, end = 4))
            actions.addView(ui.smallButton("🗑", Palette.RED) {
                tr.gpx.delete(); tr.summary.delete(); showTab(2)
            }, ui.lpWeight(start = 4))
            c.addView(actions)
            list.addView(c, ui.lpMW(10))
        }
        list.addView(
            ui.text(t("Map shows start and end points; share the GPX file for the exact recorded path.",
                "الخريطة تعرض نقطتي البداية والنهاية؛ شارك ملف GPX للمسار الفعلي."), 11f, Palette.MUTED),
            ui.lpMW(10)
        )
        return ScrollView(this).apply { addView(list) }
    }

    // ================= Wi-Fi dashcam =================
    private fun buildWifi(): View {
        val list = ui.column()
        list.addView(ui.text(t("Wi-Fi Dashcam", "كاميرا واي فاي"), 20f, Palette.TEXT, true), ui.lpMW(10))
        val guide = ui.card(14)
        guide.addView(ui.label(t("HOW TO CONNECT", "طريقة الاتصال")))
        guide.addView(
            ui.text(
                t("1. Turn on the dashcam Wi-Fi.\n2. Connect this phone to the dashcam network.\n3. Enter the live stream URL from the camera manual.\n4. Tap Connect.",
                    "1. شغّل واي فاي الكاميرا.\n2. اربط الهاتف بشبكة الكاميرا.\n3. أدخل رابط البث من دليل الكاميرا.\n4. اضغط اتصال."),
                13f, Palette.TEXT
            ).apply { setPadding(0, ui.dp(6), 0, ui.dp(10)) }
        )
        guide.addView(ui.button(t("Open Wi-Fi settings", "فتح إعدادات واي فاي"), Palette.SURFACE2, Palette.ACCENT) {
            try { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) } catch (e: Exception) { }
        })
        list.addView(guide, ui.lpMW(10))

        val urlCard = ui.card(14)
        urlCard.addView(ui.label(t("STREAM URL", "رابط البث")))
        val input = EditText(this).apply {
            setText(settings.wifiUrl)
            hint = "rtsp://192.168.1.1:554/live"
            setTextColor(Palette.TEXT)
            setHintTextColor(Palette.MUTED)
            background = ui.bg(Palette.SURFACE2, 12, Palette.STROKE)
            setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            textDirection = View.TEXT_DIRECTION_LTR
        }
        urlCard.addView(input, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ui.dp(6); bottomMargin = ui.dp(8) })
        urlCard.addView(toggleRow(t("RTSP over TCP (more stable)", "RTSP عبر TCP (أكثر استقراراً)"), settings.wifiTcp) { settings.wifiTcp = it })
        val btns = ui.row().apply { setPadding(0, ui.dp(8), 0, 0) }
        btns.addView(ui.button(t("Connect", "اتصال"), Palette.ACCENT, Palette.DARK_TEXT) { connectWifi(input.text.toString()) }, ui.lpWeight(end = 5))
        btns.addView(ui.button(t("Disconnect", "قطع الاتصال"), Palette.SURFACE2, Palette.RED) {
            releasePlayer()
            wifiStatus?.text = t("Disconnected", "غير متصل")
        }, ui.lpWeight(start = 5))
        urlCard.addView(btns)
        list.addView(urlCard, ui.lpMW(10))

        val frame = FrameLayout(this).apply {
            background = ui.bg(Color.BLACK, 18, Palette.STROKE)
            clipToOutline = true
        }
        val pv = PlayerView(this).apply { useController = false }
        frame.addView(pv, FrameLayout.LayoutParams(MATCH, MATCH))
        wifiPlayerView = pv
        val w = resources.displayMetrics.widthPixels - ui.dp(24)
        list.addView(frame, LinearLayout.LayoutParams(MATCH, w * 9 / 16).apply { bottomMargin = ui.dp(8) })
        val st = ui.text(t("Disconnected", "غير متصل"), 13f, Palette.MUTED)
        wifiStatus = st
        list.addView(st, ui.lpMW(10))

        val note = ui.card(12)
        note.addView(
            ui.text(
                t("Supports cameras that expose standard RTSP, HLS or HTTP video streams. Cameras that only work with a proprietary app may use private protocols and cannot be connected here.",
                    "يدعم الكاميرات التي توفر بثاً قياسياً RTSP أو HLS أو HTTP. الكاميرات التي تعمل فقط بتطبيق خاص قد تستخدم بروتوكولات مغلقة ولا يمكن ربطها هنا."),
                11f, Palette.MUTED
            )
        )
        list.addView(note, ui.lpMW(10))
        return ScrollView(this).apply { addView(list) }
    }

    private fun connectWifi(raw: String) {
        val url = raw.trim()
        val scheme = Uri.parse(url).scheme?.lowercase(Locale.US)
        if (scheme == null || (scheme != "rtsp" && scheme != "http" && scheme != "https")) {
            wifiStatus?.text = t("Enter a valid rtsp:// or http:// URL", "أدخل رابطاً صحيحاً يبدأ بـ rtsp:// أو http://")
            return
        }
        settings.wifiUrl = url
        releasePlayer()
        val onWifi = bindProcessToWifi()
        val p = ExoPlayer.Builder(this).build()
        player = p
        wifiPlayerView?.player = p
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> wifiStatus?.text = t("Connecting…", "جارٍ الاتصال…")
                    Player.STATE_READY -> wifiStatus?.text = t("● Live", "● بث مباشر")
                    Player.STATE_ENDED -> wifiStatus?.text = t("Stream ended", "انتهى البث")
                    else -> {}
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                wifiStatus?.text = t("Connection failed: ", "فشل الاتصال: ") + (error.message ?: error.errorCodeName)
            }
        })
        val item = MediaItem.fromUri(url)
        if (scheme == "rtsp") {
            p.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(settings.wifiTcp).createMediaSource(item))
        } else {
            p.setMediaItem(item)
        }
        p.prepare()
        p.playWhenReady = true
        if (!onWifi) wifiStatus?.text = t("Phone is not on Wi-Fi – connect to the dashcam first", "الهاتف غير متصل بواي فاي – اتصل بالكاميرا أولاً")
    }

    private fun bindProcessToWifi(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        @Suppress("DEPRECATION")
        val net = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        if (net == null) return false
        processBound = cm.bindProcessToNetwork(net)
        return true
    }

    private fun releasePlayer() {
        player?.release()
        player = null
        wifiPlayerView?.player = null
        if (processBound) {
            getSystemService(ConnectivityManager::class.java)?.bindProcessToNetwork(null)
            processBound = false
        }
    }

    // ================= Settings =================
    private fun choiceRow(options: List<String>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = ui.row()
        val views = mutableListOf<TextView>()
        fun paint(sel: Int) {
            views.forEachIndexed { i, v ->
                v.background = ui.pressable(if (i == sel) Palette.ACCENT else Palette.SURFACE2, 12)
                v.setTextColor(if (i == sel) Palette.DARK_TEXT else Palette.TEXT)
            }
        }
        options.forEachIndexed { i, label ->
            val v = ui.text(label, 12f, Palette.TEXT, true).apply {
                gravity = Gravity.CENTER
                setPadding(ui.dp(10), ui.dp(9), ui.dp(10), ui.dp(9))
                isClickable = true
                setOnClickListener {
                    paint(i)
                    onPick(i)
                }
            }
            views.add(v)
            row.addView(v, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = ui.dp(4) })
        }
        paint(selected)
        return row
    }

    private fun choiceCard(title: String, sub: String?, options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
        val c = ui.card(14)
        c.addView(ui.text(title, 15f, Palette.TEXT, true))
        if (sub != null) c.addView(ui.text(sub, 11f, Palette.MUTED))
        val scroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        scroll.addView(choiceRow(options, selected, onPick))
        c.addView(scroll, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ui.dp(10) })
        return c
    }

    private fun toggleRow(title: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val row = ui.row()
        row.addView(ui.text(title, 14f, Palette.TEXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        val sw = Switch(this).apply {
            isChecked = value
            setOnCheckedChangeListener { _, checked -> onChange(checked) }
        }
        row.addView(sw)
        return row
    }

    private fun toggleCard(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit): View {
        val c = ui.card(14)
        c.addView(toggleRow(title, value, onChange))
        c.addView(ui.text(sub, 11f, Palette.MUTED))
        return c
    }

    private fun buildSettings(): View {
        val list = ui.column()
        list.addView(ui.text(t("Settings", "الإعدادات"), 20f, Palette.TEXT, true), ui.lpMW(10))
        val recording = service?.isRecording() == true

        list.addView(choiceCard(t("Language", "اللغة"), null, listOf("English", "العربية"), if (settings.arabic) 1 else 0) { i ->
            if ((i == 1) != settings.arabic) {
                settings.arabic = i == 1
                recreate()
            }
        }, ui.lpMW(10))

        val segs = listOf(1, 3, 5)
        list.addView(choiceCard(t("Loop segment length", "مدة مقطع التسجيل"), t("Applies from the next segment", "يُطبق من المقطع التالي"),
            segs.map { "$it " + t("min", "د") }, segs.indexOf(settings.segmentMinutes).let { if (it < 0) 1 else it }) { i ->
            settings.segmentMinutes = segs[i]
        }, ui.lpMW(10))

        val qualities = listOf("HD", "FHD", "UHD")
        list.addView(choiceCard(t("Video quality", "جودة الفيديو"), t("Falls back automatically if the camera doesn't support it", "يتم الخفض تلقائياً إن لم تدعمها الكاميرا"),
            listOf("720p", "1080p", "4K"), qualities.indexOf(settings.quality).let { if (it < 0) 1 else it }) { i ->
            if (service?.isRecording() == true) {
                toast(t("Stop recording first", "أوقف التسجيل أولاً"))
            } else {
                settings.quality = qualities[i]
                service?.rebindCamera()
            }
        }, ui.lpMW(10))

        val limits = listOf(4, 8, 16, 32, 64)
        list.addView(choiceCard(t("Storage limit for loop recording", "حد التخزين للتسجيل المتكرر"),
            t("Oldest unprotected clips are deleted when exceeded", "تُحذف أقدم المقاطع غير المحمية عند التجاوز"),
            limits.map { "$it GB" }, limits.indexOf(settings.storageLimitGb).let { if (it < 0) 1 else it }) { i ->
            settings.storageLimitGb = limits[i]
        }, ui.lpMW(10))

        list.addView(choiceCard(t("Impact sensitivity", "حساسية الاصطدام"), t("High may trigger on bumps; Low only on strong impacts", "العالية قد تتأثر بالمطبات؛ المنخفضة للاصطدامات القوية فقط"),
            listOf(t("Low", "منخفضة"), t("Medium", "متوسطة"), t("High", "عالية")), settings.impactLevel) { i ->
            settings.impactLevel = i
            service?.refreshSettings()
        }, ui.lpMW(10))

        list.addView(choiceCard(t("Speed unit", "وحدة السرعة"), null, listOf("km/h", "mph"), if (settings.kmh) 0 else 1) { i ->
            settings.kmh = i == 0
        }, ui.lpMW(10))

        list.addView(toggleCard(t("Record audio", "تسجيل الصوت"), t("Applies to the next recording session", "يُطبق في جلسة التسجيل التالية"), settings.audio) { v ->
            settings.audio = v
            if (v && !granted(Manifest.permission.RECORD_AUDIO)) permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }, ui.lpMW(10))

        list.addView(toggleCard(t("Auto-start recording", "بدء التسجيل تلقائياً"), t("Starts recording when the app opens", "يبدأ التسجيل عند فتح التطبيق"), settings.autoStart) { v ->
            settings.autoStart = v
        }, ui.lpMW(10))

        list.addView(toggleCard(t("Keep screen on", "إبقاء الشاشة مضاءة"), t("Recording continues with the screen off", "يستمر التسجيل والشاشة مطفأة"), settings.keepScreenOn) { v ->
            settings.keepScreenOn = v
            applyScreenOn()
        }, ui.lpMW(10))

        val sys = ui.card(14)
        sys.addView(ui.text(t("System", "النظام"), 15f, Palette.TEXT, true))
        sys.addView(ui.text(t("Exclude SmartDrive from battery optimization so long recordings are not interrupted.",
            "استثنِ التطبيق من تحسين البطارية حتى لا تنقطع التسجيلات الطويلة."), 11f, Palette.MUTED).apply { setPadding(0, ui.dp(4), 0, ui.dp(8)) })
        sys.addView(ui.button(t("Battery optimization", "تحسين البطارية"), Palette.SURFACE2, Palette.ACCENT) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (e: Exception) { }
        }, ui.lpMW(8))
        sys.addView(ui.button(t("App permissions", "أذونات التطبيق"), Palette.SURFACE2, Palette.ACCENT) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            } catch (e: Exception) { }
        })
        list.addView(sys, ui.lpMW(10))

        list.addView(ui.button(t("Delete all unprotected clips", "حذف كل المقاطع غير المحمية"), Palette.SURFACE2, Palette.RED) {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setMessage(t("Delete all unprotected clips? Protected clips are kept.", "حذف كل المقاطع غير المحمية؟ سيتم الاحتفاظ بالمحمية."))
                .setPositiveButton(t("Delete", "حذف")) { _, _ ->
                    val n = ClipStore.deleteUnprotected(this, service?.currentRecordingFile())
                    toast("$n " + t("clips deleted", "مقطع تم حذفه"))
                }
                .setNegativeButton(t("Cancel", "إلغاء"), null)
                .show()
        }, ui.lpMW(10))

        val about = ui.card(14)
        about.addView(ui.text("SmartDrive AI 3.0.0", 15f, Palette.ACCENT, true))
        about.addView(ui.text(
            t("Recordings and trips are stored privately on this phone. Impact detection uses the phone's motion sensor and is not a certified crash detector. Follow local laws on recording and windscreen mounting.",
                "تُحفظ التسجيلات والرحلات على هذا الهاتف فقط. رصد الاصطدام يعتمد على مستشعر الحركة وليس نظاماً معتمداً. التزم بالقوانين المحلية للتسجيل وتثبيت الهاتف."),
            11f, Palette.MUTED
        ).apply { setPadding(0, ui.dp(4), 0, 0) })
        if (recording) about.addView(ui.text(t("● Recording is active", "● التسجيل يعمل"), 12f, Palette.RED, true))
        list.addView(about, ui.lpMW(10))
        return ScrollView(this).apply { addView(list) }
    }
}

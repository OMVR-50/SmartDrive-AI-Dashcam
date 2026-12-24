package com.forthing.dashcam

import android.Manifest
import android.animation.Animator
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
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
import androidx.core.view.WindowInsetsControllerCompat
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    companion object {
        const val TAB_DRIVE = 0
        const val TAB_CAMERA = 1
        const val TAB_DVR = 2
        const val TAB_PARK = 3
        const val TAB_CLIPS = 4
        const val TAB_SETTINGS = 5
        const val TAB_DEV = 99
    }

    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private val navItems = mutableListOf<LinearLayout>()
    private val navIcons = mutableListOf<LineIcon>()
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
    private var dashRoad: RoadView? = null
    private var hazardBanner: TextView? = null
    private var dashRec: TextView? = null
    private var dashGps: TextView? = null
    private var dashDvr: TextView? = null
    private var dashRadar: TextView? = null
    private var dashRecBtn: TextView? = null
    private var radarStatusText: TextView? = null
    private var speedKmh = 0f
    private var gpsText = "Searching…"
    private var lastLoc: Location? = null

    // V8 developer control
    private var devCenter: DevCenter? = null
    private var logoTaps = 0
    private var lastLogoTap = 0L
    private var updateDialog: AlertDialog? = null
    private val syncLoop = object : Runnable {
        override fun run() {
            Remote.sync { changed -> if (changed) onRemoteChanged() }
            if (this@MainActivity::radar.isInitialized) radar.flushPending(false)
            handler.postDelayed(this, 60_000L)
        }
    }

    // radar
    private lateinit var radar: RadarEngine
    private var lastAlert: RadarAlert? = null

    // parking
    private var parkView: View? = null
    private var parkMap: MapView? = null
    private var parkMarker: Marker? = null
    private var parkInfo: TextView? = null
    private var myOverlay: MyLocationNewOverlay? = null
    private var destMarker: Marker? = null
    private var destPoint: GeoPoint? = null
    private var destName = ""
    private var routeFoot = false
    private var routeLine: Polyline? = null
    private var routeInfo: TextView? = null
    private var routeSteps: List<String> = emptyList()
    private var searchIn: EditText? = null
    private var dvrSpeed: TextView? = null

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
            onGps(location)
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
        val osm = Configuration.getInstance()
        osm.load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        osm.userAgentValue = packageName
        osm.osmdroidBasePath = File(cacheDir, "osm")
        osm.osmdroidTileCache = File(cacheDir, "osm/tiles")
        Remote.init(this)
        applyAppearance()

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

        radar = RadarEngine(this, { a -> applyAlert(a) }, { s -> radarStatusText?.text = s })

        sensorManager = getSystemService(SensorManager::class.java)
        showTab(TAB_DRIVE)
        if (savedInstanceState == null) Anim.splash(root) { askPermissions() } else askPermissions()
        handler.post(tick)
        handler.postDelayed(syncLoop, 1500L)
        checkUpdateRequired()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Prefs.theme(this) != 2) return
        val before = Palette.isLight
        applyAppearance(newConfig)
        if (before != Palette.isLight && !dvrLive && !(cam.recording && tab == TAB_CAMERA)) recreateUi()
    }

    @Suppress("DEPRECATION")
    private fun applyAppearance(cfg: android.content.res.Configuration = resources.configuration) {
        val mode = Prefs.theme(this)
        val night = (cfg.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        Palette.applyTheme(mode == 1 || (mode == 2 && !night))
        Palette.applyAccent(Remote.accent(this))
        try {
            window.statusBarColor = Palette.BG
            window.navigationBarColor = Palette.SURFACE
            val ctl = WindowInsetsControllerCompat(window, window.decorView)
            ctl.isAppearanceLightStatusBars = Palette.isLight
            ctl.isAppearanceLightNavigationBars = Palette.isLight
        } catch (e: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        sensorManager?.let { sm ->
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
        }
        parkMap?.onResume()
        Remote.sync { changed -> if (changed) onRemoteChanged() }
    }

    override fun onPause() {
        sensorManager?.unregisterListener(this)
        parkMap?.onPause()
        super.onPause()
    }

    override fun onStop() {
        devCenter?.lock()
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
        radar.shutdown()
        Dvr.unbind(this)
        myOverlay?.disableMyLocation()
        parkMap?.onDetach()
        try { getSystemService(LocationManager::class.java).removeUpdates(locListener) } catch (e: Exception) { }
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (fullScreen) {
            toggleFullScreen()
            return
        }
        if (tab != TAB_DRIVE) {
            showTab(TAB_DRIVE)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ------------------------------------------------------------------ permissions / sensors / GPS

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
            cam.start(allowedMode(Prefs.mode(this)))
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocation() {
        if (locationOn || !hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) return
        try {
            val lm = getSystemService(LocationManager::class.java)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locListener, Looper.getMainLooper())
            locationOn = true
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { onGps(it) }
            myOverlay?.enableMyLocation()
        } catch (e: Exception) {
            gpsText = "GPS unavailable"
        }
    }

    private fun onGps(location: Location) {
        lastLoc = location
        speedKmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        gpsText = "Fixed · ±${location.accuracy.toInt()} m"
        speedo?.setSpeed(speedKmh)
        dashRoad?.setSpeed(speedKmh)
        dashGps?.text = gpsText
        dvrSpeed?.text = String.format(Locale.US, "%d km/h · GPS", speedKmh.toInt())
        if (Remote.allowed("radar_alerts")) radar.check(location) else applyAlert(null)
        updateParkInfo()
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

    // ------------------------------------------------------------------ radar on the dashboard

    private fun hazardName(type: String) = when (type) {
        HazardType.BUMP -> "SPEED BUMP"
        HazardType.MOBILE -> "MOBILE RADAR"
        else -> "SPEED CAMERA"
    }

    private fun applyAlert(raw: RadarAlert?) {
        val a = if (raw != null && (raw.distance.isNaN() || raw.distance < RadarEngine.MIN_ALERT_M)) null else raw
        val prev = lastAlert
        lastAlert = a
        val range = RadarPrefs.distance(this).toFloat()
        dashRoad?.setHazard(a?.hazard?.type, a?.distance ?: 0f, range)
        speedo?.setWarning(a?.over == true, if (a?.hazard?.type == HazardType.BUMP) null else a?.hazard?.limit)
        val banner = hazardBanner
        if (a == null) {
            banner?.visibility = View.GONE
            dashRadar?.text = "Clear · ${radar.liveCount} live"
            return
        }
        val dist = if (a.distance >= 1000f) String.format(Locale.US, "%.1f km", a.distance / 1000f) else "${a.distance.toInt()} m"
        val lim = a.hazard.limit
        val text = "⚠ ${hazardName(a.hazard.type)} · $dist" + (if (lim != null && a.hazard.type != HazardType.BUMP) " · $lim km/h" else "") +
            (if (a.over) " · SLOW DOWN" else "")
        if (banner != null) {
            banner.text = text
            val col = if (a.over) Palette.AMBER else if (a.hazard.type == HazardType.BUMP) Palette.AMBER else Palette.RED
            banner.background = Ui.bg(this, col, 14)
            banner.setTextColor(if (col == Palette.AMBER) Color.BLACK else Color.WHITE)
            if (banner.visibility != View.VISIBLE || prev?.hazard?.id != a.hazard.id) {
                banner.visibility = View.VISIBLE
                Anim.slideDown(banner)
            }
        }
        dashRadar?.text = "${hazardName(a.hazard.type).lowercase(Locale.US).replaceFirstChar { it.uppercase() }} $dist"
    }

    private fun reportHazard(type: String) {
        if (!gate("live_reports")) return
        if (type == HazardType.MOBILE && !gate("mobile_reports")) return
        val l = lastLoc
        if (l == null) {
            toast("Waiting for GPS…")
            return
        }
        val label = hazardName(type).lowercase(Locale.US)
        AlertDialog.Builder(this)
            .setTitle("Report $label here?")
            .setMessage(
                String.format(
                    Locale.US,
                    "Location: %.5f, %.5f (±%d m)\n\nOnly report what you can actually see. You can delete it later in Settings → My reports.",
                    l.latitude, l.longitude, l.accuracy.toInt()
                )
            )
            .setPositiveButton("Report") { _, _ -> submitReport(type, l) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun submitReport(type: String, l: Location) {
        Anim.flash(root, if (type == HazardType.BUMP) Palette.AMBER else Palette.RED)
        toast("Reporting ${hazardName(type).lowercase(Locale.US)}…")
        radar.report(type, l) { msg ->
            toast(msg)
            radarStatusText?.text = radar.statusLine()
        }
    }

    private fun showMyReports() {
        val items = radar.myReports()
        if (items.isEmpty()) {
            toast("You have no saved reports")
            return
        }
        val labels = items.map { o ->
            hazardName(o.optString("type")).lowercase(Locale.US).replaceFirstChar { it.uppercase() } + " · " +
                dateFmt.format(Date(o.optLong("time"))) + "\n" + radar.statusLabel(o)
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("My reports – tap one to delete")
            .setItems(labels) { _, which -> confirmDeleteReport(items[which]) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmDeleteReport(o: org.json.JSONObject) {
        AlertDialog.Builder(this)
            .setTitle("Delete this report?")
            .setMessage("It will be removed from this phone and, if it was shared, for all Forthing drivers.")
            .setPositiveButton("Delete") { _, _ ->
                radar.deleteMyReport(o.optString("id")) { msg ->
                    toast(msg)
                    radarStatusText?.text = radar.statusLine()
                    lastLoc?.let { radar.check(it) }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun launchRadarbot() {
        for (pkg in listOf("com.vialsoft.radarbot_free", "com.vialsoft.radarbot")) {
            val i = packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) {
                startActivity(i)
                toast("Radarbot opened – Forthing keeps warning you too")
                return
            }
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.vialsoft.radarbot_free")))
        } catch (e: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.vialsoft.radarbot_free")))
        }
    }

    // ------------------------------------------------------------------ shell

    private fun buildHeader(): View {
        val h = Ui.row(this)
        h.setPadding(dp(14), dp(10), dp(12), dp(8))
        val logo = ImageView(this)
        logo.setImageResource(R.drawable.forthing_logo)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        h.addView(logo, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) })
        Anim.badgeSpin(logo)
        val titles = Ui.column(this)
        val t = Ui.text(this, "FORTHING DASH-CAM", 17f, Palette.TEXT, true)
        t.letterSpacing = 0.08f
        titles.addView(t)
        titles.addView(Ui.text(this, "v${BuildConfig.VERSION_NAME} · by Omar Montaser Omara", 11f, Palette.MUTED))
        h.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))

        val micBox = FrameLayout(this)
        val ring = View(this)
        val ringBg = GradientDrawable()
        ringBg.shape = GradientDrawable.OVAL
        ringBg.setStroke(dp(2), Palette.RED_LIGHT)
        ring.background = ringBg
        micBox.addView(ring, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
        Anim.ripple(ring)
        val mic = FrameLayout(this)
        mic.background = Ui.bg(this, Palette.RED, 23)
        val micIcon = LineIcon(this, LineIcon.MIC)
        micIcon.tint = Color.WHITE
        mic.addView(micIcon, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        mic.setOnClickListener { v ->
            Anim.press(v)
            micIcon.flash()
            startVoice()
        }
        micBox.addView(mic, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))
        h.addView(micBox, LinearLayout.LayoutParams(dp(56), dp(56)))
        return h
    }

    private val tabs = listOf(
        LineIcon.DRIVE to "Drive", LineIcon.CAMERA to "Camera", LineIcon.DVR to "DVR",
        LineIcon.PIN to "Maps", LineIcon.FILM to "Clips", LineIcon.GEAR to "Settings"
    )

    private fun buildNav(): View {
        val bar = Ui.row(this)
        bar.setPadding(dp(4), dp(6), dp(4), dp(8))
        bar.background = Ui.bg(this, Palette.SURFACE, 0, Palette.STROKE)
        tabs.forEachIndexed { i, pair ->
            val item = Ui.column(this)
            item.gravity = Gravity.CENTER
            item.setPadding(0, dp(7), 0, dp(6))
            item.setOnClickListener { showTab(i) }
            val icon = LineIcon(this, pair.first)
            icon.tint = Palette.MUTED
            item.addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)))
            val label = Ui.text(this, pair.second, 10f, Palette.MUTED)
            label.gravity = Gravity.CENTER
            item.addView(label, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(3) })
            bar.addView(item, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            })
            navItems.add(item)
            navIcons.add(icon)
        }
        return bar
    }

    private fun showTab(i: Int) {
        if (i == tab) return
        if (i == TAB_PARK && !gate("parking")) return
        if (tab == TAB_DEV) devCenter?.lock()
        if (tab == TAB_DVR && i != TAB_DVR) {
            stopLive()
            Dvr.unbind(this)
        }
        tab = i
        navItems.forEachIndexed { idx, item ->
            val sel = idx == i
            item.background = if (sel) Ui.bg(this, Palette.RED, 14) else null
            (item.getChildAt(1) as TextView).setTextColor(if (sel) Color.WHITE else Palette.MUTED)
            navIcons[idx].tint = if (sel) Color.WHITE else Palette.MUTED
            navIcons[idx].setActive(sel)
        }
        val v = when (i) {
            TAB_DRIVE -> buildDashboard()
            TAB_CAMERA -> cameraView()
            TAB_DVR -> dvrViewGet()
            TAB_PARK -> parkingView()
            TAB_CLIPS -> buildClips()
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

    private fun iconButton(kind: Int, label: String, fill: Int, fg: Int, onClick: () -> Unit): LinearLayout {
        val b = Ui.row(this)
        b.gravity = Gravity.CENTER
        b.background = Ui.bg(this, fill, 14, if (fill == Palette.RED) 0 else Palette.STROKE)
        b.setPadding(dp(8), dp(11), dp(8), dp(11))
        val ic = LineIcon(this, kind)
        ic.tint = fg
        b.addView(ic, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(7) })
        b.addView(Ui.text(this, label, 13f, fg, true))
        b.isClickable = true
        b.setOnClickListener { v ->
            Anim.press(v)
            ic.flash()
            onClick()
        }
        return b
    }

    // ------------------------------------------------------------------ dashboard (opening screen)

    private fun buildDashboard(): View {
        val list = Ui.column(this)
        list.setPadding(dp(14), dp(6), dp(14), dp(20))
        list.tag = "stagger"
        announcementCard()?.let { list.addView(it, Ui.lp(this, 0, 10)) }

        val hero = FrameLayout(this)
        hero.background = Ui.bg(this, Palette.SURFACE, 26, Palette.STROKE)
        hero.clipToOutline = true
        val road = RoadView(this)
        dashRoad = road
        road.setSpeed(speedKmh)
        hero.addView(road, FrameLayout.LayoutParams(MATCH, dp(150), Gravity.BOTTOM))
        val sp = SpeedometerView(this)
        speedo = sp
        hero.addView(sp, FrameLayout.LayoutParams(MATCH, dp(232), Gravity.TOP))
        val badge = Ui.text(this, "FORTHING", 11f, Palette.RED_LIGHT, true)
        badge.letterSpacing = 0.3f
        hero.addView(badge, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(12) })
        val banner = Ui.text(this, "", 13f, Color.WHITE, true)
        banner.setPadding(dp(12), dp(6), dp(12), dp(6))
        banner.visibility = View.GONE
        hazardBanner = banner
        banner.gravity = Gravity.CENTER
        list.addView(hero, LinearLayout.LayoutParams(MATCH, dp(350)).apply { bottomMargin = dp(8) })
        list.addView(banner, Ui.lp(this, 0, 10))
        sp.setSpeed(speedKmh, false)
        sp.startupSweep()

        val r1 = Ui.row(this)
        val r2 = Ui.row(this)
        dashRec = statusTile(r1, "PHONE CAM", if (cam.recording) "● Recording" else "Standby · ${modeName(cam.mode)}")
        dashGps = statusTile(r1, "GPS", gpsText)
        dashDvr = statusTile(r2, "FACTORY DVR", if (dvrLive) "Live ✓" else "Not connected")
        dashRadar = statusTile(r2, "RADAR", if (RadarPrefs.alerts(this)) "Active · ${radar.offline.size} mapped" else "Muted")
        list.addView(r1, Ui.lp(this, 0, 8))
        list.addView(r2, Ui.lp(this, 0, 12))

        val a1 = Ui.row(this)
        val rb = Ui.button(this, if (cam.recording) "■ STOP REC" else "● START REC") { toggleRecord() }
        dashRecBtn = rb
        a1.addView(rb, Ui.weight(this))
        a1.addView(iconButton(LineIcon.DVR, "LIVE DVR", Palette.SURFACE2, Palette.RED_LIGHT) {
            showTab(TAB_DVR)
            smartConnect()
        }, Ui.weight(this))
        list.addView(a1, Ui.lp(this, 0, 8))

        val rp = Ui.card(this, 12)
        val rpTitle = Ui.text(this, "REPORT LIVE", 10f, Palette.RED_LIGHT, true)
        rpTitle.letterSpacing = 0.12f
        rp.addView(rpTitle)
        val rr = Ui.row(this)
        rr.addView(iconButton(LineIcon.RADAR, "Radar", Palette.SURFACE2, Palette.RED_LIGHT) { reportHazard(HazardType.CAMERA) }, Ui.weight(this, 3))
        rr.addView(iconButton(LineIcon.RADAR, "Mobile", Palette.SURFACE2, Palette.AMBER) { reportHazard(HazardType.MOBILE) }, Ui.weight(this, 3))
        rr.addView(iconButton(LineIcon.BUMP, "Bump", Palette.SURFACE2, Palette.AMBER) { reportHazard(HazardType.BUMP) }, Ui.weight(this, 3))
        rp.addView(rr, Ui.lp(this, 8, 6))
        val rs = Ui.text(this, radar.statusLine(), 11f, Palette.MUTED)
        radarStatusText = rs
        rp.addView(rs)
        list.addView(rp, Ui.lp(this, 0, 8))

        val a2 = Ui.row(this)
        a2.addView(iconButton(LineIcon.CAMERA, "Selfie", Palette.SURFACE2, Palette.TEXT) {
            setMode(CamMode.SELFIE)
            showTab(TAB_CAMERA)
        }, Ui.weight(this, 3))
        a2.addView(iconButton(LineIcon.CAMERA, "Dual", Palette.SURFACE2, Palette.TEXT) {
            setMode(CamMode.DUAL)
            showTab(TAB_CAMERA)
        }, Ui.weight(this, 3))
        a2.addView(iconButton(LineIcon.PIN, "My Car", Palette.SURFACE2, Palette.TEXT) { showTab(TAB_PARK) }, Ui.weight(this, 3))
        list.addView(a2, Ui.lp(this, 0, 8))
        val a3 = Ui.row(this)
        a3.addView(iconButton(LineIcon.MIC, "Voice", Palette.SURFACE2, Palette.TEXT) { startVoice() }, Ui.weight(this, 3))
        a3.addView(iconButton(LineIcon.RADAR, "Open Radarbot", Palette.SURFACE2, Palette.TEXT) { launchRadarbot() }, Ui.weight(this, 3))
        list.addView(a3, Ui.lp(this, 0, 8))

        val credit = Ui.text(this, "Forthing Dash-Cam ${BuildConfig.VERSION_NAME} · Developed by Omar Montaser Omara\nCamera data © OpenStreetMap contributors (ODbL)", 10f, Palette.MUTED)
        credit.gravity = Gravity.CENTER
        list.addView(credit, Ui.lp(this, 10, 0))
        lastAlert?.let { applyAlert(it) }
        return Ui.scroll(this, list)
    }

    private fun statusTile(parent: LinearLayout, title: String, value: String): TextView {
        val c = Ui.card(this, 12)
        val t = Ui.text(this, title, 10f, Palette.RED_LIGHT, true)
        t.letterSpacing = 0.12f
        c.addView(t)
        val v = Ui.text(this, value, 14f, Palette.TEXT, true)
        v.maxLines = 2
        v.ellipsize = android.text.TextUtils.TruncateAt.END
        c.addView(v)
        parent.addView(c, Ui.weight(this))
        return v
    }

    private fun modeName(m: CamMode) = when (m) {
        CamMode.REAR -> "Rear"
        CamMode.SELFIE -> "Selfie"
        CamMode.DUAL -> "Dual"
    }

    // ------------------------------------------------------------------ Find My Car (GPS map)

    private fun mapFab(label: String, onClick: () -> Unit): TextView {
        val b = Ui.text(this, label, 20f, Color.WHITE, true)
        b.gravity = Gravity.CENTER
        b.background = Ui.bg(this, Palette.RED, 21)
        b.setOnClickListener { v ->
            Anim.press(v)
            onClick()
        }
        return b
    }

    private fun parkingView(): View {
        parkView?.let {
            refreshParking(true)
            return it
        }
        val list = Ui.column(this)
        list.setPadding(dp(14), dp(6), dp(14), dp(20))
        list.tag = "stagger"
        list.addView(Ui.text(this, "Maps & My Car", 20f, Palette.TEXT, true))
        list.addView(
            Ui.text(this, "Search a place or long-press the map to pick a point. To adjust the car pin, long-press it and drag.", 11f, Palette.MUTED),
            Ui.lp(this, 0, 10)
        )

        val sRow = Ui.row(this)
        val sIn = EditText(this)
        sIn.hint = "Search a place in Egypt…"
        sIn.setSingleLine(true)
        sIn.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        sIn.setTextColor(Palette.TEXT)
        sIn.setHintTextColor(Palette.MUTED)
        sIn.textSize = 14f
        sIn.background = Ui.bg(this, Palette.SURFACE2, 14, Palette.STROKE)
        sIn.setPadding(dp(12), dp(10), dp(12), dp(10))
        sIn.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                searchPlaces(sIn.text.toString())
                true
            } else {
                false
            }
        }
        searchIn = sIn
        sRow.addView(sIn, LinearLayout.LayoutParams(0, WRAP, 1f))
        sRow.addView(Ui.button(this, "Search") { searchPlaces(sIn.text.toString()) }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
        list.addView(sRow, Ui.lp(this, 0, 10))

        val mapCard = FrameLayout(this)
        mapCard.background = Ui.bg(this, Palette.SURFACE2, 22, Palette.STROKE)
        mapCard.clipToOutline = true
        val map = MapView(this)
        map.setTileSource(TileSourceFactory.MAPNIK)
        map.setMultiTouchControls(true)
        map.zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
        if (!Palette.isLight) map.overlayManager.tilesOverlay.setColorFilter(TilesOverlay.INVERT_COLORS)
        map.controller.setZoom(16.0)
        map.setOnTouchListener { v, _ ->
            v.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }
        map.overlays.add(MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint?): Boolean = false
            override fun longPressHelper(p: GeoPoint?): Boolean {
                if (p == null) return false
                pointChosen(p)
                return true
            }
        }))
        val me = MyLocationNewOverlay(GpsMyLocationProvider(this), map)
        if (hasPerm(Manifest.permission.ACCESS_FINE_LOCATION)) me.enableMyLocation()
        map.overlays.add(me)
        myOverlay = me
        parkMap = map
        mapCard.addView(map, FrameLayout.LayoutParams(MATCH, MATCH))
        val fabs = Ui.column(this)
        fabs.addView(mapFab("+") { map.controller.zoomIn() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { bottomMargin = dp(8) })
        fabs.addView(mapFab("−") { map.controller.zoomOut() }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { bottomMargin = dp(8) })
        fabs.addView(mapFab("◎") { centerOnMe() }, LinearLayout.LayoutParams(dp(42), dp(42)))
        mapCard.addView(fabs, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(10) })
        list.addView(mapCard, LinearLayout.LayoutParams(MATCH, dp(380)).apply { bottomMargin = dp(10) })

        val ri = Ui.text(this, "", 13f, Palette.TEXT, true)
        ri.visibility = View.GONE
        routeInfo = ri
        list.addView(ri, Ui.lp(this, 0, 8))
        val navRow = Ui.row(this)
        navRow.addView(Ui.button(this, "Steps", Palette.SURFACE2, Palette.TEXT) { showSteps() }, Ui.weight(this))
        navRow.addView(Ui.button(this, "Navigate") { startExternalNav() }, Ui.weight(this))
        navRow.addView(Ui.button(this, "Clear route", Palette.SURFACE2, Palette.MUTED) { clearRoute() }, Ui.weight(this))
        list.addView(navRow, Ui.lp(this, 0, 12))

        val info = Ui.text(this, "", 13f, Palette.TEXT, true)
        parkInfo = info
        list.addView(info, Ui.lp(this, 0, 10))
        list.addView(iconButton(LineIcon.PIN, "SAVE MY CAR HERE (GPS)", Palette.RED, Color.WHITE) { saveParking() }, Ui.lp(this, 0, 8))
        list.addView(Ui.button(this, "Pin my car at the map centre", Palette.SURFACE2, Palette.TEXT) {
            val c = map.mapCenter
            setParkAt(c.latitude, c.longitude, "Car pinned at the map centre")
        }, Ui.lp(this, 0, 8))
        val r = Ui.row(this)
        r.addView(iconButton(LineIcon.WALK, "Route to car", Palette.SURFACE2, Palette.TEXT) { walkToCar() }, Ui.weight(this))
        r.addView(iconButton(LineIcon.SHARE, "Share", Palette.SURFACE2, Palette.TEXT) { shareParking() }, Ui.weight(this))
        list.addView(r, Ui.lp(this, 0, 8))
        list.addView(Ui.button(this, "Clear saved location", Palette.SURFACE2, Palette.MUTED) {
            AlertDialog.Builder(this)
                .setTitle("Clear saved parking?")
                .setPositiveButton("Clear") { _, _ ->
                    RadarPrefs.clearPark(this)
                    refreshParking(false)
                }
                .setNegativeButton("Cancel", null)
                .show()
        }, Ui.lp(this, 0, 8))
        list.addView(
            Ui.text(this, "Map © OpenStreetMap contributors · Search: Nominatim · Routes: OSRM (routing.openstreetmap.de)", 10f, Palette.MUTED),
            Ui.lp(this, 4, 0)
        )

        val sv = Ui.scroll(this, list)
        parkView = sv
        refreshParking(true)
        destPoint?.let { routeTo(it, destName, routeFoot) }
        return sv
    }

    private fun centerOnMe() {
        val l = lastLoc
        if (l == null) {
            toast("Waiting for GPS…")
            return
        }
        parkMap?.controller?.animateTo(GeoPoint(l.latitude, l.longitude))
    }

    private fun pointChosen(p: GeoPoint) {
        AlertDialog.Builder(this)
            .setTitle(String.format(Locale.US, "%.5f, %.5f", p.latitude, p.longitude))
            .setItems(arrayOf("Save my car here", "Directions to here")) { _, w ->
                if (w == 0) setParkAt(p.latitude, p.longitude, "Parking pin saved") else setDestination(p, "selected point", false)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setParkAt(lat: Double, lon: Double, msg: String) {
        RadarPrefs.setPark(this, lat, lon)
        Anim.flash(root, Palette.RED)
        toast(msg)
        refreshParking(true)
    }

    private fun searchPlaces(raw: String) {
        val q = raw.trim()
        if (q.length < 2) {
            toast("Type a place name")
            return
        }
        searchIn?.let { f ->
            try {
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(f.windowToken, 0)
            } catch (e: Exception) {
            }
        }
        toast("Searching “$q”…")
        val near = lastLoc
        thread {
            val res = try {
                MapsApi.search(q, near)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (res == null) {
                    toast("Search failed – check your internet connection")
                } else if (res.isEmpty()) {
                    toast("No places found for “$q”")
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Choose a place")
                        .setItems(res.map { it.name }.toTypedArray()) { _, w ->
                            val pl = res[w]
                            setDestination(GeoPoint(pl.lat, pl.lon), pl.name.substringBefore(","), false)
                        }
                        .setNegativeButton("Close", null)
                        .show()
                }
            }
        }
    }

    private fun setDestination(p: GeoPoint, name: String, foot: Boolean, marker: Boolean = true) {
        destPoint = p
        destName = name
        routeFoot = foot
        val map = parkMap
        if (map != null) {
            destMarker?.let { map.overlays.remove(it) }
            destMarker = null
            if (marker) {
                val m = Marker(map)
                m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                m.position = p
                m.title = name
                map.overlays.add(m)
                destMarker = m
            }
            map.controller.animateTo(p)
            map.invalidate()
        }
        routeTo(p, name, foot)
    }

    private fun routeTo(dest: GeoPoint, label: String, foot: Boolean) {
        val from = lastLoc
        val info = routeInfo
        if (from == null) {
            info?.visibility = View.VISIBLE
            info?.text = "Destination: $label · waiting for GPS to plan the route"
            return
        }
        info?.visibility = View.VISIBLE
        info?.text = "Planning route to $label…"
        thread {
            val r = try {
                MapsApi.route(from.latitude, from.longitude, dest.latitude, dest.longitude, foot)
            } catch (e: Exception) {
                null
            }
            runOnUiThread { showRoute(r, label) }
        }
    }

    private fun showRoute(r: RouteResult?, label: String) {
        val map = parkMap ?: return
        val info = routeInfo
        routeLine?.let { map.overlays.remove(it) }
        routeLine = null
        if (r == null || r.points.size < 2) {
            routeSteps = emptyList()
            info?.visibility = View.VISIBLE
            info?.text = "Could not plan a route to $label (check internet). Tap Navigate to open it in your maps app."
            map.invalidate()
            return
        }
        val line = Polyline(map)
        line.setPoints(r.points)
        line.outlinePaint.color = Palette.RED
        line.outlinePaint.strokeWidth = dpf(6f)
        map.overlays.add(minOf(1, map.overlays.size), line)
        routeLine = line
        routeSteps = r.steps
        val mins = Math.max(1, Math.round(r.durationS / 60.0).toInt())
        info?.visibility = View.VISIBLE
        info?.text = (if (r.foot) "Walking" else "Driving") + " · ${MapsApi.fmtDist(r.distanceM)} · about $mins min to $label"
        info?.let { Anim.slideDown(it) }
        map.post {
            try {
                map.zoomToBoundingBox(BoundingBox.fromGeoPoints(r.points), true, dp(48))
            } catch (e: Exception) {
            }
        }
        map.invalidate()
    }

    private fun showSteps() {
        if (routeSteps.isEmpty()) {
            toast("Search a place or tap Route to car first")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Directions to $destName")
            .setItems(routeSteps.mapIndexed { i, st -> "${i + 1}. $st" }.toTypedArray(), null)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun clearRoute() {
        val map = parkMap
        routeLine?.let { map?.overlays?.remove(it) }
        destMarker?.let { map?.overlays?.remove(it) }
        routeLine = null
        destMarker = null
        destPoint = null
        routeSteps = emptyList()
        routeInfo?.visibility = View.GONE
        map?.invalidate()
    }

    private fun startExternalNav() {
        val p = destPoint
        if (p == null) {
            toast("Choose a destination first")
            return
        }
        val url = String.format(
            Locale.US, "https://www.google.com/maps/dir/?api=1&destination=%.6f,%.6f&travelmode=%s",
            p.latitude, p.longitude, if (routeFoot) "walking" else "driving"
        )
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast("No maps app found")
        }
    }

    private fun carMarkerIcon(): BitmapDrawable? {
        return try {
            val src = BitmapFactory.decodeResource(resources, R.drawable.forthing_logo) ?: return null
            BitmapDrawable(resources, Bitmap.createScaledBitmap(src, dp(46), dp(46), true))
        } catch (e: Exception) {
            null
        }
    }

    private fun refreshParking(center: Boolean) {
        val map = parkMap ?: return
        val lat = RadarPrefs.parkLat(this)
        val lon = RadarPrefs.parkLon(this)
        if (lat != null && lon != null) {
            val gp = GeoPoint(lat, lon)
            val m = parkMarker ?: Marker(map).also {
                it.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                it.title = "My Forthing – long-press and drag to adjust"
                it.isDraggable = true
                carMarkerIcon()?.let { d -> it.icon = d }
                it.setOnMarkerDragListener(object : Marker.OnMarkerDragListener {
                    override fun onMarkerDrag(marker: Marker?) {}
                    override fun onMarkerDragStart(marker: Marker?) {}
                    override fun onMarkerDragEnd(marker: Marker?) {
                        val p = marker?.position ?: return
                        RadarPrefs.movePark(this@MainActivity, p.latitude, p.longitude)
                        toast("Parking position updated")
                        updateParkInfo()
                    }
                })
                map.overlays.add(it)
                parkMarker = it
            }
            m.position = gp
            if (center) map.controller.setCenter(gp)
        } else {
            parkMarker?.let { map.overlays.remove(it) }
            parkMarker = null
            val l = lastLoc
            if (center && l != null) map.controller.setCenter(GeoPoint(l.latitude, l.longitude))
        }
        map.invalidate()
        updateParkInfo()
    }

    private fun updateParkInfo() {
        val info = parkInfo ?: return
        val lat = RadarPrefs.parkLat(this)
        val lon = RadarPrefs.parkLon(this)
        if (lat == null || lon == null) {
            info.text = "No parking saved yet. Tap SAVE MY CAR HERE when you park."
            return
        }
        val l = lastLoc
        val since = dateFmt.format(Date(RadarPrefs.parkTime(this)))
        if (l == null) {
            info.text = "Parked $since"
            return
        }
        val res = FloatArray(2)
        Location.distanceBetween(l.latitude, l.longitude, lat, lon, res)
        val dirs = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val dir = dirs[(((res[1] + 360f + 22.5f) % 360f) / 45f).toInt() % 8]
        val d = if (res[0] >= 1000f) String.format(Locale.US, "%.1f km", res[0] / 1000f) else "${res[0].toInt()} m"
        info.text = "Your car is $d away · $dir\nParked $since"
    }

    private fun saveParking() {
        val l = lastLoc
        if (l == null) {
            toast("Waiting for GPS…")
            return
        }
        setParkAt(l.latitude, l.longitude, "Parking saved 🅿")
    }

    private fun walkToCar() {
        val lat = RadarPrefs.parkLat(this)
        val lon = RadarPrefs.parkLon(this)
        if (lat == null || lon == null) {
            toast("Save your parking location first")
            return
        }
        val l = lastLoc
        val res = FloatArray(1)
        if (l != null) Location.distanceBetween(l.latitude, l.longitude, lat, lon, res)
        val foot = l == null || res[0] < 2500f
        setDestination(GeoPoint(lat, lon), "My Forthing", foot, false)
    }

    private fun shareParking() {
        val lat = RadarPrefs.parkLat(this)
        val lon = RadarPrefs.parkLon(this)
        if (lat == null || lon == null) {
            toast("Save your parking location first")
            return
        }
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, String.format(Locale.US, "My Forthing is parked here: https://maps.google.com/?q=%.6f,%.6f", lat, lon))
        startActivity(Intent.createChooser(i, "Share parking location"))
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
        if (m == CamMode.SELFIE && !gate("selfie_camera")) return
        if (m == CamMode.DUAL && !gate("dual_camera")) return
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
            cam.start(allowedMode(Prefs.mode(this)))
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
        val spd = Ui.text(this, "-- km/h · GPS", 14f, Color.WHITE, true)
        spd.background = Ui.bg(this, Color.argb(150, 0, 0, 0), 10)
        spd.setPadding(dp(8), dp(3), dp(8), dp(3))
        dvrSpeed = spd
        frame.addView(spd, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply { setMargins(0, dp(10), dp(10), 0) })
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
        r2.addView(Ui.button(this, "DVR check", Palette.SURFACE2, Palette.TEXT) { runDiagnostics() }, Ui.weight(this))
        list.addView(r2, Ui.lp(this, 0, 10))

        val sd = Ui.card(this)
        section(sd, "DVR SD card")
        sd.addView(Ui.text(this, "Browse and download recordings saved on the car DVR. Erasing stays locked until the DVR confirms it accepts the command.", 12f, Palette.MUTED))
        val sdStatus = Ui.text(this, "", 12f, Palette.TEXT)
        val sdList = Ui.column(this)
        sd.addView(Ui.button(this, "Scan DVR recordings", Palette.SURFACE2, Palette.RED_LIGHT) { scanSd(sdStatus, sdList) }, Ui.lp(this, 10, 8))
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
        logCard.addView(Ui.button(this, "Share log", Palette.SURFACE2, Palette.TEXT) { shareLog() }, Ui.lp(this, 10, 0))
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
        if (!gate("dvr_live")) return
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
        if (!gate("dvr_sd")) return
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
        c.addView(Ui.text(this, (if (locked) "🔒 " else "") + f.name, 13f, Palette.TEXT, true))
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
        about.addView(logo, LinearLayout.LayoutParams(dp(60), dp(60)))
        logo.setOnClickListener {
            val now = System.currentTimeMillis()
            logoTaps = if (now - lastLogoTap < 1500L) logoTaps + 1 else 1
            lastLogoTap = now
            if (logoTaps in 4..6) toast("${7 - logoTaps} more taps…")
            if (logoTaps >= 7) {
                logoTaps = 0
                openDevCenter()
            }
        }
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
        val plan = Ui.text(this, "Plan: ${Remote.tierLabel()}", 14f, Palette.RED_LIGHT, true)
        plan.gravity = Gravity.CENTER
        about.addView(plan, Ui.lp(this, 10, 2))
        val did = Ui.text(this, "Device ID: ${Remote.deviceId()}  (tap to copy)", 10f, Palette.MUTED)
        did.gravity = Gravity.CENTER
        did.setOnClickListener { DevCenter.copyDeviceId(this) }
        about.addView(did)
        if (Remote.allowed("themes")) {
            val names = Palette.ACCENTS
            about.addView(Ui.text(this, "My accent colour", 12f, Palette.MUTED), Ui.lp(this, 10, 4))
            about.addView(choiceRow(listOf("Red", "Orange", "Blue", "Gold", "Green"), names.indexOf(Remote.accent(this)).coerceAtLeast(0)) { i ->
                Remote.setMyAccent(this, names[i])
                Palette.applyAccent(Remote.accent(this))
                handler.postDelayed({ recreateUi() }, 250L)
            }, Ui.lp(this, 0, 0))
        }
        list.addView(about, Ui.lp(this, 0, 12))

        val ap = Ui.card(this)
        section(ap, "Appearance")
        ap.addView(choiceRow(listOf("Dark", "Light", "System"), Prefs.theme(this)) { i ->
            Prefs.setTheme(this, i)
            applyAppearance()
            handler.postDelayed({ recreateUi() }, 250L)
        }, Ui.lp(this, 4, 0))
        list.addView(ap, Ui.lp(this, 0, 12))

        val rd = Ui.card(this)
        section(rd, "Radar & speed bumps")
        rd.addView(Ui.text(this, "Alerts", 12f, Palette.MUTED))
        rd.addView(choiceRow(listOf("On", "Muted"), if (RadarPrefs.alerts(this)) 0 else 1) { i -> RadarPrefs.setAlerts(this, i == 0) }, Ui.lp(this, 4, 10))
        rd.addView(Ui.text(this, "Voice language", 12f, Palette.MUTED))
        rd.addView(choiceRow(listOf("English", "العربية"), if (RadarPrefs.arabic(this)) 1 else 0) { i ->
            RadarPrefs.setArabic(this, i == 1)
            radar.say(if (i == 1) "تم تفعيل التنبيهات بالعربية" else "English radar alerts on")
        }, Ui.lp(this, 4, 10))
        rd.addView(Ui.text(this, "Warning distance", 12f, Palette.MUTED))
        val dists = listOf(300, 500, 700, 1000, 1500)
        rd.addView(choiceRow(listOf("300", "500", "700", "1000", "1500 m"), dists.indexOf(RadarPrefs.distance(this))) { i -> RadarPrefs.setDistance(this, dists[i]) }, Ui.lp(this, 4, 10))
        rd.addView(Ui.text(this, "Speed-bump warnings", 12f, Palette.MUTED))
        rd.addView(choiceRow(listOf("On", "Off"), if (RadarPrefs.bumps(this)) 0 else 1) { i -> RadarPrefs.setBumps(this, i == 0) }, Ui.lp(this, 4, 10))
        rd.addView(Ui.text(this, radar.status + "\nFixed cameras & speed bumps you report are shared live on OpenStreetMap (#ForthingDashCam). Camera data © OpenStreetMap contributors, ODbL.", 11f, Palette.MUTED))
        val rr = Ui.row(this)
        rr.addView(Ui.button(this, "Refresh live data", Palette.SURFACE2, Palette.TEXT) {
            radar.refreshNow(lastLoc)
            toast("Refreshing live radar data…")
        }, Ui.weight(this))
        rr.addView(Ui.button(this, "My reports", Palette.SURFACE2, Palette.TEXT) { showMyReports() }, Ui.weight(this))
        rd.addView(rr, Ui.lp(this, 10, 6))
        val rr2 = Ui.row(this)
        rr2.addView(Ui.button(this, "Retry uploads", Palette.SURFACE2, Palette.TEXT) {
            radar.flushPending(true) { res -> toast(if (res.isEmpty()) "Nothing waiting to upload" else res.values.last()) }
        }, Ui.weight(this))
        rr2.addView(Ui.button(this, "Clear all my reports", Palette.SURFACE2, Palette.MUTED) {
            AlertDialog.Builder(this)
                .setTitle("Delete all my reports?")
                .setMessage("They will be removed from this phone and from the Forthing cloud.")
                .setPositiveButton("Delete all") { _, _ -> radar.clearMyReports { msg -> toast(msg) } }
                .setNegativeButton("Cancel", null)
                .show()
        }, Ui.weight(this))
        rd.addView(rr2, Ui.lp(this, 0, 6))
        rd.addView(iconButton(LineIcon.RADAR, "Open Radarbot alongside Forthing", Palette.SURFACE2, Palette.RED_LIGHT) { launchRadarbot() }, Ui.lp(this, 4, 0))
        list.addView(rd, Ui.lp(this, 0, 12))

        val cs = Ui.card(this)
        section(cs, "Forthing cloud")
        cs.addView(Ui.text(this, (if (Remote.configured) "Built-in Forthing cloud is active. " else "This build has no cloud keys. ") +
            "Leave the fields below EMPTY to use it – only fill them for a different Supabase server.", 11f, Palette.MUTED))
        cs.addView(Ui.button(this, "Test cloud connection", Palette.SURFACE2, Palette.TEXT) {
            toast("Testing cloud…")
            thread {
                val r = Remote.selfTest()
                runOnUiThread {
                    AlertDialog.Builder(this).setTitle("Cloud check").setMessage(r).setPositiveButton("OK", null).show()
                }
            }
        }, Ui.lp(this, 8, 4))
        cs.addView(Ui.button(this, "Use built-in Forthing cloud (reset)", Palette.SURFACE2, Palette.MUTED) {
            RadarPrefs.clearCustomServer(this)
            radar.refreshNow(lastLoc)
            toast("Using the built-in Forthing cloud")
            refreshTab()
        }, Ui.lp(this, 0, 8))
        val urlIn = EditText(this)
        urlIn.hint = "https://xxxx.supabase.co"
        urlIn.setText(RadarPrefs.customUrl(this))
        urlIn.setTextColor(Palette.TEXT)
        urlIn.setHintTextColor(Palette.MUTED)
        urlIn.textSize = 13f
        val keyIn = EditText(this)
        keyIn.hint = "anon public key"
        keyIn.setText(RadarPrefs.customKey(this))
        keyIn.setTextColor(Palette.TEXT)
        keyIn.setHintTextColor(Palette.MUTED)
        keyIn.textSize = 13f
        cs.addView(urlIn)
        cs.addView(keyIn)
        cs.addView(Ui.button(this, "Save server", Palette.SURFACE2, Palette.TEXT) {
            RadarPrefs.setServer(this, urlIn.text.toString(), keyIn.text.toString())
            radar.refreshNow(lastLoc)
            toast("Community server saved")
        }, Ui.lp(this, 8, 0))
        list.addView(cs, Ui.lp(this, 0, 12))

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
        section(vc, "Voice commands")
        vc.addView(Ui.text(this,
            "Tap the red mic, then say:\n• \"Start recording\" / \"Stop recording\"\n• \"Rear camera\" / \"Selfie\" / \"Dual camera\"\n• \"Live DVR\"\n• \"Report radar\" / \"Report bump\" / \"Mobile radar\"\n• \"Save parking\" / \"Where is my car\"\n• \"Dashboard\" / \"Clips\" / \"Settings\"\nArabic: سجل، وقف، رادار، مطب، اركن، عربيتي فين، الرئيسية",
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
        if (!gate("voice")) return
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
            has(s, "bump", "مطب") -> reportHazard(HazardType.BUMP)
            has(s, "mobile radar", "رادار متحرك") -> reportHazard(HazardType.MOBILE)
            has(s, "report radar", "radar here", "بلغ رادار", "رادار") -> reportHazard(HazardType.CAMERA)
            has(s, "save parking", "park here", "اركن", "حفظ الركنة") -> saveParking()
            has(s, "where is my car", "find my car", "my car", "parking", "عربيتي", "العربية فين") -> showTab(TAB_PARK)
            has(s, "stop", "وقف", "اوقف", "إيقاف") -> {
                if (cam.recording) toggleRecord() else stopLive()
            }
            has(s, "start", "record", "سجل", "تسجيل", "ابدأ") -> {
                if (!cam.recording) toggleRecord()
            }
            has(s, "selfie", "front", "سيلفي", "امامي", "أمامي") -> {
                setMode(CamMode.SELFIE)
                showTab(TAB_CAMERA)
            }
            has(s, "dual", "both", "مزدوج", "الاثنين") -> {
                setMode(CamMode.DUAL)
                showTab(TAB_CAMERA)
            }
            has(s, "rear", "back", "خلفي", "الخلفية") -> {
                setMode(CamMode.REAR)
                showTab(TAB_CAMERA)
            }
            has(s, "dvr", "live", "car camera", "كاميرا العربية", "كاميرا السيارة", "مباشر", "الكاميرا") -> {
                showTab(TAB_DVR)
                smartConnect()
            }
            has(s, "radarbot") -> launchRadarbot()
            has(s, "clip", "video", "فيديو", "الفيديوهات", "تسجيلات") -> showTab(TAB_CLIPS)
            has(s, "setting", "اعدادات", "الإعدادات") -> showTab(TAB_SETTINGS)
            has(s, "dashboard", "home", "الرئيسية", "العداد") -> showTab(TAB_DRIVE)
            else -> toast("Command not recognised – try \"report radar\" or \"start recording\"")
        }
    }

    // ------------------------------------------------------------------ V8 developer control

    private fun gate(key: String): Boolean {
        if (Remote.allowed(key)) return true
        val premium = Remote.mode(key) == Remote.PREMIUM
        AlertDialog.Builder(this)
            .setTitle(if (premium) "👑 Premium feature" else "Feature not available")
            .setMessage(
                if (premium) "${Features.label(key)} is part of Forthing Premium.\n\nSend your Device ID to the developer to activate it:\n${Remote.deviceId()}"
                else "${Features.label(key)} is switched off by the developer for now."
            )
            .setPositiveButton("OK", null)
            .apply { if (premium) setNeutralButton("Copy Device ID") { _, _ -> DevCenter.copyDeviceId(this@MainActivity) } }
            .show()
        return false
    }

    private fun allowedMode(m: CamMode): CamMode = when {
        m == CamMode.DUAL && !Remote.allowed("dual_camera") -> CamMode.REAR
        m == CamMode.SELFIE && !Remote.allowed("selfie_camera") -> CamMode.REAR
        else -> m
    }

    private fun announcementCard(): View? {
        val text = Remote.announcement
        if (text.isBlank()) return null
        val c = Ui.card(this, 12)
        val warn = Remote.announcementWarning
        c.background = Ui.bg(this, if (warn) Palette.AMBER else Palette.SURFACE2, 16, if (warn) 0 else Palette.RED)
        val t = Ui.text(this, (if (warn) "⚠ " else "📢 ") + text, 13f, if (warn) Color.BLACK else Palette.TEXT, true)
        c.addView(t)
        return c
    }

    private fun recreateUi() {
        applyAppearance()
        root.setBackgroundColor(Palette.BG)
        routeLine = null
        destMarker = null
        routeInfo = null
        searchIn = null
        dvrSpeed = null
        camView = null
        dvrView = null
        parkView = null
        myOverlay?.disableMyLocation()
        parkMap?.onDetach()
        parkMap = null
        parkMarker = null
        root.removeAllViews()
        navItems.clear()
        navIcons.clear()
        val shell = Ui.column(this)
        shell.addView(buildHeader(), LinearLayout.LayoutParams(MATCH, WRAP))
        content = FrameLayout(this)
        shell.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        shell.addView(buildNav(), LinearLayout.LayoutParams(MATCH, WRAP))
        root.addView(shell, FrameLayout.LayoutParams(MATCH, MATCH))
        ViewCompat.setOnApplyWindowInsetsListener(shell) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(shell)
        (mainPreview.parent as? ViewGroup)?.removeView(mainPreview)
        (pipPreview.parent as? ViewGroup)?.removeView(pipPreview)
        val t = if (tab == TAB_DEV || tab < 0) TAB_DRIVE else tab
        tab = -1
        showTab(t)
    }

    private fun onRemoteChanged() {
        checkUpdateRequired()
        if (cam.mode != allowedMode(cam.mode) && hasPerm(Manifest.permission.CAMERA)) cam.start(allowedMode(cam.mode))
        if (tab == TAB_DEV) return
        if (tab == TAB_DVR && dvrLive) return
        if (cam.recording && tab == TAB_CAMERA) return
        recreateUi()
    }

    private fun checkUpdateRequired() {
        if (Remote.minVersionCode <= BuildConfig.VERSION_CODE || Remote.adminUnlocked) {
            updateDialog?.dismiss()
            updateDialog = null
            return
        }
        if (updateDialog?.isShowing == true) return
        val url = Remote.updateUrl
        val b = AlertDialog.Builder(this)
            .setTitle("Update required")
            .setMessage("A new version of Forthing Dash-Cam is required. Please install the latest version to continue.")
            .setCancelable(false)
        if (url.isNotBlank()) {
            b.setPositiveButton("Download update") { _, _ ->
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
                updateDialog = null
                handler.postDelayed({ checkUpdateRequired() }, 1000L)
            }
        }
        b.setNegativeButton("Close app") { _, _ -> finish() }
        updateDialog = b.show()
    }

    private fun openDevCenter() {
        val dc = devCenter ?: DevCenter(this, {
            Palette.applyAccent(Remote.accent(this))
            tab = -1
            recreateUi()
        }, {
            onRemoteChanged()
        }).also { devCenter = it }
        if (tab == TAB_DVR) stopLive()
        tab = TAB_DEV
        navItems.forEachIndexed { idx, item ->
            item.background = null
            (item.getChildAt(1) as TextView).setTextColor(Palette.MUTED)
            navIcons[idx].tint = Palette.MUTED
            navIcons[idx].setActive(false)
        }
        val v = dc.view()
        content.removeAllViews()
        (v.parent as? ViewGroup)?.removeView(v)
        content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        Anim.enter(v)
    }
}

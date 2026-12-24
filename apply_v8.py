"""Turns the Forthing Dash-Cam 7.1 source in the repository into 8.0.0 (Developer Edition) at build time."""
from pathlib import Path
import re, sys

ROOT = Path("forthing-app")
SRC = ROOT / "src/main/java/com/forthing/dashcam"
MAIN = SRC / "MainActivity.kt"
RADAR = SRC / "Radar.kt"
GRADLE = ROOT / "build.gradle.kts"


def fail(msg):
    print("::error::" + msg)
    sys.exit(1)


def rep(text, old, new, name, count=1):
    n = text.count(old)
    if n < 1:
        fail(f"V7.1 anchor not found ({name}). Upload the V7.1 MainActivity.kt / Radar.kt / build.gradle.kts first.")
    if count == 1 and n > 1:
        fail(f"Anchor '{name}' found {n} times – refusing an unsafe patch")
    return text.replace(old, new)


m = MAIN.read_text(encoding="utf-8")
if "Remote.init(this)" in m:
    print("MainActivity already V8 – skipping")
else:
    m = rep(m, "        const val TAB_SETTINGS = 5\n", "        const val TAB_SETTINGS = 5\n        const val TAB_DEV = 99\n", "tab constants")
    m = rep(m, "    private var lastLoc: Location? = null\n", """    private var lastLoc: Location? = null

    // V8 developer control
    private var devCenter: DevCenter? = null
    private var logoTaps = 0
    private var lastLogoTap = 0L
    private var updateDialog: AlertDialog? = null
    private val syncLoop = object : Runnable {
        override fun run() {
            Remote.sync { changed -> if (changed) onRemoteChanged() }
            handler.postDelayed(this, 60_000L)
        }
    }
""", "fields")
    m = rep(m, '        osm.osmdroidTileCache = File(cacheDir, "osm/tiles")\n',
            '        osm.osmdroidTileCache = File(cacheDir, "osm/tiles")\n        Remote.init(this)\n        Palette.applyAccent(Remote.accent(this))\n', "onCreate init")
    m = rep(m, "        handler.post(tick)\n    }\n",
            "        handler.post(tick)\n        handler.postDelayed(syncLoop, 1500L)\n        checkUpdateRequired()\n    }\n", "onCreate end")
    m = rep(m, "        parkMap?.onResume()\n    }\n",
            "        parkMap?.onResume()\n        Remote.sync { changed -> if (changed) onRemoteChanged() }\n    }\n", "onResume")
    m = rep(m, "    override fun onStop() {\n", "    override fun onStop() {\n        devCenter?.lock()\n", "onStop")
    m = rep(m, "cam.start(Prefs.mode(this))", "cam.start(allowedMode(Prefs.mode(this)))", "camera start", count=2)
    m = rep(m, "        radar.check(location)\n        updateParkInfo()\n",
            "        if (Remote.allowed(\"radar_alerts\")) radar.check(location) else applyAlert(null)\n        updateParkInfo()\n", "radar gate")
    m = rep(m, "    private fun reportHazard(type: String) {\n",
            "    private fun reportHazard(type: String) {\n        if (!gate(\"live_reports\")) return\n        if (type == HazardType.MOBILE && !gate(\"mobile_reports\")) return\n", "report gate")
    m = rep(m, "        if (i == tab) return\n        if (tab == TAB_DVR && i != TAB_DVR) {\n",
            "        if (i == tab) return\n        if (i == TAB_PARK && !gate(\"parking\")) return\n        if (tab == TAB_DEV) devCenter?.lock()\n        if (tab == TAB_DVR && i != TAB_DVR) {\n", "showTab gate")
    m = rep(m, "    private fun setMode(m: CamMode) {\n",
            "    private fun setMode(m: CamMode) {\n        if (m == CamMode.SELFIE && !gate(\"selfie_camera\")) return\n        if (m == CamMode.DUAL && !gate(\"dual_camera\")) return\n", "setMode gate")
    m = rep(m, "    private fun smartConnect() {\n", "    private fun smartConnect() {\n        if (!gate(\"dvr_live\")) return\n", "dvr gate")
    m = rep(m, "    private fun scanSd(status: TextView, box: LinearLayout) {\n",
            "    private fun scanSd(status: TextView, box: LinearLayout) {\n        if (!gate(\"dvr_sd\")) return\n", "sd gate")
    m = rep(m, "    private fun startVoice() {\n", "    private fun startVoice() {\n        if (!gate(\"voice\")) return\n", "voice gate")
    m = rep(m, '        list.tag = "stagger"\n\n        val hero = FrameLayout(this)\n',
            '        list.tag = "stagger"\n        announcementCard()?.let { list.addView(it, Ui.lp(this, 0, 10)) }\n\n        val hero = FrameLayout(this)\n', "announcement")
    m = rep(m, "        about.addView(logo, LinearLayout.LayoutParams(dp(88), dp(88)))\n",
            """        about.addView(logo, LinearLayout.LayoutParams(dp(88), dp(88)))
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
""", "logo taps")
    m = rep(m, "        about.addView(dev, Ui.lp(this, 6, 0))\n",
            """        about.addView(dev, Ui.lp(this, 6, 0))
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
""", "plan info")
    extra = '''
    // ------------------------------------------------------------------ V8 developer control

    private fun gate(key: String): Boolean {
        if (Remote.allowed(key)) return true
        val premium = Remote.mode(key) == Remote.PREMIUM
        AlertDialog.Builder(this)
            .setTitle(if (premium) "👑 Premium feature" else "Feature not available")
            .setMessage(
                if (premium) "${Features.label(key)} is part of Forthing Premium.\\n\\nSend your Device ID to the developer to activate it:\\n${Remote.deviceId()}"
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
        Palette.applyAccent(Remote.accent(this))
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
'''
    idx = m.rstrip().rfind("}")
    m = m[:idx].rstrip() + "\n" + extra
    MAIN.write_text(m, encoding="utf-8")
    print("MainActivity upgraded to V8")

r = RADAR.read_text(encoding="utf-8")
if "BuildConfig.SUPABASE_URL" not in r:
    r = rep(r, '''    fun serverUrl(c: Context): String = sp(c).getString("server_url", "") ?: ""
    fun serverKey(c: Context): String = sp(c).getString("server_key", "") ?: ""''', '''    fun serverUrl(c: Context): String {
        val own = sp(c).getString("server_url", "") ?: ""
        return if (own.isNotBlank()) own else BuildConfig.SUPABASE_URL
    }
    fun serverKey(c: Context): String {
        val own = sp(c).getString("server_key", "") ?: ""
        return if (own.isNotBlank()) own else BuildConfig.SUPABASE_ANON_KEY
    }''', "radar server")
    RADAR.write_text(r, encoding="utf-8")
    print("Radar uses the Forthing cloud for live mobile reports")

g = GRADLE.read_text(encoding="utf-8")
g, n1 = re.subn(r"versionCode\s*=\s*\d+", "versionCode = 80", g, count=1)
g, n2 = re.subn(r'versionName\s*=\s*"[^"]+"', 'versionName = "8.0.0"', g, count=1)
if n1 != 1 or n2 != 1:
    fail("version lines not found in build.gradle.kts")
if "SUPABASE_URL" not in g:
    g = rep(g, '        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }\n', '''        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        val supaUrl = (System.getenv("FORTHING_SUPABASE_URL") ?: "").trim().trimEnd('/')
        val supaKey = (System.getenv("FORTHING_SUPABASE_ANON_KEY") ?: "").trim()
        buildConfigField("String", "SUPABASE_URL", "\\"" + supaUrl + "\\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\\"" + supaKey + "\\"")
''', "gradle ndk")
if "androidx.biometric" not in g:
    g = rep(g, '    implementation("org.osmdroid:osmdroid-android:6.1.18")\n',
            '    implementation("org.osmdroid:osmdroid-android:6.1.18")\n    implementation("androidx.biometric:biometric:1.1.0")\n', "gradle deps")
GRADLE.write_text(g, encoding="utf-8")
print("Gradle: 8.0.0, biometric, cloud keys")
print("Forthing Dash-Cam V8 Developer Edition applied")

package com.forthing.dashcam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.*
import android.graphics.drawable.GradientDrawable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** V7 offline Egypt camera alerts, parking location and local reports. */
class RadarActivity : Activity(), LocationListener, TextToSpeech.OnInitListener {
    private data class Poi(val id: String, val lat: Double, val lon: Double, val type: String, val limit: Int?, val heading: Float? = null)
    private val fixed = mutableListOf<Poi>()
    private val reports = mutableListOf<Poi>()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var lm: LocationManager
    private var loc: Location? = null
    private var tts: TextToSpeech? = null
    private var ready = false
    private var voiceArabic = false
    private var distance = 700
    private var alertEnabled = true
    private var nearest: Poi? = null
    private val announced = mutableMapOf<String, Long>()
    private lateinit var status: TextView
    private lateinit var nearestText: TextView
    private lateinit var parkedText: TextView
    private lateinit var speedText: TextView
    private lateinit var root: LinearLayout
    private val bg = Color.rgb(9, 10, 14)
    private val red = Color.rgb(225, 6, 0)
    private val panel = Color.rgb(26, 27, 33)
    private val prefs by lazy { getSharedPreferences("v7_radar", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        distance = prefs.getInt("distance", 700)
        voiceArabic = prefs.getBoolean("arabic", false)
        alertEnabled = prefs.getBoolean("alerts", true)
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        tts = TextToSpeech(this, this)
        loadFixed()
        loadReports()
        makeUi()
        startGps()
    }

    private fun shape(color: Int, radius: Float = 18f): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = radius * resources.displayMetrics.density
    }
    private fun dp(x: Int) = (x * resources.displayMetrics.density).toInt()
    private fun text(s: String, size: Float = 14f, color: Int = Color.WHITE, bold: Boolean = false): TextView = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun button(s: String, action: () -> Unit): TextView = text(s, 14f, Color.WHITE, true).apply {
        gravity = Gravity.CENTER; background = shape(red, 14f); setPadding(dp(10), dp(13), dp(10), dp(13))
        setOnClickListener { animate().scaleX(.94f).scaleY(.94f).setDuration(100).withEndAction {
            animate().scaleX(1f).scaleY(1f).setDuration(180).start(); action()
        }.start() }
    }
    private fun addCard(title: String, vararg views: android.view.View) {
        val box = LinearLayout(this).apply { orientation = 1; background = shape(panel); setPadding(dp(16),dp(14),dp(16),dp(14)) }
        box.addView(text(title, 17f, Color.WHITE, true))
        views.forEach { v -> box.addView(v, LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(10) }) }
        root.addView(box, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(12) })
    }
    private fun makeUi() {
        root = LinearLayout(this).apply { orientation = 1; setPadding(dp(16),dp(14),dp(16),dp(30)) }
        val sc = ScrollView(this).apply { setBackgroundColor(bg); addView(root) }
        setContentView(sc)
        val head = text("FORTHING  /  RADAR 7", 24f, Color.WHITE, true)
        head.letterSpacing = .10f
        root.addView(head)
        root.addView(text("Egypt offline safety alerts  •  © OpenStreetMap contributors", 11f, Color.LTGRAY), LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(18) })
        speedText = text("GPS: acquiring signal", 17f)
        nearestText = text("No nearby mapped cameras", 16f)
        status = text("${fixed.size} mapped cameras loaded  •  ${reports.size} local reports", 12f, Color.LTGRAY)
        addCard("SPEED & SAFETY", speedText, nearestText, status)
        val distances = listOf(300, 500, 700, 1000, 1500)
        val d = Spinner(this)
        d.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, distances.map { "$it metres" })
        d.setSelection(distances.indexOf(distance).coerceAtLeast(0))
        d.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                distance = distances[position]; prefs.edit().putInt("distance", distance).apply()
            }
        }
        val language = button(if (voiceArabic) "Voice: Arabic / العربية" else "Voice: English") {
            voiceArabic = !voiceArabic; prefs.edit().putBoolean("arabic",voiceArabic).apply()
            languageUpdate(); refreshUi()
        }
        val alerts = button(if (alertEnabled) "Alerts ON" else "Alerts OFF") {
            alertEnabled = !alertEnabled; prefs.edit().putBoolean("alerts",alertEnabled).apply(); refreshUi()
        }
        addCard("WARNING SETTINGS", d, language, alerts)
        parkedText = text("No saved parking location", 14f)
        val save = button("Save my parking position") { saveParked() }
        val navigate = button("Walk back to my car") { navigateParked() }
        val share = button("Share parking coordinates") { shareParked() }
        val clear = button("Clear saved parking location") { prefs.edit().remove("park_lat").remove("park_lon").remove("park_time").apply(); refreshUi() }
        addCard("FIND MY CAR", parkedText, save, navigate, share, clear)
        val radar = button("Report radar at my location") { report("radar") }
        val bump = button("Report speed bump at my location") { report("bump") }
        val hazard = button("Report road hazard at my location") { report("hazard") }
        val remove = button("Clear my local reports") { reports.clear(); persistReports(); refreshUi() }
        addCard("LOCAL ROAD REPORTS", text("Reports are saved on this phone only. They are not live community reports.",12f,Color.LTGRAY), radar, bump, hazard, remove)
        val launch = button("Open Radarbot for live community reports") { launchRadarbot() }
        addCard("RADARBOT COMPANION", text("Radarbot runs separately and provides its own live alerts. No Radarbot database is copied.",12f,Color.LTGRAY), launch)
        refreshUi()
    }
    private fun refreshUi() {
        val lat = prefs.getString("park_lat",null)
        val lon = prefs.getString("park_lon",null)
        parkedText.text = if (lat == null || lon == null) "No saved parking location" else "Parked: $lat, $lon\n${java.util.Date(prefs.getLong("park_time",0))}"
        status.text = "${fixed.size} mapped cameras  •  ${reports.size} personal reports  •  ${if (alertEnabled) "alerts enabled" else "muted"}"
        // The controls are rebuilt when a language/alert toggle changes to update their labels.
    }
    private fun languageUpdate() {
        tts?.language = if (voiceArabic) Locale("ar", "EG") else Locale.US
    }
    private fun loadFixed() {
        try {
            assets.open("egypt_speed_cameras.csv").bufferedReader().use { reader ->
                val head = reader.readLine()?.split(',') ?: return
                val latIdx = head.indexOf("latitude"); val lonIdx = head.indexOf("longitude")
                val idIdx = head.indexOf("id"); val limitIdx = head.indexOf("maxspeed")
                val typeIdx = head.indexOf("type")
                if (latIdx < 0 || lonIdx < 0) return
                reader.forEachLine { line ->
                    val v = parseCsv(line)
                    if (v.size > maxOf(latIdx,lonIdx)) {
                        val lat=v[latIdx].toDoubleOrNull(); val lon=v[lonIdx].toDoubleOrNull()
                        if (lat!=null && lon!=null && lat in 21.0..32.0 && lon in 24.0..37.0) {
                            val limit = if (limitIdx in v.indices) Regex("\\d+").find(v[limitIdx])?.value?.toIntOrNull() else null
                            fixed.add(Poi(if (idIdx in v.indices) v[idIdx] else "osm_${fixed.size}",lat,lon,
                                if (typeIdx in v.indices) v[typeIdx] else "camera",limit))
                        }
                    }
                }
            }
        } catch (_: Exception) { }
    }
    private fun parseCsv(line: String): List<String> {
        val out= mutableListOf<String>(); val b=StringBuilder(); var quoted=false; var i=0
        while(i<line.length) {
            val c=line[i]
            if(c=='"') { if(quoted && i+1<line.length && line[i+1]=='"') { b.append('"');i++ } else quoted=!quoted }
            else if(c==',' && !quoted) {out.add(b.toString());b.setLength(0)} else b.append(c)
            i++
        }
        out.add(b.toString());return out
    }
    private fun loadReports() {
        try { val arr=JSONArray(prefs.getString("reports","[]"))
            for(i in 0 until arr.length()) {val j=arr.getJSONObject(i); reports.add(Poi(j.getString("id"),j.getDouble("lat"),j.getDouble("lon"),j.getString("type"),null))}
        } catch (_: Exception) { }
    }
    private fun persistReports() {
        val arr=JSONArray(); reports.forEach { arr.put(JSONObject().put("id",it.id).put("lat",it.lat).put("lon",it.lon).put("type",it.type)) }
        prefs.edit().putString("reports",arr.toString()).apply()
    }
    @SuppressLint("MissingPermission")
    private fun startGps() {
        if(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),77);return
        }
        try {lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,1500L,5f,this)
            loc=lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            loc?.let { onLocationChanged(it) }
        } catch (e:Exception) {status.text="GPS unavailable: ${e.message}"}
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==77 && grantResults.firstOrNull()==PackageManager.PERMISSION_GRANTED) startGps()
    }
    override fun onLocationChanged(location: Location) {
        loc=location
        val speed=if(location.hasSpeed()) (location.speed*3.6).toInt() else 0
        speedText.text="GPS speed: $speed km/h   ±${location.accuracy.toInt()} m"
        val candidates=(fixed+reports).map { p ->
            val result=FloatArray(1);Location.distanceBetween(location.latitude,location.longitude,p.lat,p.lon,result)
            p to result[0]
        }.filter { (p,d) -> d <= distance && isAhead(location,p) }.sortedBy {it.second}
        val closest=candidates.firstOrNull()
        nearest=closest?.first
        nearestText.text=if(closest==null) "No mapped camera within $distance m" else {
            val p=closest.first
            val limit=if(p.limit!=null) " • mapped limit ${p.limit} km/h" else ""
            "${p.type.uppercase()} ahead ${closest.second.toInt()} m$limit"
        }
        if(alertEnabled && closest!=null && location.accuracy<=75f) {
            val (p,d)=closest
            val now=System.currentTimeMillis()
            if(now-(announced[p.id]?:0L)>120_000L) {
                announced[p.id]=now
                val over=p.limit!=null && speed>p.limit
                val phrase=if(voiceArabic) "تحذير، ${if(p.type=="bump") "مطب" else "رادار"} على بعد ${d.toInt()} متر. ${if(over) "خفف السرعة" else "التزم بالسرعة المحددة"}"
                    else "${if(p.type=="bump") "Speed bump" else "Speed camera"} ahead in ${d.toInt()} metres. ${if(over) "Slow down to the posted speed limit." else "Follow the posted speed limit."}"
                tts?.speak(phrase,TextToSpeech.QUEUE_FLUSH,null,"radar_${p.id}")
                nearestText.setTextColor(red)
                nearestText.animate().scaleX(1.05f).scaleY(1.05f).setDuration(250).withEndAction {
                    nearestText.animate().scaleX(1f).scaleY(1f).setDuration(300).start()
                }.start()
            }
        }
    }
    private fun isAhead(l:Location,p:Poi):Boolean {
        if(!l.hasBearing() || l.speed<2.5f) return true
        val r=FloatArray(2);Location.distanceBetween(l.latitude,l.longitude,p.lat,p.lon,r)
        val delta=abs(((r[1]-l.bearing+540f)%360f)-180f)
        return delta<=65f
    }
    private fun saveParked() {
        val l=loc ?: run {Toast.makeText(this,"Wait for GPS",Toast.LENGTH_SHORT).show();return}
        if(l.accuracy>75f) {Toast.makeText(this,"Wait for a more accurate GPS fix",Toast.LENGTH_SHORT).show();return}
        prefs.edit().putString("park_lat",l.latitude.toString()).putString("park_lon",l.longitude.toString()).putLong("park_time",System.currentTimeMillis()).apply()
        refreshUi();Toast.makeText(this,"Parking saved on this phone",Toast.LENGTH_SHORT).show()
    }
    private fun parked():Pair<String,String>? {
        val a=prefs.getString("park_lat",null)?:return null; val b=prefs.getString("park_lon",null)?:return null
        return a to b
    }
    private fun navigateParked() {
        val p=parked()?:return
        val url="https://www.google.com/maps/dir/?api=1&destination=${p.first}%2C${p.second}&travelmode=walking"
        startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))
    }
    private fun shareParked() {
        val p=parked()?:return
        val i=Intent(Intent.ACTION_SEND).apply {type="text/plain";putExtra(Intent.EXTRA_TEXT,"My parked car: https://maps.google.com/?q=${p.first},${p.second}")}
        startActivity(Intent.createChooser(i,"Share parking location"))
    }
    private fun report(type:String) {
        val l=loc?:run {Toast.makeText(this,"Wait for GPS",Toast.LENGTH_SHORT).show();return}
        val p=Poi("personal_${System.currentTimeMillis()}",l.latitude,l.longitude,type,null)
        reports.add(p);persistReports();refreshUi()
        Toast.makeText(this,"$type saved locally. Not shared live.",Toast.LENGTH_LONG).show()
    }
    private fun launchRadarbot() {
        val pkg="com.vialsoft.radarbot_free"
        val intent=packageManager.getLaunchIntentForPackage(pkg)
        if(intent!=null) startActivity(intent)
        else startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("market://details?id=$pkg")))
    }
    override fun onInit(status:Int) {ready=status==TextToSpeech.SUCCESS;languageUpdate()}
    override fun onDestroy() {try{lm.removeUpdates(this)}catch(_:Exception){};tts?.stop();tts?.shutdown();super.onDestroy()}
}

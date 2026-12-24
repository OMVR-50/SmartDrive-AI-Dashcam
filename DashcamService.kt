package com.smartdrive.dashcam

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

data class DashState(
    val recording: Boolean,
    val elapsedMs: Long,
    val speedKmh: Float,
    val hasFix: Boolean,
    val accuracy: Float,
    val lat: Double,
    val lon: Double,
    val tripKm: Double,
    val maxKmh: Float,
    val segment: Int,
    val impacts: Int,
    val cameraReady: Boolean,
    val message: String
)

class DashcamService : LifecycleService(), LocationListener, SensorEventListener {

    companion object {
        const val ACTION_START = "com.smartdrive.dashcam.START"
        const val ACTION_STOP = "com.smartdrive.dashcam.STOP"
        const val ACTION_PROTECT = "com.smartdrive.dashcam.PROTECT"
        private const val CHANNEL = "dashcam_recording"
        private const val NOTIF_ID = 4201
    }

    inner class LocalBinder : Binder() {
        val service: DashcamService get() = this@DashcamService
    }

    private val binder = LocalBinder()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var settings: AppSettings
    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager

    private var cameraProvider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var surfaceProvider: Preview.SurfaceProvider? = null
    private var cameraBinding = false
    private val cameraWaiters = mutableListOf<() -> Unit>()
    private var targetRotation = Surface.ROTATION_0

    private var recording: Recording? = null
    private var active = false
    private var inForeground = false
    private var micSession = false
    private var protectCurrent = false
    private var currentFile: File? = null
    private var lastFinished: File? = null
    private var lastFinishedAt = 0L
    private var segmentIndex = 0
    private var errorStreak = 0
    private var sessionStart = 0L
    private var srt: SrtWriter? = null
    private var trip: TripLogger? = null

    private var lastLocation: Location? = null
    private var lastFixAt = 0L
    private var lastGpsAt = 0L
    private var speedKmh = 0f
    private var locationOn = false

    private var sensorsOn = false
    private var useLinear = false
    private val gravity = FloatArray(3)
    private var impactThreshold = 21f
    private var lastImpact = 0L
    private var impactCount = 0

    private var wakeLock: PowerManager.WakeLock? = null
    private var message = ""
    private var tickCount = 0L

    var listener: ((DashState) -> Unit)? = null
        set(value) {
            field = value
            push()
        }

    private val rotateSegment = Runnable { if (active) recording?.stop() }
    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 1000L)
        }
    }

    private fun t(en: String, ar: String) = settings.t(en, ar)
    private fun has(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    private fun limitBytes(): Long = settings.storageLimitGb.toLong() * 1024L * 1024L * 1024L

    override fun onCreate() {
        super.onCreate()
        settings = AppSettings(this)
        locationManager = getSystemService(LOCATION_SERVICE) as LocationManager
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        message = t("Ready", "جاهز")
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Dashcam recording", NotificationManager.IMPORTANCE_LOW)
        )
        handler.post(ticker)
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return binder
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START -> startRecording()
            ACTION_STOP -> stopRecording()
            ACTION_PROTECT -> protectNow(false)
        }
        if (!active && !inForeground) stopSelf()
        return START_NOT_STICKY
    }

    // ---------- Client API ----------
    fun onClientReady() {
        startLocation()
        ensureCamera(null)
        push()
    }

    fun attachPreview(provider: Preview.SurfaceProvider?) {
        surfaceProvider = provider
        preview?.setSurfaceProvider(provider)
    }

    fun setTargetRotation(rotation: Int) {
        targetRotation = rotation
        if (!active) videoCapture?.targetRotation = rotation
    }

    fun isRecording(): Boolean = active

    fun currentRecordingFile(): File? = currentFile

    fun refreshSettings() {
        impactThreshold = when (settings.impactLevel) { 0 -> 29f; 2 -> 15f; else -> 21f }
    }

    fun rebindCamera() {
        if (active) return
        cameraProvider?.unbindAll()
        videoCapture = null
        preview = null
        ensureCamera(null)
    }

    // ---------- Camera ----------
    private fun qualityOf(q: String): Quality = when (q) {
        "HD" -> Quality.HD
        "UHD" -> Quality.UHD
        else -> Quality.FHD
    }

    private fun ensureCamera(onReady: (() -> Unit)?) {
        if (videoCapture != null) {
            onReady?.invoke()
            return
        }
        if (onReady != null) cameraWaiters.add(onReady)
        if (cameraBinding) return
        if (!has(Manifest.permission.CAMERA)) {
            message = t("Camera permission required", "يلزم إذن الكاميرا")
            cameraWaiters.clear()
            push()
            return
        }
        cameraBinding = true
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            cameraBinding = false
            try {
                val provider = future.get()
                cameraProvider = provider
                val recorder = Recorder.Builder()
                    .setQualitySelector(
                        QualitySelector.from(
                            qualityOf(settings.quality),
                            FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                        )
                    ).build()
                val vc = VideoCapture.withOutput(recorder)
                vc.targetRotation = targetRotation
                val pv = Preview.Builder().build()
                pv.setSurfaceProvider(surfaceProvider)
                provider.unbindAll()
                provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, vc)
                preview = pv
                videoCapture = vc
                if (!active) message = t("Camera ready", "الكاميرا جاهزة")
                val waiters = cameraWaiters.toList()
                cameraWaiters.clear()
                waiters.forEach { it.invoke() }
            } catch (e: Exception) {
                message = t("Camera error: ", "خطأ في الكاميرا: ") + (e.message ?: "")
                cameraWaiters.clear()
                if (active) finishSession()
            }
            push()
        }, ContextCompat.getMainExecutor(this))
    }

    // ---------- Recording ----------
    fun startRecording() {
        if (active) {
            goForeground()
            return
        }
        if (!has(Manifest.permission.CAMERA)) {
            message = t("Camera permission required", "يلزم إذن الكاميرا")
            push()
            return
        }
        micSession = settings.audio && has(Manifest.permission.RECORD_AUDIO)
        if (!goForeground()) return
        ClipStore.enforceQuota(this, limitBytes(), null)
        if (ClipStore.dir(this).usableSpace < ClipStore.MIN_FREE_BYTES) {
            message = t("Not enough free storage", "مساحة التخزين غير كافية")
            finishSession()
            push()
            return
        }
        refreshSettings()
        active = true
        segmentIndex = 0
        impactCount = 0
        errorStreak = 0
        protectCurrent = false
        sessionStart = SystemClock.elapsedRealtime()
        trip = TripLogger(ClipStore.tripsDir(this)).also { it.start() }
        startLocation()
        startSensors()
        acquireWakeLock()
        message = t("Starting camera…", "جارٍ تشغيل الكاميرا…")
        push()
        ensureCamera { if (active && recording == null) beginSegment() }
    }

    fun stopRecording() {
        if (!active) {
            finishSession()
            push()
            return
        }
        active = false
        handler.removeCallbacks(rotateSegment)
        val r = recording
        if (r != null) {
            message = t("Saving clip…", "جارٍ حفظ المقطع…")
            r.stop()
        } else {
            finishSession()
        }
        push()
    }

    private fun beginSegment() {
        val vc = videoCapture
        if (vc == null) {
            message = t("Camera not ready", "الكاميرا غير جاهزة")
            active = false
            finishSession()
            push()
            return
        }
        ClipStore.enforceQuota(this, limitBytes(), null)
        if (ClipStore.dir(this).usableSpace < ClipStore.MIN_FREE_BYTES) {
            message = t("Storage full – free space or reduce protected clips", "التخزين ممتلئ – احذف بعض المقاطع المحمية")
            active = false
            finishSession()
            push()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val f = File(ClipStore.dir(this), "SD_$stamp.mp4")
        currentFile = f
        segmentIndex++
        var pending = vc.output.prepareRecording(this, FileOutputOptions.Builder(f).build())
        if (micSession && has(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled()
        try {
            recording = pending.start(ContextCompat.getMainExecutor(this)) { event -> onRecordEvent(event, f) }
        } catch (e: Exception) {
            message = t("Recording failed: ", "فشل التسجيل: ") + (e.message ?: "")
            currentFile = null
            active = false
            finishSession()
            push()
        }
    }

    private fun onRecordEvent(event: VideoRecordEvent, f: File) {
        if (event is VideoRecordEvent.Start) {
            srt?.close()
            srt = SrtWriter(ClipStore.srtOf(f))
            handler.removeCallbacks(rotateSegment)
            handler.postDelayed(rotateSegment, settings.segmentMinutes * 60_000L)
            message = t("Recording", "جارٍ التسجيل")
            push()
        } else if (event is VideoRecordEvent.Finalize) {
            handler.removeCallbacks(rotateSegment)
            srt?.close()
            srt = null
            recording = null
            currentFile = null
            val valid = f.exists() && f.length() > 0L
            if (!valid) {
                ClipStore.delete(f)
            } else {
                var saved = f
                if (protectCurrent) {
                    saved = ClipStore.protect(f)
                    protectCurrent = false
                    message = t("Event clip protected", "تمت حماية مقطع الحدث")
                }
                lastFinished = saved
                lastFinishedAt = SystemClock.elapsedRealtime()
            }
            errorStreak = if (event.hasError()) errorStreak + 1 else 0
            if (event.hasError() && (!valid || errorStreak >= 3)) {
                message = t("Recording error ", "خطأ في التسجيل ") + event.error
                active = false
            }
            ClipStore.enforceQuota(this, limitBytes(), null)
            if (active) beginSegment() else {
                finishSession()
                if (!event.hasError()) message = t("Clip saved", "تم حفظ المقطع")
            }
            push()
        }
    }

    fun protectNow(fromImpact: Boolean) {
        var done = false
        if (active) {
            protectCurrent = true
            done = true
        }
        val lf = lastFinished
        if (lf != null && !ClipStore.isProtected(lf) && SystemClock.elapsedRealtime() - lastFinishedAt < 90_000L) {
            lastFinished = ClipStore.protect(lf)
            done = true
        }
        message = when {
            fromImpact -> t("Impact detected – clips protected", "تم رصد اصطدام – تمت حماية المقاطع")
            done -> t("Clip will be protected", "سيتم حماية المقطع")
            else -> t("Nothing to protect yet", "لا يوجد مقطع للحماية")
        }
        updateNotification()
        push()
    }

    private fun finishSession() {
        active = false
        handler.removeCallbacks(rotateSegment)
        srt?.close()
        srt = null
        trip?.stop()
        trip = null
        stopSensors()
        releaseWakeLock()
        if (inForeground) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        stopSelf()
    }

    private fun goForeground(): Boolean {
        if (inForeground) return true
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        if (has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        if (micSession) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        return try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
            inForeground = true
            true
        } catch (e: Exception) {
            message = t("Cannot start recording service: ", "تعذر تشغيل خدمة التسجيل: ") + (e.message ?: "")
            push()
            stopSelf()
            false
        }
    }

    private fun buildNotification(): Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags
        )
        val stop = PendingIntent.getService(this, 1, Intent(this, DashcamService::class.java).setAction(ACTION_STOP), flags)
        val protect = PendingIntent.getService(this, 2, Intent(this, DashcamService::class.java).setAction(ACTION_PROTECT), flags)
        val elapsed = if (active) SystemClock.elapsedRealtime() - sessionStart else 0L
        val text = formatDuration(elapsed) + " · " + String.format(Locale.US, "%.0f km/h", speedKmh) +
            " · " + t("Segment ", "المقطع ") + segmentIndex
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle(t("SmartDrive AI • Recording", "SmartDrive AI • جارٍ التسجيل"))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, t("Protect", "حماية"), protect)
            .addAction(0, t("Stop", "إيقاف"), stop)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun updateNotification() {
        if (!inForeground) return
        if (Build.VERSION.SDK_INT >= 33 && !has(Manifest.permission.POST_NOTIFICATIONS)) return
        try {
            getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
        }
    }

    // ---------- Location ----------
    private fun startLocation() {
        if (locationOn) return
        if (!has(Manifest.permission.ACCESS_FINE_LOCATION) && !has(Manifest.permission.ACCESS_COARSE_LOCATION)) return
        val providers = locationManager.allProviders
        try {
            if (providers.contains(LocationManager.GPS_PROVIDER) && has(Manifest.permission.ACCESS_FINE_LOCATION)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
                locationOn = true
            }
        } catch (e: Exception) {
        }
        try {
            if (providers.contains(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, this, Looper.getMainLooper())
                locationOn = true
            }
        } catch (e: Exception) {
        }
    }

    private fun stopLocation() {
        try { locationManager.removeUpdates(this) } catch (e: Exception) { }
        locationOn = false
    }

    override fun onLocationChanged(location: Location) {
        val now = SystemClock.elapsedRealtime()
        if (location.provider == LocationManager.NETWORK_PROVIDER && now - lastGpsAt < 10_000L) return
        if (location.provider == LocationManager.GPS_PROVIDER) lastGpsAt = now
        var kmh = if (location.hasSpeed()) location.speed * 3.6f else 0f
        val prev = lastLocation
        if (!location.hasSpeed() && prev != null) {
            val dt = (location.time - prev.time) / 1000f
            if (dt in 0.5f..10f) kmh = prev.distanceTo(location) / dt * 3.6f
        }
        if (kmh < 2f) kmh = 0f
        speedKmh = kmh
        lastLocation = location
        lastFixAt = now
        if (active) trip?.add(location, kmh)
        push()
    }

    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}
    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}

    // ---------- Impact sensor ----------
    private fun startSensors() {
        if (sensorsOn) return
        val linear = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)
        val sensor = linear ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        useLinear = linear != null
        sensorsOn = sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
    }

    private fun stopSensors() {
        if (sensorsOn) sensorManager.unregisterListener(this)
        sensorsOn = false
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val v = event.values
        val magnitude: Float = if (useLinear) {
            sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        } else {
            val a = 0.9f
            for (i in 0..2) gravity[i] = a * gravity[i] + (1f - a) * v[i]
            val x = v[0] - gravity[0]
            val y = v[1] - gravity[1]
            val z = v[2] - gravity[2]
            sqrt(x * x + y * y + z * z)
        }
        val now = SystemClock.elapsedRealtime()
        if (magnitude > impactThreshold && now - lastImpact > 15_000L && now - sessionStart > 3000L) {
            lastImpact = now
            impactCount++
            protectNow(true)
        }
    }

    // ---------- Misc ----------
    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SmartDrive:recording").apply {
            setReferenceCounted(false)
            acquire(12L * 60L * 60L * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (e: Exception) { }
        wakeLock = null
    }

    private fun tick() {
        tickCount++
        if (active && recording != null) {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
            val loc = lastLocation
            val pos = if (loc != null) String.format(Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude) else "GPS --"
            srt?.tick(time + "  |  " + String.format(Locale.US, "%.0f km/h", speedKmh) + "  |  " + pos)
            if (tickCount % 5L == 0L) updateNotification()
        }
        push()
    }

    private fun state(): DashState {
        val now = SystemClock.elapsedRealtime()
        val loc = lastLocation
        return DashState(
            recording = active,
            elapsedMs = if (active) now - sessionStart else 0L,
            speedKmh = speedKmh,
            hasFix = loc != null && now - lastFixAt < 6000L,
            accuracy = loc?.accuracy ?: 0f,
            lat = loc?.latitude ?: 0.0,
            lon = loc?.longitude ?: 0.0,
            tripKm = (trip?.distanceM ?: 0.0) / 1000.0,
            maxKmh = trip?.maxSpeedKmh ?: 0f,
            segment = segmentIndex,
            impacts = impactCount,
            cameraReady = videoCapture != null,
            message = message
        )
    }

    private fun push() {
        val l = listener ?: return
        l.invoke(state())
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (active) {
            active = false
            recording?.stop()
        }
        srt?.close()
        trip?.stop()
        stopSensors()
        stopLocation()
        releaseWakeLock()
        listener = null
        super.onDestroy()
    }
}

fun formatDuration(ms: Long): String {
    val s = ms / 1000L
    return String.format(Locale.US, "%02d:%02d:%02d", s / 3600L, s / 60L % 60L, s % 60L)
}

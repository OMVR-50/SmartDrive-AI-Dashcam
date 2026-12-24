package com.forthing.dashcam

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Phone cameras: Rear, Selfie and Dual (both at once on phones that support concurrent cameras). */
class PhoneCam(
    private val act: AppCompatActivity,
    private val mainView: PreviewView,
    private val pipView: PreviewView,
    private val onState: (String) -> Unit
) {
    private var provider: ProcessCameraProvider? = null
    private var vcMain: VideoCapture<Recorder>? = null
    private var vcPip: VideoCapture<Recorder>? = null
    private val active = mutableListOf<Recording>()
    private val current = mutableListOf<File>()
    private val lockedPaths = mutableSetOf<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var wantRecord = false

    var mode = CamMode.REAR
        private set
    var recording = false
        private set
    var dualSupported = false
        private set
    var dualRecordsBoth = false
        private set

    private val loop = object : Runnable {
        override fun run() {
            if (recording) {
                stopSegment()
                handler.postDelayed({ if (recording) startSegment() }, 400)
                scheduleLoop()
            }
        }
    }

    fun start(m: CamMode) {
        mode = m
        val p = provider
        if (p != null) {
            bind(p)
            return
        }
        val f = ProcessCameraProvider.getInstance(act)
        f.addListener({
            try {
                val got = f.get()
                provider = got
                bind(got)
            } catch (e: Exception) {
                onState("Camera unavailable: ${e.message}")
            }
        }, ContextCompat.getMainExecutor(act))
    }

    private fun newVc(): VideoCapture<Recorder> {
        val rec = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .build()
        return VideoCapture.withOutput(rec)
    }

    private fun newPreview(target: PreviewView): Preview {
        val p = Preview.Builder().build()
        p.setSurfaceProvider(target.surfaceProvider)
        return p
    }

    private fun detectDual(p: ProcessCameraProvider): Boolean {
        return try {
            p.availableConcurrentCameraInfos.any { pair ->
                val back = try { CameraSelector.DEFAULT_BACK_CAMERA.filter(pair).isNotEmpty() } catch (e: Exception) { false }
                val front = try { CameraSelector.DEFAULT_FRONT_CAMERA.filter(pair).isNotEmpty() } catch (e: Exception) { false }
                back && front
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun bind(p: ProcessCameraProvider) {
        val resume = recording || wantRecord
        if (recording) stopRecording()
        wantRecord = false
        p.unbindAll()
        vcMain = null
        vcPip = null
        dualRecordsBoth = false
        dualSupported = detectDual(p)
        try {
            if (mode == CamMode.DUAL && !dualSupported) {
                onState("This phone cannot run both cameras together – using Rear")
                mode = CamMode.REAR
            }
            if (mode == CamMode.DUAL) bindDual(p) else bindSingle(p)
        } catch (e: Exception) {
            onState("Camera error: ${e.message}")
            return
        }
        if (resume) startRecording()
    }

    private fun bindSingle(p: ProcessCameraProvider) {
        pipView.visibility = View.GONE
        val selector = if (mode == CamMode.SELFIE) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        val vc = newVc()
        p.bindToLifecycle(act, selector, newPreview(mainView), vc)
        vcMain = vc
        onState(if (mode == CamMode.SELFIE) "Selfie camera ready" else "Rear camera ready")
    }

    private fun bindPair(p: ProcessCameraProvider, vb: VideoCapture<Recorder>?, vf: VideoCapture<Recorder>?) {
        val gb = UseCaseGroup.Builder().addUseCase(newPreview(mainView))
        if (vb != null) gb.addUseCase(vb)
        val gf = UseCaseGroup.Builder().addUseCase(newPreview(pipView))
        if (vf != null) gf.addUseCase(vf)
        val configs = listOf(
            ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_BACK_CAMERA, gb.build(), act),
            ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_FRONT_CAMERA, gf.build(), act)
        )
        p.bindToLifecycle(configs)
    }

    private fun bindDual(p: ProcessCameraProvider) {
        pipView.visibility = View.VISIBLE
        try {
            val vb = newVc()
            val vf = newVc()
            bindPair(p, vb, vf)
            vcMain = vb
            vcPip = vf
            dualRecordsBoth = true
            onState("Dual: rear + selfie ready (both recorded)")
        } catch (e: Exception) {
            p.unbindAll()
            val vb = newVc()
            bindPair(p, vb, null)
            vcMain = vb
            vcPip = null
            onState("Dual preview on – this phone records the rear camera only")
        }
    }

    fun startRecording() {
        if (recording) return
        if (vcMain == null) {
            wantRecord = true
            return
        }
        recording = true
        startSegment()
        scheduleLoop()
        onState("REC")
    }

    fun stopRecording() {
        handler.removeCallbacks(loop)
        val was = recording
        recording = false
        wantRecord = false
        stopSegment()
        if (was) onState("Recording saved")
    }

    private fun scheduleLoop() {
        handler.removeCallbacks(loop)
        handler.postDelayed(loop, Prefs.segment(act) * 60_000L)
    }

    private fun startSegment() {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val mainTag = if (mode == CamMode.SELFIE) "SELFIE" else "REAR"
        vcMain?.let { vc -> begin(vc, "FORTHING_${mainTag}_$ts.mp4", true)?.let { active.add(it) } }
        vcPip?.let { vc -> begin(vc, "FORTHING_SELFIE_$ts.mp4", false)?.let { active.add(it) } }
    }

    @SuppressLint("MissingPermission")
    private fun begin(vc: VideoCapture<Recorder>, name: String, audio: Boolean): Recording? {
        return try {
            val file = File(Storage.dir(act), name)
            var pending = vc.output.prepareRecording(act, FileOutputOptions.Builder(file).build())
            val micOk = ContextCompat.checkSelfPermission(act, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            if (audio && micOk && Prefs.audio(act)) pending = pending.withAudioEnabled()
            current.add(file)
            pending.start(ContextCompat.getMainExecutor(act)) { ev ->
                if (ev is VideoRecordEvent.Finalize) {
                    if (lockedPaths.remove(file.absolutePath) && file.exists()) Storage.lock(file)
                    Storage.enforceLimit(act)
                }
            }
        } catch (e: Exception) {
            onState("Record error: ${e.message}")
            null
        }
    }

    private fun stopSegment() {
        for (r in active) {
            try { r.stop() } catch (e: Exception) { }
        }
        active.clear()
        current.clear()
    }

    /** Called on impact: current clip(s) will be protected from loop deletion. */
    fun markImpact(): Boolean {
        if (current.isEmpty()) return false
        for (f in current) lockedPaths.add(f.absolutePath)
        return true
    }

    fun release() {
        stopRecording()
        try { provider?.unbindAll() } catch (e: Exception) { }
    }
}

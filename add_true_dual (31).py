from pathlib import Path
p=Path('app/src/main/java/com/smartdrive/dashcam')
f=p/'DashcamService.kt'; s=f.read_text(encoding='utf8')
if 'DUAL_RECORDING_V1' in s:
 print('Dual recording already patched');quit()
def change(a,b):
 global s
 if a not in s: raise SystemExit('Expected DashcamService source missing: '+a[:100])
 s=s.replace(a,b,1)
change('import androidx.camera.core.CameraSelector','import androidx.camera.core.ConcurrentCamera\nimport androidx.camera.core.UseCaseGroup\nimport androidx.camera.core.CameraSelector')
change('private var videoCapture: VideoCapture<Recorder>? = null','''private var videoCapture: VideoCapture<Recorder>? = null
    // DUAL_RECORDING_V1: separate recorder and file for the cabin camera
    private var cabinCapture: VideoCapture<Recorder>? = null
    private var cabinRecording: Recording? = null
    private var dualActive = false
    private var dualFinalized = 0
    private var dualExpected = 0
    private var cabinFile: File? = null''')
change('fun currentRecordingFile(): File? = currentFile','''fun currentRecordingFile(): File? = currentFile
    fun isDualAvailable(): Boolean = try {
        val cm = getSystemService(android.hardware.camera2.CameraManager::class.java)
        Build.VERSION.SDK_INT >= 30 && cm.concurrentCameraIds.any { ids ->
            ids.any { id -> cm.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) == android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT } &&
            ids.any { id -> cm.getCameraCharacteristics(id).get(android.hardware.camera2.CameraCharacteristics.LENS_FACING) == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK }
        }
    } catch (_: Exception) { false }''')
change('videoCapture = null\n        preview = null','videoCapture = null\n        cabinCapture = null\n        dualActive = false\n        preview = null')
change('val vc = VideoCapture.withOutput(recorder)','''val vc = VideoCapture.withOutput(recorder)''')
change('''provider.bindToLifecycle(this, availableSelector, pv, vc)
                preview = pv''','''if (settings.cameraMode == "DUAL" && isDualAvailable()) {
                    try {
                        val frontRecorder = Recorder.Builder().setQualitySelector(
                            QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD))
                        ).build()
                        val frontVc = VideoCapture.withOutput(frontRecorder)
                        val frontPreview = Preview.Builder().build()
                        val backGroup = UseCaseGroup.Builder().addUseCase(pv).addUseCase(vc).build()
                        val frontGroup = UseCaseGroup.Builder().addUseCase(frontPreview).addUseCase(frontVc).build()
                        val backCfg = ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_BACK_CAMERA, backGroup, this)
                        val frontCfg = ConcurrentCamera.SingleCameraConfig(CameraSelector.DEFAULT_FRONT_CAMERA, frontGroup, this)
                        provider.bindToLifecycle(listOf(backCfg, frontCfg))
                        cabinCapture = frontVc
                        dualActive = true
                    } catch (dualError: Exception) {
                        provider.unbindAll()
                        cabinCapture = null
                        dualActive = false
                        provider.bindToLifecycle(this, availableSelector, pv, vc)
                        message = "Dual unavailable; single camera fallback: ${dualError.message}"
                    }
                } else {
                    if (settings.cameraMode == "DUAL") message = "Dual unsupported; rear camera fallback"
                    dualActive = false
                    cabinCapture = null
                    provider.bindToLifecycle(this, availableSelector, pv, vc)
                }
                preview = pv''')
change('''val f = File(ClipStore.dir(this), "SD_$stamp.mp4")
        currentFile = f''','''val f = File(ClipStore.dir(this), "SD_$stamp.mp4")
        currentFile = f
        dualFinalized = 0
        dualExpected = if (dualActive && cabinCapture != null) 2 else 1''')
change('''recording = pending.start(ContextCompat.getMainExecutor(this)) { event -> onRecordEvent(event, f) }''','''recording = pending.start(ContextCompat.getMainExecutor(this)) { event -> onRecordEvent(event, f) }
            if (dualExpected == 2) {
                val cf = File(ClipStore.dir(this), "SD_CABIN_$stamp.mp4")
                cabinFile = cf
                val cp = cabinCapture!!.output.prepareRecording(this, FileOutputOptions.Builder(cf).build())
                cabinRecording = cp.start(ContextCompat.getMainExecutor(this)) { event -> onCabinEvent(event, cf) }
            }''')
change('private val rotateSegment = Runnable { if (active) recording?.stop() }','private val rotateSegment = Runnable { if (active) { recording?.stop(); cabinRecording?.stop() } }')
change('''r.stop()
        } else {''','''r.stop()
            cabinRecording?.stop()
        } else {''')
change('''if (active) beginSegment() else {
                finishSession()''','''dualFinalized++
            if (dualFinalized == dualExpected && active) beginSegment() else if (dualFinalized == dualExpected) {
                finishSession()''')
anchor='    fun protectNow(fromImpact: Boolean) {'
if anchor not in s: raise SystemExit('Missing protectNow')
s=s.replace(anchor,'''    private fun onCabinEvent(event: VideoRecordEvent, f: File) {
        if (event is VideoRecordEvent.Finalize) {
            cabinRecording = null
            cabinFile = null
            if (f.exists() && f.length() > 0) {
                if (protectCurrent) ClipStore.protect(f)
            } else ClipStore.delete(f)
            if (event.hasError()) message = "Cabin recording error: ${event.error}"
            dualFinalized++
            if (dualFinalized == dualExpected && active) beginSegment()
            else if (dualFinalized == dualExpected) finishSession()
            push()
        }
    }

'''+anchor,1)
change('''recording?.stop()
        }
        srt?.close()''','''recording?.stop()
            cabinRecording?.stop()
        }
        srt?.close()''')
f.write_text(s,encoding='utf8')
# Adjust previous camera mode selection to retain DUAL instead of forced BACK.
a=p/'AppSettings.kt';x=a.read_text(encoding='utf8')
if 'var cameraMode: String' not in x: raise SystemExit('Run add_camera_modes.py first')
m=p/'MainActivity.kt';x=m.read_text(encoding='utf8')
if 'Camera mode (phone)' not in x: raise SystemExit('Run add_camera_modes.py first')
x=x.replace('settings.cameraMode = if (requested == "DUAL") "BACK" else requested','settings.cameraMode = requested')
x=x.replace('"Dual needs concurrent CameraX recording support; currently falls back to rear."','"Dual records road + cabin as separate MP4 clips on supported phones; otherwise rear only."')
m.write_text(x,encoding='utf8')
# Existing service mode selection fallback must not silently rewrite DUAL.
s=f.read_text(encoding='utf8')
s=s.replace('val mode = if (requested == "FRONT") "FRONT" else "BACK"','val mode = if (requested in listOf("FRONT", "DUAL")) requested else "BACK"')
s=s.replace('return if (requested == "DUAL")\n            "Dual recording is not available in this build; rear camera selected"\n        else "Camera: $mode"','return if (requested == "DUAL") "Camera: DUAL (subject to device support)" else "Camera: $mode"')
f.write_text(s,encoding='utf8')
print('Concurrent dual recording patch applied')

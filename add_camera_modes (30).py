from pathlib import Path
p=Path('app/src/main/java/com/smartdrive/dashcam')
a=p/'AppSettings.kt'; s=a.read_text()
if 'var cameraMode: String' not in s:
 anchor='    var wifiUrl: String'
 assert anchor in s, 'AppSettings structure differs'
 s=s.replace(anchor,'''    var cameraMode: String
        get() = sp.getString("camera_mode", "BACK") ?: "BACK"
        set(v) { sp.edit().putString("camera_mode", v).apply() }

'''+anchor,1);a.write_text(s)
f=p/'DashcamService.kt';s=f.read_text()
if 'fun selectCameraMode(' not in s:
 anchor='    fun rebindCamera() {'
 assert anchor in s, 'DashcamService structure differs'
 s=s.replace(anchor,'''    // Front/back recording works on devices exposing the requested camera.
    // Dual is deliberately not claimed until concurrent recording is implemented.
    fun selectCameraMode(requested: String): String {
        if (active) return "Stop recording before switching cameras"
        val mode = if (requested == "FRONT") "FRONT" else "BACK"
        settings.cameraMode = mode
        rebindCamera()
        return if (requested == "DUAL")
            "Dual recording is not available in this build; rear camera selected"
        else "Camera: $mode"
    }

'''+anchor,1)
 anchor='provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, pv, vc)'
 assert anchor in s
 s=s.replace(anchor,'''val selector = if (settings.cameraMode == "FRONT")
                    CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                if (!provider.hasCamera(selector)) {
                    settings.cameraMode = "BACK"
                    message = "Requested camera unavailable; using rear camera"
                }
                val availableSelector = if (provider.hasCamera(selector)) selector else CameraSelector.DEFAULT_BACK_CAMERA
                provider.bindToLifecycle(this, availableSelector, pv, vc)''',1)
 f.write_text(s)
f=p/'MainActivity.kt';s=f.read_text()
if 'Camera mode (phone)' not in s:
 anchor='        // Speed card'
 assert anchor in s, 'MainActivity Drive layout differs'
 s=s.replace(anchor,'''        val cameraModes = ui.card(12)
        cameraModes.addView(ui.text("Camera mode (phone)", 15f, Palette.TEXT, true))
        val modes = listOf("Rear", "Selfie", "Dual")
        cameraModes.addView(choiceRow(modes, when(settings.cameraMode) {
            "FRONT" -> 1; "DUAL" -> 2; else -> 0
        }) { selected ->
            val requested = when(selected) { 1 -> "FRONT"; 2 -> "DUAL"; else -> "BACK" }
            val result = service?.selectCameraMode(requested)
                ?: "Camera service not connected"
            toast(result)
            if (result.startsWith("Camera:") || requested == "DUAL") {
                settings.cameraMode = if (requested == "DUAL") "BACK" else requested
                showTab(0)
            }
        })
        cameraModes.addView(ui.text("Dual needs concurrent CameraX recording support; currently falls back to rear.", 11f, Palette.MUTED))
        panel.addView(cameraModes, ui.lpMW(10))
        // Speed card''',1)
 f.write_text(s)
print('Camera modes upgrade applied')

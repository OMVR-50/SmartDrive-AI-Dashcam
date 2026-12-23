from pathlib import Path
import re
p=Path('app/src/main/java/com/smartdrive/dashcam/MainActivity.kt');s=p.read_text(encoding='utf8')
if 'V5_DVR_DIAGNOSTICS' not in s:
 s=s.replace('"SmartDrive AI"','"Forthing Dash-Cam"').replace('SmartDrive AI 3.0.0','Forthing Dash-Cam V5')
 s=s.replace('Palette.ACCENT','Palette.RED')
 s=s.replace('private var tab = 0','private var tab = 3 // V5_DVR_DIAGNOSTICS')
 s=s.replace('savedInstanceState?.getInt("tab") ?: 0','savedInstanceState?.getInt("tab") ?: 3')
 # Ensure factory camera is the first navigation item.
 if 'val navOrder = listOf(3, 0, 1, 2, 4)' not in s:
  s=s.replace('navButtons.clear()', 'val navOrder = listOf(3, 0, 1, 2, 4)\n        navButtons.clear()',1)
  s=s.replace('setOnClickListener { showTab(i) }','setOnClickListener { showTab(navOrder[i]) }',1)
  s=s.replace('if (idx == i)', 'if (listOf(3, 0, 1, 2, 4)[idx] == i)')
  start=s.find('val tabs = listOf('); end=s.find('\n        )',start)
  if start<0 or end<0:raise SystemExit('Navigation list not found')
  s=s[:start]+'''val tabs = listOf(
            "◉" to t("Factory DVR", "كاميرا السيارة"),
            "●" to t("Phone", "الهاتف"),
            "▶" to t("Clips", "المقاطع"),
            "⌖" to t("Trips", "الرحلات"),
            "⚙" to t("Settings", "الإعدادات")'''+s[end:]
 # Animated brand
 marker='        // Speed card'
 if marker in s:
  s=s.replace(marker,'''        val v5Brand = ui.text("◆ FORTHING  V5", 19f, Palette.RED, true)
        panel.addView(v5Brand, ui.lpMW(10))
        android.animation.ObjectAnimator.ofFloat(v5Brand, "alpha", 0.5f, 1f).apply {
            duration = 1400L; repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE; start()
        }
'''+marker,1)
 marker='val about = ui.card(14)'
 if marker in s:s=s.replace(marker,marker+'\n        about.addView(ui.text("Developed by Omar monttaser omara", 14f, Palette.RED, true))',1)
 # DVR diagnostic UI in the existing buildWifi screen
 marker='        val frame = FrameLayout(this).apply {'
 wifi=s.find('private fun buildWifi(): View')
 idx=s.find(marker,wifi)
 if idx<0:raise SystemExit('Factory DVR frame not found')
 s=s[:idx]+'''        val probe = ui.card(14)
        probe.addView(ui.text("Forthing DVR connection tester", 16f, Palette.RED, true))
        val probeResult = ui.text("Recommended: 192.168.42.1:554 (RTSP DESCRIBE confirmed, playback unverified)", 12f, Palette.MUTED)
        probe.addView(probeResult)
        probe.addView(ui.button("Find responding DVR IPs", Palette.SURFACE2, Palette.RED) {
            probeResult.text = "Testing local DVR candidates…"
            Thread {
                val candidates = listOf("192.168.42.1", "192.168.42.254", "192.168.1.1", "192.168.0.1", "192.168.43.1")
                val responses = candidates.map { host ->
                    val ok = try {
                        java.net.Socket().use { socket ->
                            socket.connect(java.net.InetSocketAddress(host, 554), 650)
                            true
                        }
                    } catch (_: Exception) { false }
                    host to ok
                }
                runOnUiThread {
                    probeResult.text = responses.joinToString("\\n") { (host, ok) ->
                        host + if (ok) " : RTSP port responds" else " : no RTSP response"
                    } + "\\nA responding port is not proof of playable video."
                }
            }.start()
        }, ui.lpMW(8))
        probe.addView(ui.button("Use recommended 192.168.42.1", Palette.SURFACE2, Palette.RED) {
            input.setText("rtsp://192.168.42.1:554/live")
            settings.wifiTcp = true
            connectWifi(input.text.toString())
        })
        list.addView(probe, ui.lpMW(10))

'''+s[idx:]
 # Clear clip source separation: phone clips are local only, DVR clips require proprietary protocol.
 marker='        val recordingFile = service?.currentRecordingFile()'
 if marker in s:
  s=s.replace(marker,'''        val sourceInfo = ui.card(12)
        sourceInfo.addView(ui.text("PHONE RECORDINGS", 15f, Palette.RED, true))
        sourceInfo.addView(ui.text("These are clips saved by this phone app. Factory DVR SD-card recordings are not accessible until its file-list API is identified.", 12f, Palette.MUTED))
        list.addView(sourceInfo, ui.lpMW(10))
'''+marker,1)
 p.write_text(s,encoding='utf8')
# Manifest application label and icon
m=Path('app/src/main/AndroidManifest.xml');x=m.read_text(encoding='utf8');a=x.find('<application');b=x.find('>',a)
if a<0:raise SystemExit('Missing application element')
tag=x[a:b]
for attr,value in [('android:label','Forthing Dash-Cam'),('android:icon','@mipmap/ic_launcher'),('android:roundIcon','@mipmap/ic_launcher')]:
 if attr+'=' in tag:tag=re.sub(attr+r'="[^"]*"',attr+'="'+value+'"',tag)
 else:tag+=' '+attr+'="'+value+'"'
x=x[:a]+tag+x[b:];m.write_text(x,encoding='utf8')
g=Path('app/build.gradle.kts');v=g.read_text(encoding='utf8')
v,n=re.subn(r'\bversionCode\s*=\s*\d+','versionCode = 5',v,count=1)
v,k=re.subn(r'\bversionName\s*=\s*"[^"]+"','versionName = "5.0.0"',v,count=1)
if n!=1 or k!=1:raise SystemExit('Version fields missing')
g.write_text(v,encoding='utf8')
print('V5 factory DVR diagnostics, clips separation and branding applied')

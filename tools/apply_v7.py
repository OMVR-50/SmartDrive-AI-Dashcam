from pathlib import Path
import re
root=Path('forthing-app'); main=root/'src/main/java/com/forthing/dashcam/MainActivity.kt'; manifest=root/'src/main/AndroidManifest.xml'; gradle=root/'build.gradle.kts'
for p in [main,manifest,gradle]:
 if not p.exists(): raise SystemExit('Missing V6.1 project file: '+str(p))
s=main.read_text()
if 'RadarActivity::class.java' not in s:
 anchor='        return Ui.scroll(this, list)'
 start=s.find('    private fun buildDashboard(): View {')
 end=s.find(anchor,start)
 if start<0 or end<0: raise SystemExit('V6.1 dashboard anchor missing; refusing unsafe patch')
 insert='''        val radarButton = Ui.button(this, "RADAR 7  |  Find my car  |  Road alerts", Palette.SURFACE2, Palette.RED_LIGHT) {
            startActivity(android.content.Intent(this, RadarActivity::class.java))
        }
        list.addView(radarButton, Ui.lp(this, 4, 10))
'''
 s=s[:end]+insert+s[end:]
 # Replace emoji navigation glyphs with consistent simple monochrome symbols
 s=s.replace('"🚗" to "Drive", "📷" to "Camera", "📡" to "DVR", "🎞" to "Clips", "⚙" to "Settings"',
             '"⌂" to "Drive", "◎" to "Camera", "◉" to "DVR", "▣" to "Clips", "⚙" to "Settings"')
 main.write_text(s)
m=manifest.read_text()
if 'android:name=".RadarActivity"' not in m:
 m=m.replace('</application>', '    <activity android:name=".RadarActivity" android:exported="false" />\n    </application>')
 m=m.replace('<application', '<queries><package android:name="com.vialsoft.radarbot_free" /></queries>\n    <application',1)
 manifest.write_text(m)
g=gradle.read_text()
g,n=re.subn(r'versionCode\s*=\s*\d+','versionCode = 70',g,count=1)
if n!=1: raise SystemExit('versionCode missing')
g,n=re.subn(r'versionName\s*=\s*"[^"]+"','versionName = "7.0.0"',g,count=1)
if n!=1: raise SystemExit('versionName missing')
gradle.write_text(g)
print('V7 applied: radar dashboard button, activity, Radarbot query, 7.0.0')

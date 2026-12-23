from pathlib import Path
p=Path('app/src/main/java/com/smartdrive/dashcam/MainActivity.kt')
s=p.read_text(encoding='utf-8')
if 'Forthing Dash-Cam V4' in s:
 print('Already branded');exit(0)
checks=['private fun buildShell()', 'private fun buildDrive()', 'private fun buildSettings()', 'private fun showTab(i: Int)', 'header.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))']
for a in checks:
 if a not in s: raise SystemExit('V4 patch requires V3 MainActivity; missing: '+a)
s=s.replace('"SmartDrive AI"','"Forthing Dash-Cam"')
s=s.replace('header.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))','''header.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))
        header.addView(android.widget.ImageView(this).apply {
            setImageResource(com.smartdrive.dashcam.R.mipmap.ic_launcher)
            contentDescription = "Forthing Dash-Cam icon"
        }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))''',1)
s=s.replace('''private fun showTab(i: Int) {
''','''private fun showTab(i: Int) {
        if (i == 2 && !com.smartdrive.dashcam.V4License.isUnlocked(this)) {
            com.smartdrive.dashcam.V4License.showLocked(this)
            return
        }
''',1)
# Insert motion card in drive panel, subtle and optional
start=s.index('private fun buildDrive(): View')
idx=s.index('val panel = ui.column()',start)
s=s[:idx]+s[idx:].replace('val panel = ui.column()','''val panel = ui.column()
        panel.addView(com.smartdrive.dashcam.V4Brand.motionCard(this), ui.lpMW(10))''',1)
# Settings insertion
start=s.index('private fun buildSettings(): View')
idx=s.index('list.addView(ui.text(',start)
s=s[:idx]+'''list.addView(com.smartdrive.dashcam.V4Brand.aboutCard(this), ui.lpMW(10))
        list.addView(com.smartdrive.dashcam.V4License.settingsCard(this), ui.lpMW(10))
        '''+s[idx:]
p.write_text(s,encoding='utf-8')
m=Path('app/src/main/AndroidManifest.xml')
x=m.read_text(encoding='utf-8')
import re
x=re.sub(r'android:label="[^"]+"','android:label="Forthing Dash-Cam"',x,count=1)
x=re.sub(r'android:icon="[^"]+"','android:icon="@mipmap/ic_launcher"',x,count=1) if 'android:icon=' in x else x.replace('<application','<application android:icon="@mipmap/ic_launcher"',1)
m.write_text(x,encoding='utf-8')
# Avoid changing internal application id to preserve existing user recordings.
print('V4 branding and feature gating applied')

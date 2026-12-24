from pathlib import Path
import re
p=Path('app/src/main/java/com/smartdrive/dashcam/MainActivity.kt');s=p.read_text()
if 'FORTHING_BRANDING_VERIFIED' not in s:
 s=s.replace('"SmartDrive AI"','"Forthing Dash-Cam"').replace('SmartDrive AI 3.0.0','Forthing Dash-Cam V4')
 s=s.replace('Palette.ACCENT','Palette.RED')
 s=s.replace('private var tab = 0','private var tab = 3 // FORTHING_BRANDING_VERIFIED')
 s=s.replace('savedInstanceState?.getInt("tab") ?: 0','savedInstanceState?.getInt("tab") ?: 3')
 # Navigation visual order and internal routing
 if 'val navOrder = listOf(3, 0, 1, 2, 4)' not in s:
  s=s.replace('navButtons.clear()','val navOrder = listOf(3, 0, 1, 2, 4)\n        navButtons.clear()',1)
  s=s.replace('setOnClickListener { showTab(i) }','setOnClickListener { showTab(navOrder[i]) }',1)
  s=s.replace('if (idx == i)', 'if (listOf(3, 0, 1, 2, 4)[idx] == i)')
  a=s.find('val tabs = listOf(');b=s.find('\n        )',a)
  if a>=0 and b>=0:
   s=s[:a]+'''val tabs = listOf(
            "◉" to t("Factory DVR", "كاميرا السيارة"),
            "●" to t("Phone", "الهاتف"),
            "▶" to t("Clips", "المقاطع"),
            "⌖" to t("Trips", "الرحلات"),
            "⚙" to t("Settings", "الإعدادات")'''+s[b:]
 # App logo in header
 marker='header.addView(titles, LinearLayout.LayoutParams(0, WRAP, 1f))'
 if marker in s:
  s=s.replace(marker,marker+'''\n        header.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            contentDescription = "Forthing logo"
        }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)))''',1)
 # Red animated branding in the phone dashboard, no disruption to recording
 marker='        // Speed card'
 if marker in s:
  s=s.replace(marker,'''        val animatedBrand = ui.text("◆ FORTHING  /  DASH-CAM", 17f, Palette.RED, true)
        panel.addView(animatedBrand, ui.lpMW(10))
        android.animation.ObjectAnimator.ofFloat(animatedBrand, "alpha", 0.45f, 1f).apply {
            duration = 1500L
            repeatCount = android.animation.ValueAnimator.INFINITE
            repeatMode = android.animation.ValueAnimator.REVERSE
            start()
        }
'''+marker,1)
 marker='val about = ui.card(14)'
 if marker in s:s=s.replace(marker,marker+'\n        about.addView(ui.text("Developed by Omar monttaser omara", 14f, Palette.RED, true))',1)
 p.write_text(s)
m=Path('app/src/main/AndroidManifest.xml');x=m.read_text()
# Apply to application element, not manifest root.
a=x.find('<application');b=x.find('>',a)
if a<0:raise SystemExit('Missing application manifest element')
tag=x[a:b]
if 'android:label=' in tag:tag=re.sub(r'android:label="[^"]*"','android:label="Forthing Dash-Cam"',tag)
else:tag+=' android:label="Forthing Dash-Cam"'
if 'android:icon=' in tag:tag=re.sub(r'android:icon="[^"]*"','android:icon="@mipmap/ic_launcher"',tag)
else:tag+=' android:icon="@mipmap/ic_launcher"'
x=x[:a]+tag+x[b:];m.write_text(x)
g=Path('app/build.gradle.kts');v=g.read_text()
v,n=re.subn(r'\bversionCode\s*=\s*\d+','versionCode = 4',v,count=1)
v,k=re.subn(r'\bversionName\s*=\s*"[^"]+"','versionName = "4.0.0"',v,count=1)
if n!=1 or k!=1:raise SystemExit('Version fields not found')
g.write_text(v)
print('Forthing branding applied')

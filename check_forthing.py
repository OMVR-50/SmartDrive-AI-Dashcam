from pathlib import Path
s=Path('app/src/main/java/com/smartdrive/dashcam/MainActivity.kt').read_text()
m=Path('app/src/main/AndroidManifest.xml').read_text()
g=Path('app/build.gradle.kts').read_text()
for name,ok in [('new name','Forthing Dash-Cam' in s),('red accents','Palette.RED' in s),('factory first','navOrder = listOf(3, 0, 1, 2, 4)' in s),('developer','Developed by Omar monttaser omara' in s),('manifest','android:label="Forthing Dash-Cam"' in m),('version','versionName = "4.0.0"' in g),('icon',Path('app/src/main/res/mipmap-mdpi/ic_launcher.png').exists())]:
 print(name, 'PASS' if ok else 'FAIL')
 if not ok:raise SystemExit('Branding verification failed')

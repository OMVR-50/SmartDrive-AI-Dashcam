from pathlib import Path
s=Path('app/src/main/java/com/smartdrive/dashcam/MainActivity.kt').read_text()
g=Path('app/build.gradle.kts').read_text()
m=Path('app/src/main/AndroidManifest.xml').read_text()
checks={'V5 code':'V5_DVR_DIAGNOSTICS' in s,'name':'Forthing Dash-Cam' in s,'DVR tester':'Find responding DVR IPs' in s,'clip source':'PHONE RECORDINGS' in s,'version':'versionName = "5.0.0"' in g,'manifest label':'android:label="Forthing Dash-Cam"' in m,'adaptive icon':Path('app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml').exists()}
for k,v in checks.items(): print(k, 'PASS' if v else 'FAIL')
if not all(checks.values()):raise SystemExit('V5 verification failed')

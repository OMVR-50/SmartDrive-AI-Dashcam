# Forthing Dash-Cam V6 – setup & usage

## 1. Upload to GitHub (OMVR-50/SmartDrive-AI-Dashcam)
1. Add file -> Upload files -> upload `tools/apply_v6.py` into the `tools` folder.
2. Upload the shield logo into `tools` and name it exactly `forthing_logo.png`.
3. Replace `.github/workflows/android.yml` with the one in this package.
4. Delete old helper scripts the workflow no longer uses (add_camera_modes.py etc.) - optional.
5. Commit -> Actions -> "Forthing Dash-Cam V6" runs automatically.

## 2. Confirm the build is really V6
Open the run -> step "Prove the APK is V6". It must show:
- application-label:'Forthing Dash-Cam'
- versionName='6.0.0'
If either is wrong the build FAILS on purpose (no more fake green runs).

## 3. Install
1. Uninstall the old SmartDrive AI app first (same package -> old icon cache).
2. Download artifact `Forthing-Dash-Cam-V6.0.0-apk` from THIS run, unzip, install.
3. App info must show version 6.0.0 and the shield icon.

## 4. Live view from the car DVR
1. Phone Wi-Fi -> FORTHING-A501680. Turn mobile data OFF if Android says "no internet".
2. Open the app -> DVR tab -> SMART CONNECT LIVE VIEW.
3. The app binds to the DVR Wi-Fi and tries: VLC -> rtsp://192.168.42.1:554/live (Auto, then TCP, then UDP),
   then other paths, then Media3. The first attempt that shows real frames is saved and used next time.
4. If nothing plays: press "Share connection log" and send the log.

## 5. DVR SD-card recordings (EXPERIMENTAL)
"Scan DVR recordings" tries common HTTP folders and the port-7878 JSON protocol used by
Ambarella-type DVRs. Your probe showed port 80 = 404 and 7878 silent, so this may find nothing on
HW SX5G-3602050_A_V00 / SW SX5G-3602050_A_P00. It is read-only (never deletes). If it fails,
send the connection log; real SD access needs the vendor protocol or a network capture.

# Forthing Dash-Cam V4 upgrade for your existing working V3 repository

This is a **V4 upgrade overlay**, not a standalone project. It keeps your existing working V3 CameraX, RTSP, GPS and recording files. Upload the contents of this ZIP to the **root of your existing GitHub repository**. The workflow runs `tools/brand_v4.py` during the build to apply the name, logo, dashboard motion and licensing UI to the V3 MainActivity.

## Included
- Forthing Dash-Cam app label and original red/silver SUV-inspired launcher icon.
- `Developed by Omar monttaser omara` in Settings/About.
- Red-accent animated vehicle card on the Drive dashboard.
- Premium locking for Trips with a **local seven-day preview**. This is NOT a paid licensing service. No license key is issued.
- Core recording, Stop, local playback and protection remain accessible.

## Installation
1. Back up the working `main` branch.
2. Extract ZIP, upload its contents (not the enclosing folder) to the repository root, including hidden `.github` folder.
3. Replace `.github/workflows/android.yml` with the version in this package. If GitHub web uploader won't overwrite it, open that file in GitHub and paste the new workflow content using the Edit pencil.
4. Commit. Actions > Forthing Dash-Cam V4 APK. Download the artifact if green.
5. Do not delete the existing `app/src/main/java/com/smartdrive/dashcam/MainActivity.kt` or other V3 code. The build-time patch needs them.

## Known limitations
- No official Forthing trademark/logo: icon is original artwork inspired by a sporty SUV.
- Paid licensing requires a backend or store purchase validation; this is a preview UI only.
- Factory camera's RTSP handshake is not fixed by this visual upgrade. Your earlier V3 Source error remains a separate diagnostic task.
- V4 compilation has NOT been tested locally. Review GitHub Actions logs before installing.
- Visual in this file was generated with Microsoft Copilot.

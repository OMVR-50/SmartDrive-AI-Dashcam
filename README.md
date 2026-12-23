# SmartDrive AI Dashcam – V3

Android phone dashcam (Kotlin, CameraX, Media3). Min Android 8.0, target Android 15.

## Features
- Professional dark dashboard: live preview with REC / time / speed overlays, speed, trip, storage and clip cards, battery & temperature chip, English / Arabic (RTL)
- Background recording through a foreground service (continues with screen off or app minimised), notification with Protect / Stop
- Loop recording in 1 / 3 / 5 minute segments, 720p / 1080p / 4K (auto fallback), optional audio
- Automatic storage management: oldest unprotected clips are replaced at the chosen limit (4–64 GB)
- Impact detection (Low / Medium / High): protects the current and previous clip
- Manual protect, lock / unlock, delete, in-app player, share, save to Gallery (Movies/SmartDrive)
- GPS speed, trip distance, max speed, GPX route files, per-clip .srt subtitle with time, speed and coordinates
- Trips history with totals, map, GPX export
- Wi-Fi dashcam live view for cameras with standard RTSP / HLS / HTTP streams

## Build
Upload all files to the repository root (including `.github/workflows/android.yml`), commit to `main`.
GitHub Actions builds `SmartDrive-AI-V3-debug-apk`.

## Limits
- Proprietary dashcams that only work with their own app are not supported.
- Impact detection is heuristic, not a certified crash detector.
- Recording with the screen off depends on the phone maker's battery policy; disable battery optimization for the app.

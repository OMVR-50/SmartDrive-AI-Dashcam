Forthing Dash-Cam V7 source overlay for the existing V6.1 standalone project.
1. Upload forthing-app/src/main/java/com/forthing/dashcam/RadarActivity.kt.
2. Upload tools/apply_v7.py.
3. Replace .github/workflows/android.yml with the included workflow.
4. Commit to main. GitHub Actions downloads the OPEN ODbL Egypt camera CSV, patches the V6.1 dashboard, builds the APK and checks its contents.

This overlay requires the existing V6.1 project files in forthing-app; it is NOT a standalone Android project.
Radarbot is launched separately via its installed Android package. Local reports are NOT shared live with other drivers. Radar warnings operate while the RadarActivity is open; background GPS monitoring is not implemented. Direction filtering uses bearing, not map matching. The speed limits in the OSM database may be inaccurate; follow posted signs. No Radarbot proprietary data is copied.

Camera data source: https://speedcams.world/download/egypt, ODbL 1.0, attribution (c) OpenStreetMap contributors. Visual icons use simple text symbols; existing Forthing branding preserved.

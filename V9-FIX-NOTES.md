# V9 source layout repair

Repaired the source ZIP uploaded as Main.zip. Copied the newer root-level V9 Kotlin files into `forthing-app/src/main/java/com/forthing/dashcam/`, including the real Maps.kt implementation. Restored the root Gradle plugin declarations, moved the V9 application Gradle configuration to `forthing-app/build.gradle.kts`, added adaptive launcher assets, and removed obsolete RadarActivity.kt from the module.

Static source checks pass. **An Android APK build was not run here**, so further compile/dependency errors are possible. Run GitHub Actions and inspect the first failing step.

Upload the extracted project preserving directory paths; simply uploading the ZIP as a file will not update the repository.

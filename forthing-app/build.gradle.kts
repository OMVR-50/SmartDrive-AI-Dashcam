plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.forthing.dashcam"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.forthing.dashcam"
        minSdk = 26
        targetSdk = 35
        versionCode = 71
        versionName = "7.1.0"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        create("forthing") {
            storeFile = file("forthing-debug.jks")
            storePassword = "forthing123"
            keyAlias = "forthing"
            keyPassword = "forthing123"
        }
    }

    buildTypes {
        getByName("debug") { signingConfig = signingConfigs.getByName("forthing") }
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("forthing")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    val camerax = "1.4.1"
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.camera:camera-core:$camerax")
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-video:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    implementation("org.videolan.android:libvlc-all:3.5.1")
    implementation("org.osmdroid:osmdroid-android:6.1.18")
}

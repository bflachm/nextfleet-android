plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "nextfleet.android"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "io.github.bflachm.nextfleet"
        minSdk = 26
        targetSdk = 36
        // versionCode steigt mit jeder weitergegebenen APK, sonst lehnt Android das Update ab.
        versionCode = 12
        versionName = "1.0.0-beta.12"
    }
    buildTypes {
        release {
            // Signiert mit dem Debug-Schlüssel dieses Rechners (~/.android/debug.keystore): genügt
            // zum direkten Installieren. Für den Play Store braucht es einen eigenen Schlüssel.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // Google verschlüsselt diese Liste für den Play Store; F-Droid lehnt unlesbare Blöcke ab.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
    // Sonst mischen Bibliotheken Texte in Sprachen ein, die die App nicht hat.
    androidResources {
        localeFilters += listOf("en", "de")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.work:work-runtime:2.12.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-compose:1.7.0")
    implementation("com.google.zxing:core:3.6.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("com.squareup.okhttp3:okhttp-coroutines:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}

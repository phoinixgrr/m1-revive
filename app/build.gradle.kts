import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing is read from ~/.gradle/gradle.properties or environment, never from the repo:
//   M1_KEYSTORE=/path/to/release.jks  M1_KEYSTORE_PASSWORD=...  M1_KEY_ALIAS=...  M1_KEY_PASSWORD=...
fun secret(name: String): String? =
    (project.findProperty(name) as String?) ?: System.getenv(name)

android {
    namespace = "app.m1revive"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.m1revive"
        minSdk = 29
        targetSdk = 36
        // CI passes the version from the git tag (v1.2.3 -> 1.2.3, code 10203).
        val version = secret("M1_VERSION") ?: "0.0.1"
        versionName = version
        versionCode = (version.split('.').map { it.toIntOrNull() ?: 0 } + listOf(0, 0, 0)).take(3)
            .let { (a, b, c) -> a * 10000 + b * 100 + c }.coerceAtLeast(1)
        // Phones only: the face detector's x86 libraries (emulators, Chromebooks) would add 19 MB.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        val store = secret("M1_KEYSTORE")
        if (store != null) {
            create("release") {
                storeFile = file(store)
                storePassword = secret("M1_KEYSTORE_PASSWORD")
                keyAlias = secret("M1_KEY_ALIAS")
                keyPassword = secret("M1_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfigs.findByName("release")?.let { signingConfig = it }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // On-device face detection for Face AF and the smile shutter. The model ships inside the app.
    implementation("com.google.mlkit:face-detection:16.1.7")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
}

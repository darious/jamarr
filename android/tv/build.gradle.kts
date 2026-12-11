import java.io.File
import java.util.Base64

/*
 * Jamarr for Google TV. Same version stream as the phone app: the release tag
 * android-vX.Y.Z sets versionName/versionCode (android_release.yml passes them
 * in), and the TV APK is attached to that release beside the phone APK. Every
 * other build is "0.0.0-dev". Debug builds are "Jamarr Dev" (.debug id) and
 * never update themselves; release builds check GitHub releases.
 */
val jamarrVersionName: String =
    (project.findProperty("jamarrVersionName") as String?)?.takeIf { it.isNotBlank() } ?: "0.0.0-dev"
val jamarrVersionCode: Int =
    (project.findProperty("jamarrVersionCode") as String?)?.toIntOrNull() ?: 1
// Where release builds look for updates: this repository's android-v* releases.
val updateRepo: String = (project.findProperty("jamarrUpdateRepo") as String?) ?: "darious/jamarr"

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.jamarr.tv"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.jamarr.tv"
        minSdk = 26
        targetSdk = 36
        versionCode = jamarrVersionCode
        versionName = jamarrVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // The same key as the phone app (CI secrets), so one keystore signs both.
    signingConfigs {
        create("release") {
            val keystoreB64 = System.getenv("ANDROID_KEYSTORE_B64")
            storeFile = if (keystoreB64 != null) {
                val tmpFile = File.createTempFile("jamarr-tv", ".keystore")
                tmpFile.deleteOnExit()
                tmpFile.writeBytes(Base64.getDecoder().decode(keystoreB64))
                tmpFile
            } else {
                rootProject.file("app/jamarr.keystore")
            }
            storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD") ?: ""
            keyAlias = System.getenv("ANDROID_KEY_ALIAS") ?: "jamarr"
            keyPassword = System.getenv("ANDROID_KEY_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            val releaseSigning = signingConfigs.getByName("release")
            if (releaseSigning.storePassword?.isNotBlank() == true) {
                signingConfig = releaseSigning
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            buildConfigField("String", "UPDATE_REPO", "\"$updateRepo\"")
            manifestPlaceholders["appLabel"] = "Jamarr"
            // HTTPS only, like the phone app's release builds.
            manifestPlaceholders["cleartext"] = "false"
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            buildConfigField("String", "UPDATE_REPO", "\"\"")
            manifestPlaceholders["appLabel"] = "Jamarr Dev"
            // Dev apps may use plain HTTP, for a dev server on the LAN.
            manifestPlaceholders["cleartext"] = "true"
        }
        // For the androidx.baselineprofile plugin, declared here so they are Dev apps: release code (R8 for
        // benchmarkRelease, none for nonMinifiedRelease, which generates the profile), not debuggable, profileable,
        // but the ".debug" id and the debug key, so they install over "Jamarr Dev" (keeping its sign-in), never over
        // the release app, and never update themselves. benchmarkRelease is what tv/perf.sh measures.
        for (name in listOf("benchmarkRelease", "nonMinifiedRelease")) create(name) {
            initWith(getByName("release"))
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-bench"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            buildConfigField("String", "UPDATE_REPO", "\"\"")
            manifestPlaceholders["appLabel"] = "Jamarr Dev"
            manifestPlaceholders["cleartext"] = "true"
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

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

// The generated profile (tv-baselineprofile, tv/baseline-profile.sh) goes to src/main/generated/baselineProfiles and
// ships in every non-debug build as assets/dexopt/baseline.prof; profileinstaller installs it on sideloaded installs,
// and release builds also write <apk>.dm (root build.gradle.kts) so ART compiles it at install.
baselineProfile {
    mergeIntoMain = true
    automaticGenerationDuringBuild = false
}

dependencies {
    implementation(project(":core:playback"))
    baselineProfile(project(":tv-baselineprofile"))
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.tv:tv-material:1.1.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("com.google.zxing:core:3.5.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}

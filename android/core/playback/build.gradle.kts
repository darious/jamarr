// Playback pieces both apps use: stream URL resolution, error and quality
// policies, the play-threshold tracker. No UI, no service.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.jamarr.android.core.playback"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core:api"))
    api("androidx.media3:media3-common:1.11.1")
    api("androidx.media3:media3-datasource:1.11.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}

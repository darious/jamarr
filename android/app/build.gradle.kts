import java.io.File
import java.util.Base64

/**
 * The app version comes from the release tag, not from this file.
 *
 * `android_release.yml` parses `android-vX.Y.Z` and passes both values in, so a
 * published APK always matches the tag that built it. Every other build (local,
 * CI, PR) is not a release and gets the dev placeholder. versionCode has to be a
 * monotonic integer, so it is derived arithmetically from the same semver.
 */
val jamarrVersionName: String =
    (project.findProperty("jamarrVersionName") as String?)?.takeIf { it.isNotBlank() }
        ?: "0.0.0-dev"
val jamarrVersionCode: Int =
    (project.findProperty("jamarrVersionCode") as String?)?.toIntOrNull() ?: 1

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.jamarr.android"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    // Pinned so local builds and CI use the same build-tools (AGENTS.md);
    // AGP's own default lags behind (36.0.0 for AGP 9.5).
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.jamarr.android"
        minSdk = 26
        targetSdk = 36
        versionCode = jamarrVersionCode
        versionName = jamarrVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"http://10.0.2.2:8111\"")
    }

    signingConfigs {
        create("release") {
            val keystoreB64 = System.getenv("ANDROID_KEYSTORE_B64")
            storeFile = if (keystoreB64 != null) {
                val tmpFile = File.createTempFile("jamarr", ".keystore")
                tmpFile.deleteOnExit()
                tmpFile.writeBytes(Base64.getDecoder().decode(keystoreB64))
                tmpFile
            } else {
                file("jamarr.keystore")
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
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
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
    implementation(project(":core:playback"))

    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.media3:media3-common:1.11.1")
    implementation("androidx.media3:media3-exoplayer:1.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")
    implementation("androidx.media3:media3-session:1.11.1")
    // Requeues interrupted downloads after a reboot or a network return.
    implementation("androidx.media3:media3-exoplayer-workmanager:1.11.1")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.mediarouter:mediarouter:1.9.0")
    implementation("io.coil-kt.coil3:coil-compose:3.7.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.7.0")
    implementation("com.google.android.gms:play-services-cast:23.0.0")
    implementation("com.google.android.gms:play-services-cast-framework:23.0.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    implementation("org.jupnp:org.jupnp:3.0.6") {
        exclude(group = "org.osgi")
    }
    implementation("org.jupnp:org.jupnp.support:3.0.6") {
        exclude(group = "org.osgi")
    }
    implementation("org.jupnp:org.jupnp.android:3.0.6") {
        exclude(group = "org.osgi")
    }
    implementation("org.eclipse.jetty:jetty-server:9.4.58.v20250814")
    implementation("org.eclipse.jetty:jetty-servlet:9.4.58.v20250814")
    implementation("org.eclipse.jetty:jetty-client:9.4.58.v20250814")
    implementation("javax.servlet:javax.servlet-api:3.1.0")
    implementation("org.slf4j:slf4j-api:2.0.20")
    runtimeOnly("org.slf4j:slf4j-jdk14:2.0.20")

    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")

    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:rules:1.7.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.7.0")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
}

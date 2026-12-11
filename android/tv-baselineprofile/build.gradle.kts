// Generates :tv's Baseline Profile on an emulator (`tv/baseline-profile.sh`): drives the nonMinifiedRelease build
// ("Jamarr Dev", the .debug id, so it keeps that app's sign-in) through the main journeys and writes
// tv/src/main/generated/baselineProfiles/baseline-prof.txt.
plugins {
    id("com.android.test")
    id("androidx.baselineprofile")
}

android {
    namespace = "com.jamarr.tv.baselineprofile"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    buildToolsVersion = "37.0.0"
    defaultConfig {
        minSdk = 28
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    targetProjectPath = ":tv"
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Runs on the connected device (ANDROID_SERIAL picks it); no Gradle-managed devices.
baselineProfile {
    useConnectedDevices = true
}

dependencies {
    implementation("androidx.test.ext:junit:1.3.0")
    implementation("androidx.test.uiautomator:uiautomator:2.4.1")
    implementation("androidx.benchmark:benchmark-macro-junit4:1.5.0")
}

// The app id of the build under test (com.jamarr.tv.debug) goes to the generator as an instrumentation argument.
androidComponents {
    onVariants { v ->
        val loader = v.artifacts.getBuiltArtifactsLoader()
        v.instrumentationRunnerArguments.put("targetAppId", v.testedApks.map { loader.load(it)?.applicationId ?: "" })
    }
}

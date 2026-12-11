pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "JamarrAndroid"
include(":app")
// Shared by the phone app and the TV app: the server API client (plain JVM) and
// the playback pieces that turn a track into a stream (Android library).
include(":core:api")
include(":core:playback")
// Jamarr for Google TV (com.jamarr.tv).
include(":tv")

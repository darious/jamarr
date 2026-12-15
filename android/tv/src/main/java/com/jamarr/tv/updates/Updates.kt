package com.jamarr.tv.updates

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * In-app updates from this repository's GitHub releases. Each android-vX.Y.Z release carries the TV app as
 * `jamarr-tv.apk` (plus `jamarr-tv.dm`, its Baseline Profile for Android 12+), next to the phone app's APK.
 * The TV checks at start (at most every 6 h) and from Settings › About, downloads a newer APK, checks its SHA-256
 * against GitHub's asset digest and hands it to Android's package installer. A copy that an app store installed is
 * left to that store ([InstallerInfo.updatesThisApp]).
 */

/** Where this copy of Jamarr came from, as Android knows it. Asked anew each time: it can change while Jamarr runs. */
fun interface InstallSource {
    /** The installer of record (whoever installed or updated Jamarr last); null: none (adb), or no longer installed. */
    fun installer(): InstallerInfo?
}

data class InstallerInfo(
    val packageName: String,
    /** The name people know it by; null when Android doesn't have one. */
    val label: String?,
    val enabled: Boolean,
    /** It has a screen of its own that people can open, from the launcher or as the launcher. */
    val canBeOpened: Boolean,
    /** It may install apps as part of the system, or declares that it updates apps without asking. */
    val canUpdateApps: Boolean,
    /** Android 13+: the installer said that it installed an APK file somebody had opened. */
    val openedAsFile: Boolean,
)

/**
 * Whether this installer is an app store of some kind, which will update Jamarr too, so that exactly one of them does.
 * There is no list of stores; each condition rules out something that installs once and never comes back:
 * - [InstallerInfo.canUpdateApps]: file managers and browsers, which only ask for "Install unknown apps".
 * - [InstallerInfo.canBeOpened]: the system's own installers (package installer, adb's shell, set-up and restore
 *   tools). They may install anything, but nobody opens them to look for updates.
 * - [InstallerInfo.openedAsFile]: a file manager or browser that the package installer names as the installer.
 *
 * When in doubt the answer is no: then Jamarr goes on updating itself.
 */
fun InstallerInfo.updatesThisApp(ownPackage: String): Boolean =
    packageName != ownPackage && enabled && canUpdateApps && canBeOpened && !openedAsFile

/** A published release newer than the running build. */
data class AvailableUpdate(
    val versionName: String,
    val versionCode: Int,
    val apkUrl: String,
    val apkSha256: String,
    val apkSize: Long?,
    val dmUrl: String?,
    val dmSha256: String?,
    /** The release notes' first lines. */
    val notes: List<String> = emptyList(),
)

sealed interface UpdateState {
    /** Not checked yet, or updates are off (debug builds). */
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAtMs: Long) : UpdateState
    data class Available(val update: AvailableUpdate) : UpdateState
    data class Downloading(val update: AvailableUpdate, val progress: Float) : UpdateState
    /** Handed to Android; it may show its own "Update Jamarr?" confirmation. The app restarts when it is done. */
    data class Installing(val update: AvailableUpdate) : UpdateState
    /** Android hasn't allowed Jamarr to install apps yet ("Install unknown apps"). */
    data class NeedsPermission(val update: AvailableUpdate) : UpdateState
    data class Failed(val message: String, val update: AvailableUpdate? = null) : UpdateState
    /** The app store that installed Jamarr updates it: Jamarr checks, offers and downloads nothing itself. */
    data class LeftToStore(val label: String?) : UpdateState
}

@Serializable
data class GitHubRelease(
    @SerialName("tag_name") val tagName: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val body: String? = null,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
data class GitHubAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long? = null,
    /** `sha256:<hex>`, set by GitHub for every uploaded asset. */
    val digest: String? = null,
)

object ReleasePicker {
    const val TAG_PREFIX = "android-v"
    const val APK = "jamarr-tv.apk"
    const val DM = "jamarr-tv.dm"

    /** `android-v1.13.2` → 11302, the same formula as android_release.yml; null for anything else. */
    fun versionCode(tag: String): Int? {
        val parts = tag.removePrefix(TAG_PREFIX).takeIf { tag.startsWith(TAG_PREFIX) }?.split('.') ?: return null
        if (parts.size != 3) return null
        val (major, minor, patch) = parts.map { it.toIntOrNull() ?: return null }
        return major * 10000 + minor * 100 + patch
    }

    private fun sha256(asset: GitHubAsset): String? =
        asset.digest?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.takeIf { it.length == 64 }

    /**
     * The newest published android-v* release that carries a TV APK with a checksum, if it is newer than
     * [currentCode]. Releases without a TV APK (older phone-only ones) are skipped.
     */
    fun pick(releases: List<GitHubRelease>, currentCode: Int): AvailableUpdate? {
        val best = releases.asSequence()
            .filter { !it.draft && !it.prerelease }
            .mapNotNull { r -> versionCode(r.tagName)?.let { code -> code to r } }
            .filter { (_, r) -> r.assets.any { it.name == APK && sha256(it) != null } }
            .maxByOrNull { it.first } ?: return null
        val (code, release) = best
        if (code <= currentCode) return null
        val apk = release.assets.first { it.name == APK }
        val dm = release.assets.firstOrNull { it.name == DM }?.takeIf { sha256(it) != null }
        return AvailableUpdate(
            versionName = release.tagName.removePrefix(TAG_PREFIX),
            versionCode = code,
            apkUrl = apk.url,
            apkSha256 = sha256(apk)!!,
            apkSize = apk.size,
            dmUrl = dm?.url,
            dmSha256 = dm?.let(::sha256),
            notes = release.body.orEmpty().lines().map { it.trim().removePrefix("* ").removePrefix("- ") }
                .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("**Full Changelog") }.take(6),
        )
    }
}

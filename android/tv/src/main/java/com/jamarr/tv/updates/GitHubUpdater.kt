package com.jamarr.tv.updates

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Hands a downloaded APK to Android. [PackageInstallerApk] uses PackageInstaller. */
interface ApkInstaller {
    /** Whether Android lets Jamarr install apps ("Install unknown apps"). */
    fun canInstall(): Boolean

    /** Starts the install of [apk] (with its dex metadata [dm] in the same session). The outcome arrives on [results]. */
    suspend fun install(apk: File, dm: File? = null)

    val results: Flow<InstallResult>
}

sealed interface InstallResult {
    data object Success : InstallResult
    /** The user declined Android's confirmation. */
    data object Cancelled : InstallResult
    data class Failure(val message: String) : InstallResult
}

/**
 * Updates from GitHub releases: lists [repo]'s releases, picks the newest android-v* one with a TV APK
 * ([ReleasePicker]), downloads it into [cacheDir], checks its SHA-256 and passes it to [installer], with the
 * release's dex metadata when [deviceSdk] can use it (best effort: the APK installs alone otherwise). With no
 * [repo] (debug builds) it does nothing, and neither while the app store that installed [ownPackage] updates it
 * ([installSource], asked before every check and install).
 */
class GitHubUpdater(
    val currentName: String,
    private val currentCode: Int,
    private val repo: String,
    private val client: OkHttpClient,
    private val cacheDir: File,
    private val installer: ApkInstaller,
    private val installSource: InstallSource,
    private val ownPackage: String,
    scope: CoroutineScope,
    private val deviceSdk: Int,
    private val apiBase: String = "https://api.github.com",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val enabled: Boolean = repo.isNotBlank()
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = mutable.asStateFlow()
    private val lock = Mutex()
    private var lastCheckAt: Long? = null
    private var available: AvailableUpdate? = null
    /** The APK of an install that included a .dm: if Android refuses that, it gets the APK alone. */
    @Volatile private var withDm: File? = null
    private val json = Json { ignoreUnknownKeys = true }

    init {
        scope.launch {
            installer.results.collect { result ->
                val update = available
                val apk = withDm
                withDm = null
                if (result is InstallResult.Failure && apk != null && update != null) {
                    try {
                        installer.install(apk)
                        return@collect
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // reported below, with Android's reason for the first attempt
                    }
                }
                mutable.value = when (result) {
                    InstallResult.Success -> mutable.value
                    InstallResult.Cancelled -> update?.let { UpdateState.Available(it) } ?: UpdateState.Idle
                    is InstallResult.Failure -> UpdateState.Failed("The update didn't install: ${result.message}", update)
                }
            }
        }
        scope.launch(Dispatchers.IO) { removeOldDownloads() }
    }

    /**
     * Looks for a newer release, unless an app store updates this copy. Call it each time the app comes to the front.
     * Without [force], skips when the last check is recent.
     */
    suspend fun check(force: Boolean = false) {
        if (!enabled) return
        lock.withLock {
            val s = mutable.value
            if (s is UpdateState.Downloading || s is UpdateState.Installing) return
            if (leftToStore()) return
            val last = lastCheckAt
            val recent = last != null && clock() - last < CHECK_EVERY_MS
            if (!force && recent && s !is UpdateState.Failed && s !is UpdateState.LeftToStore) return
            mutable.value = UpdateState.Checking
            mutable.value = try {
                val update = ReleasePicker.pick(fetchReleases(), currentCode)
                lastCheckAt = clock()
                available = update
                if (update != null) UpdateState.Available(update) else UpdateState.UpToDate(clock())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateState.Failed("Couldn't check for updates: ${e.reason()}")
            }
        }
    }

    /** Downloads the available update, verifies it and starts the install. */
    suspend fun install() {
        lock.withLock {
            if (leftToStore()) return
            val update = available ?: return
            if (!installer.canInstall()) {
                mutable.value = UpdateState.NeedsPermission(update)
                return
            }
            try {
                val apk = download(update.apkUrl, update.apkSha256, "jamarr-tv-${update.versionCode}.apk", update)
                val dm = if (deviceSdk >= DM_MIN_SDK && update.dmUrl != null && update.dmSha256 != null) {
                    runCatching { download(update.dmUrl, update.dmSha256, "jamarr-tv-${update.versionCode}.dm", null) }.getOrNull()
                } else null
                mutable.value = UpdateState.Installing(update)
                if (dm == null) {
                    installer.install(apk)
                } else {
                    try {
                        withDm = apk
                        installer.install(apk, dm)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        withDm = null
                        installer.install(apk)
                    }
                }
            } catch (e: CancellationException) {
                mutable.value = UpdateState.Available(update)
                throw e
            } catch (e: Exception) {
                mutable.value = UpdateState.Failed("The update didn't download: ${e.reason()}", update)
            }
        }
    }

    /** Whether an app store updates this copy now; if so, forgets what was found here. */
    private suspend fun leftToStore(): Boolean {
        val store = withContext(Dispatchers.IO) { installSource.installer() }?.takeIf { it.updatesThisApp(ownPackage) } ?: return false
        available = null
        mutable.value = UpdateState.LeftToStore(store.label)
        return true
    }

    private suspend fun fetchReleases(): List<GitHubRelease> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$apiBase/repos/$repo/releases?per_page=30")
            .header("Accept", "application/vnd.github+json")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .build()
        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw IOException("GitHub answered ${r.code}")
            json.decodeFromString<List<GitHubRelease>>(r.body.string())
        }
    }

    /** Downloads [url] to [name] in the cache, checking [sha256]; progress is shown when [update] is given. */
    private suspend fun download(url: String, sha256: String, name: String, update: AvailableUpdate?): File = withContext(Dispatchers.IO) {
        val dir = File(cacheDir, DIR).apply { mkdirs() }
        val target = File(dir, name)
        if (target.isFile && sha256(target).equals(sha256, ignoreCase = true)) return@withContext target
        if (update != null) mutable.value = UpdateState.Downloading(update, 0f)
        val part = File(dir, "$name.part")
        val digest = MessageDigest.getInstance("SHA-256")
        client.newCall(Request.Builder().url(url).cacheControl(CacheControl.FORCE_NETWORK).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("the server answered ${r.code}")
            val total = r.body.contentLength().takeIf { it > 0 } ?: update?.apkSize ?: -1L
            var done = 0L
            var shown = 0f
            r.body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (update != null && total > 0) {
                            val p = (done.toFloat() / total).coerceAtMost(1f)
                            if (p - shown >= 0.01f) {
                                shown = p
                                mutable.value = UpdateState.Downloading(update, p)
                            }
                        }
                    }
                }
            }
        }
        if (!digest.digest().toHex().equals(sha256, ignoreCase = true)) {
            part.delete()
            throw IOException("the file was damaged on the way (checksum mismatch)")
        }
        target.delete()
        if (!part.renameTo(target)) throw IOException("couldn't save the file")
        target
    }

    /** Downloads of this build or older are installed already. */
    private fun removeOldDownloads() {
        File(cacheDir, DIR).listFiles()?.forEach { f ->
            val code = f.name.removePrefix("jamarr-tv-").substringBefore('.').toIntOrNull()
            if (code == null || code <= currentCode) f.delete()
        }
    }

    companion object {
        const val DIR = "updates"
        /** Background checks (app start) at most this often. */
        const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
        /** The .dm's profile format (015) is read from Android 12. */
        const val DM_MIN_SDK = 31

        internal fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().toHex()
        }

        private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

        private fun Exception.reason(): String = when (this) {
            is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
                "GitHub isn't reachable"
            is kotlinx.serialization.SerializationException -> "GitHub's answer was unreadable"
            else -> message ?: javaClass.simpleName
        }
    }
}

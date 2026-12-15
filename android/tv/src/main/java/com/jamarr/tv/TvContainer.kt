package com.jamarr.tv

import android.app.Application
import android.os.Build
import androidx.compose.runtime.staticCompositionLocalOf
import com.jamarr.android.auth.TokenHolder
import com.jamarr.android.data.JamarrApiClient
import com.jamarr.android.data.JamarrCookieJar
import com.jamarr.android.playback.StreamUrlResolver
import com.jamarr.tv.data.TvSettings
import com.jamarr.tv.player.TvPlayer
import com.jamarr.tv.updates.AndroidInstallSource
import com.jamarr.tv.updates.GitHubUpdater
import com.jamarr.tv.updates.PackageInstallerApk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Artwork URLs for the signed-in server (the art endpoint needs no token). */
class ArtUrls(private val api: JamarrApiClient, private val server: () -> String) {
    /** [sizePx] is the longest edge shown; the server resizes to fit. */
    fun url(sha1: String?, sizePx: Int): String? {
        val s = server()
        if (s.isBlank()) return null
        return api.artworkUrl(s, sha1, sizePx)
    }
}

val LocalArt = staticCompositionLocalOf<ArtUrls> { error("no ArtUrls") }

/**
 * The app's wiring (no DI framework): settings, the server API client (shared :core:api, with the refresh cookie
 * jar), the player, the updater. Built by [JamarrTvApp]; the playback service reaches it through the Application.
 */
class TvContainer(val app: Application) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = TvSettings(app)
    val tokenHolder = TokenHolder()
    private val cookieJar = JamarrCookieJar(settings)

    /** The server the TV talks to; empty until signed in. Read by the stream resolver on loader threads. */
    @Volatile var serverUrl: String = ""
        private set

    /** Stream quality asked of the server. */
    @Volatile var quality: String = "original"
        private set

    /** Completes once settings, cookies and token are loaded. */
    val ready = CompletableDeferred<Unit>()

    /** null while loading; false sends the UI to sign-in. */
    private val signedInState = MutableStateFlow<Boolean?>(null)
    val signedIn: StateFlow<Boolean?> = signedInState.asStateFlow()

    private val displayNameState = MutableStateFlow("")
    val displayName: StateFlow<String> = displayNameState.asStateFlow()

    val api = JamarrApiClient(
        tokenHolder = tokenHolder,
        cookieJar = cookieJar,
        onTokenRefreshed = { settings.saveAccessToken(it) },
        onRefreshFailed = { settings.saveAccessToken("") },
        onForceLogout = { signOutLocally() },
    )

    val art = ArtUrls(api) { serverUrl }

    /** Set by the playback service when it starts. */
    @Volatile var streamResolver: StreamUrlResolver? = null
    val nowPlayingLabels = MutableStateFlow<StreamUrlResolver.Labels?>(null)

    val player: TvPlayer by lazy { TvPlayer(app, scope) { sha -> art.url(sha, 600) } }

    val updater = GitHubUpdater(
        currentName = BuildConfig.VERSION_NAME,
        currentCode = BuildConfig.VERSION_CODE,
        repo = BuildConfig.UPDATE_REPO,
        client = OkHttpClient(),
        cacheDir = app.cacheDir,
        installer = PackageInstallerApk(app),
        installSource = AndroidInstallSource(app),
        ownPackage = app.packageName,
        scope = scope,
        deviceSdk = Build.VERSION.SDK_INT,
    )

    fun start() {
        scope.launch {
            cookieJar.prime()
            val stored = settings.current()
            serverUrl = stored.serverUrl
            quality = stored.quality
            tokenHolder.set(stored.accessToken)
            displayNameState.value = stored.displayName
            // A saved refresh cookie is the session; the access token is short-lived and refreshed on the first 401.
            signedInState.value = stored.serverUrl.isNotBlank() && settings.loadCookies().isNotEmpty()
            ready.complete(Unit)
        }
        scope.launch { updater.check() }
    }

    /** Device-code sign-in finished: the cookie jar already holds the refresh cookie. */
    suspend fun onSignedIn(server: String, accessToken: String, name: String) {
        settings.saveServer(server)
        settings.saveSession(accessToken, name)
        serverUrl = server
        tokenHolder.set(accessToken)
        displayNameState.value = name
        signedInState.value = true
    }

    suspend fun setServer(server: String) {
        settings.saveServer(server)
        serverUrl = server
    }

    suspend fun setQuality(value: String) {
        settings.saveQuality(value)
        quality = value
    }

    /** Settings › Sign out: ends the server session too. */
    suspend fun signOut() {
        val server = serverUrl
        if (server.isNotBlank()) runCatching { api.logout(server) }
        signOutLocally()
    }

    private suspend fun signOutLocally() {
        player.stop()
        cookieJar.clear()
        settings.clearSession()
        tokenHolder.clear()
        displayNameState.value = ""
        signedInState.value = false
    }
}

val LocalContainer = staticCompositionLocalOf<TvContainer> { error("no TvContainer") }

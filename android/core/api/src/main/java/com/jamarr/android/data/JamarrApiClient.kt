package com.jamarr.android.data

import com.jamarr.android.auth.TokenHolder
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class JamarrApiException(
    val statusCode: Int,
    message: String,
) : Exception(message)

class JamarrApiClient(
    private val tokenHolder: TokenHolder = TokenHolder(),
    cookieJar: CookieJar = CookieJar.NO_COOKIES,
    private val onTokenRefreshed: suspend (String) -> Unit = {},
    private val onRefreshFailed: suspend () -> Unit = {},
    private val onForceLogout: suspend () -> Unit = {},
    private val json: Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    },
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val callbackScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Cooldown after a refresh fails to prevent loops (e.g. background loops
    // that keep firing requests while the refresh token is permanently invalid).
    @Volatile private var refreshFailedAtMs: Long = 0L
    private val refreshCooldownMs: Long = 60_000L

    companion object {
        private val globalRefreshLock = Any()
        private const val MAX_REFRESH_FAILURES = 2
        @Volatile
        var consecutiveRefreshFailures: Int = 0
    }

    private val authInterceptor = Interceptor { chain ->
        val original = chain.request()
        val path = original.url.encodedPath
        val skip = path.endsWith("/api/auth/login") || path.endsWith("/api/auth/refresh")
        if (skip || original.header("Authorization") != null) {
            return@Interceptor chain.proceed(original)
        }
        val token = tokenHolder.get()
        val request = if (token.isNotBlank()) {
            original.newBuilder().header("Authorization", "Bearer $token").build()
        } else original
        chain.proceed(request)
    }

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .writeTimeout(5, java.util.concurrent.TimeUnit.SECONDS)
        .cookieJar(cookieJar)
        .addInterceptor(authInterceptor)
        .authenticator { _, response ->
            handleAuthChallenge(response)
        }
        .build()

    private fun handleAuthChallenge(response: Response): Request? {
        val req = response.request
        val path = req.url.encodedPath
        if (path.endsWith("/api/auth/login") || path.endsWith("/api/auth/refresh")) return null
        if (response.priorResponse != null) return null
        val failedAuth = req.header("Authorization")
        val failedToken = failedAuth?.removePrefix("Bearer ")?.trim()
        val newToken = refreshTokenSync(req.url, failedToken) ?: return null
        return req.newBuilder().header("Authorization", "Bearer $newToken").build()
    }

    private fun refreshTokenSync(originalUrl: HttpUrl, failedToken: String?): String? {
        synchronized(globalRefreshLock) {
            val current = tokenHolder.get()
            if (current.isNotBlank() && current != failedToken) {
                return current
            }
            val now = System.currentTimeMillis()
            val sinceFailure = now - refreshFailedAtMs
            if (refreshFailedAtMs > 0L && sinceFailure < refreshCooldownMs) {
                // Recent refresh failure — don't hammer the server. Caller
                // should treat this as an auth failure and stop retrying.
                return null
            }
            val refreshUrl = originalUrl.newBuilder()
                .encodedPath("/api/auth/refresh")
                .query(null)
                .fragment(null)
                .build()
            val refreshRequest = Request.Builder()
                .url(refreshUrl)
                .post("".toRequestBody(jsonMediaType))
                .build()
            val newToken = runCatching {
                httpClient.newCall(refreshRequest).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body.string()
                    json.decodeFromString<RefreshResponse>(body).accessToken
                }
            }.getOrNull()
            return if (newToken.isNullOrBlank()) {
                refreshFailedAtMs = System.currentTimeMillis()
                consecutiveRefreshFailures++
                tokenHolder.clear()
                if (consecutiveRefreshFailures >= MAX_REFRESH_FAILURES) {
                    callbackScope.launch { onForceLogout() }
                } else {
                    callbackScope.launch { onRefreshFailed() }
                }
                null
            } else {
                refreshFailedAtMs = 0L
                consecutiveRefreshFailures = 0
                tokenHolder.set(newToken)
                callbackScope.launch { onTokenRefreshed(newToken) }
                newToken
            }
        }
    }

    suspend fun login(
        serverUrl: String,
        username: String,
        password: String,
    ): LoginResponse = withContext(Dispatchers.IO) {
        val body = json.encodeToString(LoginRequest(username, password)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/auth/login"))
            .post(body)
            .build()

        val response = execute<LoginResponse>(request)
        consecutiveRefreshFailures = 0
        response
    }

    suspend fun search(
        serverUrl: String,
        accessToken: String,
        query: String,
    ): SearchResponse = withContext(Dispatchers.IO) {
        val url = apiUrl(serverUrl, "/api/search")
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("q", query)
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        execute(request)
    }

    suspend fun home(
        serverUrl: String,
        accessToken: String,
        limit: Int = 20,
    ): HomeContent = withContext(Dispatchers.IO) {
        // The five rows are independent: fetch them together (one after another took ~1.5 s on a TV over HTTPS).
        coroutineScope {
            val newReleases = async { get<List<HomeAlbum>>(serverUrl, "/api/home/new-releases", limit) }
            val recentlyAdded = async { get<List<HomeAlbum>>(serverUrl, "/api/home/recently-added-albums", limit) }
            val recentlyPlayed = async { get<List<HomeAlbum>>(serverUrl, "/api/history/albums", limit) }
            val discover = async { get<List<HomeArtist>>(serverUrl, "/api/home/discover-artists", limit) }
            val playedArtists = async { get<List<HomeArtist>>(serverUrl, "/api/history/artists", limit) }
            HomeContent(
                newReleases = newReleases.await(),
                recentlyAddedAlbums = recentlyAdded.await(),
                recentlyPlayedAlbums = recentlyPlayed.await(),
                discoverArtists = discover.await(),
                recentlyPlayedArtists = playedArtists.await(),
            )
        }
    }

    /** The user's recently played artists, most recent first, at most [limit]. */
    suspend fun historyArtists(serverUrl: String, accessToken: String, limit: Int): List<HomeArtist> =
        withContext(Dispatchers.IO) { get(serverUrl, "/api/history/artists", limit) }

    /** The user's recently played albums, most recent first, at most [limit]. */
    suspend fun historyAlbums(serverUrl: String, accessToken: String, limit: Int): List<HomeAlbum> =
        withContext(Dispatchers.IO) { get(serverUrl, "/api/history/albums", limit) }

    /** Albums most recently added to the library, at most [limit]. */
    suspend fun recentlyAddedAlbums(serverUrl: String, accessToken: String, limit: Int): List<HomeAlbum> =
        withContext(Dispatchers.IO) { get(serverUrl, "/api/home/recently-added-albums", limit) }

    suspend fun albumTracks(
        serverUrl: String,
        accessToken: String,
        album: String? = null,
        artist: String? = null,
        albumMbid: String? = null,
    ): List<SearchTrack> = withContext(Dispatchers.IO) {
        val builder = apiUrl(serverUrl, "/api/tracks").toHttpUrl().newBuilder()
        if (!albumMbid.isNullOrBlank()) builder.addQueryParameter("album_mbid", albumMbid)
        if (!album.isNullOrBlank()) builder.addQueryParameter("album", album)
        if (!artist.isNullOrBlank()) builder.addQueryParameter("artist", artist)

        val request = Request.Builder()
            .url(builder.build())
            .get()
            .build()

        execute(request)
    }

    /** Tracks by id (any order), e.g. to rebuild a Cast queue from the ids a receiver reports. */
    suspend fun tracksByIds(
        serverUrl: String,
        ids: List<Long>,
    ): List<SearchTrack> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val url = apiUrl(serverUrl, "/api/tracks").toHttpUrl().newBuilder()
            .addQueryParameter("ids", ids.joinToString(","))
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .build()
        execute(request)
    }

    suspend fun albumDetail(
        serverUrl: String,
        accessToken: String,
        albumMbid: String? = null,
        artistMbid: String? = null,
    ): AlbumDetail? = withContext(Dispatchers.IO) {
        val builder = apiUrl(serverUrl, "/api/albums").toHttpUrl().newBuilder()
        if (!albumMbid.isNullOrBlank()) builder.addQueryParameter("album_mbid", albumMbid)
        if (!artistMbid.isNullOrBlank()) builder.addQueryParameter("artist_mbid", artistMbid)

        val request = Request.Builder()
            .url(builder.build())
            .get()
            .build()

        val results: List<AlbumDetail> = execute(request)
        results.firstOrNull()
    }

    suspend fun artistAlbums(
        serverUrl: String,
        accessToken: String,
        artistMbid: String,
    ): List<AlbumDetail> = withContext(Dispatchers.IO) {
        val url = apiUrl(serverUrl, "/api/albums")
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("artist_mbid", artistMbid)
            .build()

        val request = Request.Builder().url(url).get().build()
        execute(request)
    }

    suspend fun artistDetail(
        serverUrl: String,
        accessToken: String,
        mbid: String? = null,
        name: String? = null,
    ): ArtistDetail? = withContext(Dispatchers.IO) {
        val builder = apiUrl(serverUrl, "/api/artists").toHttpUrl().newBuilder()
        if (!mbid.isNullOrBlank()) builder.addQueryParameter("mbid", mbid)
        if (!name.isNullOrBlank()) builder.addQueryParameter("name", name)

        val request = Request.Builder()
            .url(builder.build())
            .get()
            .build()

        val results: List<ArtistDetail> = execute(request)
        results.firstOrNull()
    }

    suspend fun playlists(
        serverUrl: String,
        accessToken: String,
    ): List<PlaylistSummary> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/playlists"))
            .get()
            .build()
        execute(request)
    }

    suspend fun playlistDetail(
        serverUrl: String,
        accessToken: String,
        id: Long,
    ): PlaylistDetail = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/playlists/$id"))
            .get()
            .build()
        execute(request)
    }

    suspend fun chart(
        serverUrl: String,
        accessToken: String,
    ): List<ChartAlbum> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/charts"))
            .get()
            .build()
        execute(request)
    }

    suspend fun historyStats(
        serverUrl: String,
        accessToken: String,
        from: String? = null,
        to: String? = null,
        scope: String = "mine",
        source: String = "all",
    ): HistoryStats = withContext(Dispatchers.IO) {
        val builder = apiUrl(serverUrl, "/api/history/stats").toHttpUrl().newBuilder()
            .addQueryParameter("scope", scope)
            .addQueryParameter("source", source)
        if (!from.isNullOrBlank()) builder.addQueryParameter("from", from)
        if (!to.isNullOrBlank()) builder.addQueryParameter("to", to)

        val request = Request.Builder()
            .url(builder.build())
            .get()
            .build()
        execute(request)
    }

    suspend fun recentlyPlayedTracks(
        serverUrl: String,
        accessToken: String,
        limit: Int = 30,
    ): List<SearchTrack> = withContext(Dispatchers.IO) {
        val url = apiUrl(serverUrl, "/api/history/tracks")
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("scope", "mine")
            .build()
        val request = Request.Builder().url(url).get().build()
        val entries: List<PlaybackHistoryEntry> = execute(request)
        val seen = HashSet<Long>()
        entries.mapNotNull { e ->
            val t = e.track ?: return@mapNotNull null
            if (!seen.add(t.id)) return@mapNotNull null
            SearchTrack(
                id = t.id,
                title = t.title,
                artist = t.artist,
                album = t.album,
                mbReleaseId = t.mbReleaseId,
                durationSeconds = t.durationSeconds,
                artSha1 = t.artSha1,
            )
        }
    }

    suspend fun streamUrl(
        serverUrl: String,
        accessToken: String,
        trackId: Long,
        rendererKind: String? = null,
        quality: String? = null,
    ): String = streamUrlInfo(serverUrl, accessToken, trackId, rendererKind, quality).url

    suspend fun streamUrlInfo(
        serverUrl: String,
        accessToken: String,
        trackId: Long,
        rendererKind: String? = null,
        quality: String? = null,
    ): StreamUrlResponse = withContext(Dispatchers.IO) {
        val url = apiUrl(serverUrl, "/api/stream-url/$trackId")
            .toHttpUrl()
            .newBuilder()
            .apply {
                if (!rendererKind.isNullOrBlank()) {
                    addQueryParameter("renderer_kind", rendererKind)
                }
                if (!quality.isNullOrBlank()) {
                    addQueryParameter("quality", quality)
                }
            }
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        val response = execute<StreamUrlResponse>(request)
        response.copy(url = resolveUrl(serverUrl, response.url))
    }

    suspend fun favoriteArtists(
        serverUrl: String,
        accessToken: String,
    ): List<FavoriteArtist> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/favorites/artists"))
            .get()
            .build()
        execute(request)
    }

    suspend fun favoriteReleases(
        serverUrl: String,
        accessToken: String,
    ): List<FavoriteRelease> = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/favorites/releases"))
            .get()
            .build()
        execute(request)
    }

    suspend fun setArtistFavorite(
        serverUrl: String,
        accessToken: String,
        artistMbid: String,
        favorite: Boolean,
    ): Unit = withContext(Dispatchers.IO) {
        val body = json.encodeToString(FavoriteToggleRequest(favorite)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/favorites/artists/$artistMbid"))
            .put(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun setAlbumFavorite(
        serverUrl: String,
        accessToken: String,
        albumMbid: String,
        favorite: Boolean,
    ): Unit = withContext(Dispatchers.IO) {
        val body = json.encodeToString(FavoriteToggleRequest(favorite)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/favorites/releases/$albumMbid"))
            .put(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun logout(serverUrl: String): Unit = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/auth/logout"))
            .post("".toRequestBody(jsonMediaType))
            .build()
        runCatching {
            httpClient.newCall(request).execute().use { /* best-effort */ }
        }
    }

    fun artworkUrl(serverUrl: String, artSha1: String?, maxSize: Int = 400): String? {
        if (artSha1.isNullOrBlank()) return null
        return resolveUrl(serverUrl, "/api/art/file/$artSha1?max_size=$maxSize")
    }

    suspend fun fetchArtworkBytes(
        serverUrl: String,
        artSha1: String?,
        maxSize: Int = 400,
    ): ByteArray? = withContext(Dispatchers.IO) {
        val url = artworkUrl(serverUrl, artSha1, maxSize) ?: return@withContext null
        val request = Request.Builder().url(url).get().build()
        runCatching {
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body.bytes()
            }
        }.getOrNull()
    }

    /**
     * Uploads plays made offline. Safe to resend: the server skips a play it
     * already holds for this user, track and start time.
     */
    suspend fun uploadOfflinePlays(
        serverUrl: String,
        clientId: String?,
        plays: List<OfflinePlayUpload>,
    ): OfflinePlayResult = withContext(Dispatchers.IO) {
        val body = json.encodeToString(OfflinePlayBatch(clientId, plays)).toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/history/offline"))
            .post(body)
            .build()
        execute(request)
    }

    /**
     * True when the server answers `/api/health`. Unauthenticated, and the one
     * route that proves the API works rather than just the static SPA.
     */
    /** Starts device-code sign-in (the TV app); [clientName] is shown on /activate. */
    suspend fun startDeviceSignIn(serverUrl: String, clientName: String): DeviceCodeStart =
        withContext(Dispatchers.IO) {
            val body = buildJsonObject { put("client_name", clientName) }.toString().toRequestBody(jsonMediaType)
            val request = Request.Builder().url(apiUrl(serverUrl, "/api/auth/device/start")).post(body).build()
            execute(request)
        }

    /**
     * One poll of a device code. On approval the server sets the refresh cookie (kept by this client's cookie
     * jar) and returns an access token, exactly as `/api/auth/login` does.
     */
    suspend fun pollDeviceSignIn(serverUrl: String, deviceCode: String): DevicePoll = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("device_code", deviceCode) }.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder().url(apiUrl(serverUrl, "/api/auth/device/poll")).post(body).build()
        val call = httpClient.newCall(request)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { r ->
                            val text = r.body.string()
                            when (r.code) {
                                200 -> json.decodeFromString<DeviceLoginResponse>(text).let {
                                    consecutiveRefreshFailures = 0
                                    DevicePoll.Approved(it.accessToken, it.username, it.displayName)
                                }
                                202 -> DevicePoll.Pending
                                429 -> DevicePoll.SlowDown
                                403 -> DevicePoll.Denied
                                410, 404 -> DevicePoll.Expired
                                else -> throw JamarrApiException(r.code, errorMessage(r.code, text))
                            }
                        }
                    }
                    if (cont.isActive) result.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
                }
            })
        }
    }

    /** Artists for the A–Z grid: one letter ([startsWith], "#" for digits) or the user's favourites. */
    suspend fun artists(
        serverUrl: String,
        startsWith: String? = null,
        favoriteOnly: Boolean = false,
    ): List<ArtistSummary> = withContext(Dispatchers.IO) {
        val builder = apiUrl(serverUrl, "/api/artists").toHttpUrl().newBuilder()
        if (!startsWith.isNullOrBlank()) builder.addQueryParameter("starts_with", startsWith)
        if (favoriteOnly) builder.addQueryParameter("favorite_only", "true")
        execute(Request.Builder().url(builder.build()).get().build())
    }

    /** The first letters that have artists ("#" for digits and symbols), in order. */
    suspend fun artistIndex(serverUrl: String): List<String> = withContext(Dispatchers.IO) {
        execute(Request.Builder().url(apiUrl(serverUrl, "/api/artists/index")).get().build())
    }

    /** Plays, newest first, as the web History page lists them. Dates are `yyyy-MM-dd`. */
    suspend fun historyPlays(
        serverUrl: String,
        from: String,
        to: String,
        scope: String = "mine",
        source: String = "all",
        limit: Int = 50,
    ): List<PlaybackHistoryEntry> = withContext(Dispatchers.IO) {
        val url = apiUrl(serverUrl, "/api/history/tracks").toHttpUrl().newBuilder()
            .addQueryParameter("from", from)
            .addQueryParameter("to", to)
            .addQueryParameter("scope", scope)
            .addQueryParameter("source", source)
            .addQueryParameter("limit", limit.toString())
            .build()
        execute(Request.Builder().url(url).get().build())
    }

    suspend fun isServerReachable(serverUrl: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(apiUrl(serverUrl, "/api/health")).get().build()
            httpClient.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    fun normalizeServerUrl(serverUrl: String): String {
        val trimmed = serverUrl.trim().trimEnd('/')
        require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            "Server URL must start with http:// or https://"
        }
        return trimmed
    }

    fun resolveUrl(serverUrl: String, value: String): String {
        val base = URI(normalizeServerUrl(serverUrl))
        return base.resolve(value).toString()
    }

    private fun apiUrl(serverUrl: String, path: String): String = resolveUrl(serverUrl, path)

    private suspend inline fun <reified T> get(
        serverUrl: String,
        path: String,
        limit: Int,
    ): T {
        val url = apiUrl(serverUrl, path)
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("limit", limit.toString())
            .build()

        val request = Request.Builder()
            .url(url)
            .get()
            .build()

        return execute(request)
    }

    suspend fun reportQueue(
        serverUrl: String,
        clientId: String,
        tracks: List<SearchTrack>,
        startIndex: Int,
    ) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("start_index", startIndex)
            put("queue", buildJsonArray {
                tracks.forEach { t ->
                    add(buildJsonObject {
                        put("id", t.id)
                        put("title", t.title)
                        put("artist", t.artist ?: "Unknown Artist")
                        put("album", t.album ?: "Unknown Album")
                        put("duration_seconds", t.durationSeconds ?: 0.0)
                        t.artSha1?.let { put("art_sha1", it) }
                        t.mbReleaseId?.let { put("mb_release_id", it) }
                    })
                }
            })
        }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/queue"))
            .header("X-Jamarr-Client-Id", clientId)
            .post(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun reportIndex(
        serverUrl: String,
        clientId: String,
        index: Int,
    ) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("index", index) }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/index"))
            .header("X-Jamarr-Client-Id", clientId)
            .post(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun reportProgress(
        serverUrl: String,
        clientId: String,
        positionSeconds: Double,
        isPlaying: Boolean,
    ) = withContext(Dispatchers.IO) {
        val payload = buildJsonObject {
            put("position_seconds", positionSeconds)
            put("is_playing", isPlaying)
        }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/progress"))
            .header("X-Jamarr-Client-Id", clientId)
            .post(body)
            .build()
        runCatching {
            httpClient.newCall(request).execute().use { it.body.string() }
        }
    }

    suspend fun getRenderers(
        serverUrl: String,
        refresh: Boolean = false,
    ): List<Renderer> = withContext(Dispatchers.IO) {
        val builder = apiUrl(serverUrl, "/api/renderers").toHttpUrl().newBuilder()
        if (refresh) builder.addQueryParameter("refresh", "true")
        val request = Request.Builder().url(builder.build()).get().build()
        execute(request)
    }

    suspend fun setRenderer(
        serverUrl: String,
        clientId: String,
        rendererIdOrUdn: String,
    ): Unit = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("renderer_id", rendererIdOrUdn) }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/renderer"))
            .header("X-Jamarr-Client-Id", clientId)
            .post(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun getPlayerState(
        serverUrl: String,
        clientId: String,
    ): PlayerStateResponse = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/state"))
            .header("X-Jamarr-Client-Id", clientId)
            .get()
            .build()
        execute(request)
    }

    suspend fun remotePause(
        serverUrl: String,
        clientId: String,
    ): Unit = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/pause"))
            .header("X-Jamarr-Client-Id", clientId)
            .post("".toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun remoteResume(
        serverUrl: String,
        clientId: String,
    ): Unit = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/resume"))
            .header("X-Jamarr-Client-Id", clientId)
            .post("".toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun remoteSeek(
        serverUrl: String,
        clientId: String,
        seconds: Double,
    ): Unit = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("seconds", seconds) }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/seek"))
            .header("X-Jamarr-Client-Id", clientId)
            .post(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun remoteVolume(
        serverUrl: String,
        clientId: String,
        percent: Int,
    ): Unit = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("percent", percent) }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/volume"))
            .header("X-Jamarr-Client-Id", clientId)
            .post(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun remotePlay(
        serverUrl: String,
        clientId: String,
        trackId: Long,
    ): Unit = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("track_id", trackId) }
        val body = payload.toString().toRequestBody(jsonMediaType)
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/play"))
            .header("X-Jamarr-Client-Id", clientId)
            .post(body)
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    suspend fun remoteClearQueue(
        serverUrl: String,
        clientId: String,
    ): Unit = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(apiUrl(serverUrl, "/api/player/queue/clear"))
            .header("X-Jamarr-Client-Id", clientId)
            .post("".toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val b = response.body.string()
                throw JamarrApiException(response.code, errorMessage(response.code, b))
            }
        }
    }

    private suspend inline fun <reified T> execute(request: Request): T = json.decodeFromString(awaitBody(request))

    /**
     * Runs the call asynchronously and cancels it when the caller's coroutine
     * is cancelled: a browse request the car has moved on from stops using the
     * network instead of completing into a cache nobody reads (#321).
     */
    private suspend fun awaitBody(request: Request): String = suspendCancellableCoroutine { cont ->
        val call = httpClient.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    val outcome = runCatching {
                        response.use { r ->
                            val body = r.body.string()
                            if (!r.isSuccessful) throw JamarrApiException(r.code, errorMessage(r.code, body))
                            body
                        }
                    }
                    if (!cont.isActive) return
                    outcome.fold({ cont.resume(it) }, { cont.resumeWithException(it) })
                }
            },
        )
    }

    private fun errorMessage(statusCode: Int, body: String): String {
        val detail = runCatching {
            val element = json.parseToJsonElement(body)
            val value = (element as? JsonObject)?.get("detail")
            when (value) {
                is JsonPrimitive -> value.jsonPrimitive.contentOrNull
                else -> value?.toString()
            }
        }.getOrNull()

        return detail?.takeIf { it.isNotBlank() }
            ?: body.takeIf { it.isNotBlank() }
            ?: "Jamarr request failed with HTTP $statusCode"
    }
}

package com.jamarr.android.playback

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.ListenableFuture
import com.jamarr.android.JamarrApplication
import com.jamarr.android.MainActivity
import com.jamarr.android.auth.SettingsStore
import com.jamarr.android.auth.TokenHolder
import com.jamarr.android.data.JamarrApiClient
import com.jamarr.android.data.JamarrApiException
import com.jamarr.android.data.LibraryChange
import com.jamarr.android.data.SearchTrack
import com.jamarr.android.download.RoomDownloadedLibrary
import com.jamarr.android.download.db.DownloadRecordState
import com.jamarr.android.history.PlayThresholdTracker
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

@OptIn(markerClass = [UnstableApi::class])
class JamarrPlaybackService : MediaLibraryService() {
    private var librarySession: MediaLibrarySession? = null

    // Report/telemetry work runs here. Without a handler an uncaught throw in a
    // root coroutine reaches the thread's default handler and kills the process,
    // so any API failure during playback would crash the app.
    private val serviceExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(TAG, "Playback service coroutine failed", throwable)
    }
    private val serviceScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO + serviceExceptionHandler)
    private val serverUrl = AtomicReference("")

    private val activeQuality = AtomicReference("original")
    private val adaptiveQualityPolicy = AdaptiveStreamQualityPolicy()
    private val downgradeInFlight = AtomicBoolean(false)

    // Per-network streaming ceilings (#328). `reloadingQueue` marks our own
    // setMediaItems calls so they are not mistaken for a new queue.
    private val streamingPrefs = AtomicReference(StreamingQualityPrefs())
    private val reloadingQueue = AtomicBoolean(false)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null

    // Session buttons (#329): shuffle, repeat and favourite-album, rebuilt on
    // every state change so the car shows confirmed state, never a guess.
    private lateinit var favourites: AlbumFavourites
    private var favouriteLookup: Job? = null

    // Terminal errors: classified, retried within a budget, then surfaced.
    private val errorPolicy = PlaybackErrorPolicy()
    private var recoveryJob: Job? = null
    private var audioManager: AudioManager? = null

    // Settings are read off the main thread, so everything that needs a server
    // URL or token waits on this instead of blocking service creation. The car
    // connects by starting the service, which makes onCreate an ANR-sensitive
    // path.
    private val settingsLoaded = CompletableDeferred<Unit>()
    private lateinit var settingsStore: SettingsStore
    private lateinit var tokenHolder: TokenHolder
    private lateinit var apiClient: JamarrApiClient
    private lateinit var libraryProvider: JamarrLibraryProvider
    private lateinit var mediaCache: JamarrMediaCache
    private lateinit var streamResolver: StreamUrlResolver
    private lateinit var prefetcher: StreamPrefetcher
    private lateinit var connectivityManager: ConnectivityManager
    private val wifiOnlyTransfers = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()

        val app = applicationContext as JamarrApplication
        tokenHolder = app.tokenHolder
        mediaCache = app.mediaCache
        val cookieJar = app.cookieJar
        settingsStore = SettingsStore(applicationContext)
        connectivityManager = getSystemService(ConnectivityManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)

        val authFailed = AtomicBoolean(false)

        apiClient = JamarrApiClient(
            tokenHolder = tokenHolder,
            cookieJar = cookieJar,
            onTokenRefreshed = { token -> settingsStore.saveAccessToken(token) },
            onRefreshFailed = {
                settingsStore.clearAccessToken()
                authFailed.set(true)
            },
            onForceLogout = {
                settingsStore.clearAccessToken()
                cookieJar.clear()
                authFailed.set(true)
            },
        )

        favourites = AlbumFavourites(apiClient, credentials = { serverUrl.get() to tokenHolder.get() })

        // Built before anything can reach it: the coroutines below run as soon
        // as they are launched, and a lateinit read from one of them would race
        // service creation.
        libraryProvider = JamarrLibraryProvider(
            apiClient = apiClient,
            credentials = {
                settingsLoaded.await()
                JamarrLibraryProvider.Credentials(serverUrl.get(), tokenHolder.get())
            },
            scope = serviceScope,
            downloads = RoomDownloadedLibrary(app.downloads, app.artworkStore),
            contentArtwork = object : JamarrLibraryProvider.ContentArtwork {
                override fun art(sha1: String): Uri = ArtworkContentProvider.artUri(this@JamarrPlaybackService, sha1)
                override fun grid(sha1s: List<String>): Uri? = ArtworkContentProvider.gridUri(this@JamarrPlaybackService, sha1s)
            },
        )
        // Favourite toggles and plays made anywhere in this process reach the
        // car's subscribed folders through the shared channel (#330). The
        // collector lives in serviceScope, so it ends with the session.
        serviceScope.launch { app.libraryChanges.events.collect { libraryProvider.onLibraryChange(it) } }

        // Only a new group or a newly finished (or removed) track changes what
        // the car's Downloads folder lists; progress ticks do not.
        serviceScope.launch {
            combine(app.downloads.observeGroups(), app.downloads.observeTracks()) { groups, tracks ->
                groups.map { it.groupId }.toSet() to
                    tracks.filter { it.state == DownloadRecordState.COMPLETED }.map { it.trackId }.toSet()
            }.distinctUntilChanged().drop(1).collect { libraryProvider.onDownloadsChanged() }
        }

        // DataStore reads are suspend functions; doing them with runBlocking
        // would block the main thread on the same path the car uses to start
        // the service. Everything that needs them awaits settingsLoaded.
        val clientId = AtomicReference("")
        serviceScope.launch {
            val saved = settingsStore.load()
            serverUrl.set(saved.serverUrl)
            tokenHolder.set(saved.accessToken)
            cookieJar.prime()
            clientId.set(settingsStore.getClientId())
            settingsLoaded.complete(Unit)
        }

        serviceScope.launch {
            settingsLoaded.await()
            var lastSessionKey = sessionKey(serverUrl.get(), tokenHolder.get())
            settingsStore.observeSession().collectLatest { session ->
                serverUrl.set(session.serverUrl)
                val key = sessionKey(session.serverUrl, session.accessToken)
                if (key != lastSessionKey) {
                    lastSessionKey = key
                    // Browsers cache what they subscribed to, so a sign-in on
                    // the phone is invisible in the car until we say otherwise.
                    libraryProvider.onSessionChanged()
                }
            }
        }

        streamResolver = StreamUrlResolver(
            apiClient = apiClient,
            serverUrlProvider = { serverUrl.get() },
            tokenProvider = { tokenHolder.get() },
            awaitReady = { settingsLoaded.await() },
        )

        val httpFactory = DefaultHttpDataSource.Factory()
        val resolvingFactory = ResolvingDataSource.Factory(httpFactory) { spec ->
            streamResolver.resolveDataSpec(spec, activeQuality.get())
        }

        // Cache layers sit ABOVE the resolver on purpose. They then see the
        // stable jamarr://track/{id} URI rather than the signed, rotating
        // /api/stream/{id}?token=… URL, so the cache never fragments per token,
        // and a cache hit skips the resolve (and therefore the network) whole.
        val cacheKeyFactory = JamarrCacheKeyFactory { activeQuality.get() }
        val prefetchFactory = CacheDataSource.Factory()
            .setCache(mediaCache.prefetchCache)
            .setUpstreamDataSourceFactory(resolvingFactory)
            .setCacheKeyFactory(cacheKeyFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Downloads are read-only during playback; only the download manager
        // writes that cache. Passing a null sink factory disables writes.
        // The download layer looks a track up at whatever quality it was
        // downloaded at, not the active one: downloads follow their own
        // quality setting, and adaptive playback may have stepped down since.
        val playbackFactory = CacheDataSource.Factory()
            .setCache(mediaCache.downloadCache)
            .setUpstreamDataSourceFactory(prefetchFactory)
            .setCacheKeyFactory(DownloadedCacheKeyFactory(mediaCache) { activeQuality.get() })
            .setCacheWriteDataSinkFactory(null)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

        val mediaSourceFactory = DefaultMediaSourceFactory(this)
            .setDataSourceFactory(playbackFactory)

        prefetcher = StreamPrefetcher(
            scope = serviceScope,
            dataSourceFactory = prefetchFactory,
            mediaCache = mediaCache,
            qualityProvider = { activeQuality.get() },
            // Read fresh each time: both the setting and the active network can
            // change while a queue is playing.
            networkAllows = {
                PrefetchPolicy.allowsNetwork(
                    wifiOnly = wifiOnlyTransfers.get(),
                    metered = connectivityManager.isActiveNetworkMetered,
                )
            },
        )

        // Started only after the prefetcher exists — the first emission is
        // immediate and would otherwise touch a lateinit field.
        serviceScope.launch {
            settingsStore.observePrefetchMaxBytes().collect { mediaCache.setPrefetchMaxBytes(it) }
        }
        serviceScope.launch {
            settingsStore.observeWifiOnlyTransfers().collect { enabled ->
                wifiOnlyTransfers.set(enabled)
                if (enabled && connectivityManager.isActiveNetworkMetered) prefetcher.cancel()
            }
        }
        serviceScope.launch {
            settingsStore.observeStreamingQuality().collect { prefs ->
                streamingPrefs.set(prefs)
                onCapMaybeChanged()
            }
        }
        // Metering can change without the player noticing (hotspot flagged
        // metered, Wi-Fi to mobile hand-over); each change re-evaluates the cap.
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = onCapMaybeChanged()
            override fun onAvailable(network: Network) = onCapMaybeChanged()
            override fun onLost(network: Network) = onCapMaybeChanged()
        }.also { runCatching { connectivityManager.registerDefaultNetworkCallback(it) } }

        // The prefetcher covers upcoming tracks; the in-progress track is
        // covered by holding a long buffer. The byte cap matters as much as the
        // duration: the default audio target (~13 MB) would cut a lossless
        // stream well short of maxBufferMs.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs= */ 50_000,
                /* maxBufferMs= */ 300_000,
                /* bufferForPlaybackMs= */ 2_500,
                /* bufferForPlaybackAfterRebufferMs= */ 5_000,
            )
            .setTargetBufferBytes(TARGET_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        // Music attributes + ExoPlayer-managed audio focus: calls, navigation
        // prompts and other media pause or duck this player, and a transient
        // loss resumes on regain unless the user paused in the meantime (a
        // pause clears playWhenReady, which regain does not touch). Becoming
        // noisy (headphones or a Bluetooth sink dropping) pauses rather than
        // carrying on through the speaker. The wake mode keeps CPU and Wi-Fi
        // up only while playing; ExoPlayer releases both on pause/stop/release.
        // None of this touches remote renderers: UPnP and Cast queues are
        // driven by their own controllers, not by this ExoPlayer instance.
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(PlayerAudioConfig.MUSIC, /* handleAudioFocus= */ PlayerAudioConfig.HANDLE_AUDIO_FOCUS)
            .setHandleAudioBecomingNoisy(PlayerAudioConfig.HANDLE_BECOMING_NOISY)
            .setWakeMode(PlayerAudioConfig.WAKE_MODE)
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_BUFFERING && player.playWhenReady) {
                    recordBufferingEvent(player)
                }
                if (playbackState == Player.STATE_READY) {
                    schedulePrefetch(player)
                }
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = updateMediaButtons()

            override fun onRepeatModeChanged(repeatMode: Int) = updateMediaButtons()

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                updateMediaButtons()
                // A new queue starts at the cap for the network it starts on;
                // our own reloads (downgrade, cap change) keep their quality.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && !reloadingQueue.get()) {
                    val cap = currentCap()
                    if (cap != activeQuality.get()) {
                        prefetcher.cancel()
                        activeQuality.set(cap)
                        adaptiveQualityPolicy.reset()
                    }
                }
                applyStreamLabels(mediaItem)
                schedulePrefetch(player)
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                schedulePrefetch(player)
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    notePlaying(player)
                    // The stream URL (and with it the server's labels) may
                    // only have been resolved after the transition fired.
                    applyStreamLabels(player.currentMediaItem)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlayerError(player, error)
            }
        })

        // Decoder and output facts for the playback-details view (#333). These
        // are app-owned analytics hooks: nothing here can block playback, and
        // no credential ever enters the record.
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: DecoderReuseEvaluation?,
            ) {
                PlaybackTelemetry.updateDetails {
                    it.copy(
                        streamMimeType = format.sampleMimeType,
                        streamCodecs = format.codecs,
                        streamSampleRateHz = format.sampleRate.takeIf { r -> r != Format.NO_VALUE },
                        streamChannels = format.channelCount.takeIf { c -> c != Format.NO_VALUE },
                        streamPcmEncoding = format.pcmEncoding.takeIf { e -> e != Format.NO_VALUE },
                        streamBitrate = (format.averageBitrate.takeIf { b -> b != Format.NO_VALUE }
                            ?: format.bitrate.takeIf { b -> b != Format.NO_VALUE }),
                    )
                }
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                PlaybackTelemetry.updateDetails { it.copy(decoderName = decoderName) }
            }

            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime,
                audioTrackConfig: AudioSink.AudioTrackConfig,
            ) {
                PlaybackTelemetry.updateDetails {
                    it.copy(
                        sinkEncoding = audioTrackConfig.encoding,
                        sinkSampleRateHz = audioTrackConfig.sampleRate,
                        sinkChannelCount = Integer.bitCount(audioTrackConfig.channelConfig),
                        sinkOffload = audioTrackConfig.offload,
                        sinkTunneling = audioTrackConfig.tunneling,
                        sinkBufferBytes = audioTrackConfig.bufferSize,
                        mixerSampleRateHz = mixerSampleRate(),
                    )
                }
            }

            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime,
                bufferSize: Int,
                bufferSizeMs: Long,
                elapsedSinceLastFeedMs: Long,
            ) {
                PlaybackTelemetry.updateDetails { it.copy(underruns = it.underruns + 1) }
            }
        })

        // The route can change under a playing track (headphones in, Bluetooth
        // off); the callback keeps the details view honest without polling.
        audioDeviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refreshRoute()
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refreshRoute()
        }.also { runCatching { audioManager?.registerAudioDeviceCallback(it, null) } }
        refreshRoute()

        serviceScope.launch(Dispatchers.Main) {
            settingsLoaded.await()
            var lastProgressReport = 0L
            var lastReportedQueueKey: String? = null
            var lastReportedMediaId: String? = null
            var lastPrewarmedQueueKey: String? = null
            var lastResumeSnapshot = 0L
            var wasPlaying = false
            var nextReportAttemptMs = 0L
            val playTracker = PlayThresholdTracker()
            // Same threshold rule, always "offline": fires for every play that
            // will land in history, so the car's Recently Played can refresh.
            val historyTracker = PlayThresholdTracker()
            while (true) {
                val url = serverUrl.get()
                val token = tokenHolder.get()
                val id = clientId.get()
                // Snapshot while playing, and once more on pause so the stored
                // position is where the user actually stopped. A paused queue
                // then costs no further writes.
                val playing = player.isPlaying
                val dueForSnapshot =
                    playing && System.currentTimeMillis() - lastResumeSnapshot >= RESUME_SNAPSHOT_INTERVAL_MS
                if (player.mediaItemCount > 0 && (dueForSnapshot || (wasPlaying && !playing))) {
                    lastResumeSnapshot = System.currentTimeMillis()
                    saveResumeQueue(player)
                }
                wasPlaying = playing
                // Offline, every report would sit out the connect timeout first,
                // stalling this loop — and with it the resume snapshots above.
                val online = !app.connectivity.state.value.isOffline
                // Online the server logs plays from the progress reports below;
                // offline the app has to write them down itself.
                val tickTrackId = player.currentMediaItem?.mediaId?.let(::extractTrackId)?.takeIf { it > 0 }
                val tickDuration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
                playTracker.onTick(
                    currentTrackId = tickTrackId,
                    isPlaying = playing,
                    durationMs = tickDuration,
                    offline = !online,
                )?.let(app.offlinePlays::record)
                if (online) {
                    historyTracker.onTick(tickTrackId, playing, tickDuration, offline = true)
                        ?.let { app.libraryChanges.emit(LibraryChange.History) }
                }
                if (online && url.isNotBlank() && id.isNotBlank() && token.isNotBlank() && !authFailed.get()) {
                    val qKey = queueKey(player)
                    val canReport = System.currentTimeMillis() >= nextReportAttemptMs
                    if (qKey != null && qKey != lastReportedQueueKey && canReport) {
                        val tracks = queueSearchTracks(player)
                        // Reporting is best-effort telemetry: swallow failures so a
                        // dead server or expired session can't take the app down,
                        // and only advance the marker on success so it retries.
                        val ok = tracks.isEmpty() || runCatching {
                            apiClient.reportQueue(url, id, tracks, player.currentMediaItemIndex)
                        }.onFailure { Log.w(TAG, "reportQueue failed", it) }.isSuccess
                        if (ok) {
                            lastReportedQueueKey = qKey
                        } else {
                            nextReportAttemptMs = System.currentTimeMillis() + REPORT_RETRY_BACKOFF_MS
                        }
                    }
                    if (qKey != null && qKey != lastPrewarmedQueueKey) {
                        lastPrewarmedQueueKey = qKey
                        for (i in 0 until player.mediaItemCount) {
                            val tid = extractTrackId(player.getMediaItemAt(i).mediaId)
                            if (tid > 0L && !streamResolver.isFresh(tid, activeQuality.get())) {
                                serviceScope.launch(Dispatchers.IO) {
                                    runCatching { streamResolver.prewarm(tid, activeQuality.get()) }
                                }
                            }
                        }
                    }
                    val mediaId = player.currentMediaItem?.mediaId
                    if (mediaId != null && mediaId != lastReportedMediaId && canReport) {
                        val ok = runCatching {
                            apiClient.reportIndex(url, id, player.currentMediaItemIndex)
                        }.onFailure { Log.w(TAG, "reportIndex failed", it) }.isSuccess
                        if (ok) {
                            lastReportedMediaId = mediaId
                        } else {
                            nextReportAttemptMs = System.currentTimeMillis() + REPORT_RETRY_BACKOFF_MS
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (player.isPlaying && now - lastProgressReport >= 5000 && canReport) {
                        lastProgressReport = now
                        // Guarded like the reports above: unguarded, one failure
                        // escaped the loop and ended reporting (and resume
                        // snapshots) for the life of the service.
                        runCatching {
                            apiClient.reportProgress(
                                url, id,
                                positionSeconds = player.currentPosition / 1000.0,
                                isPlaying = true,
                            )
                        }.onFailure {
                            Log.w(TAG, "reportProgress failed", it)
                            nextReportAttemptMs = System.currentTimeMillis() + REPORT_RETRY_BACKOFF_MS
                        }
                    }
                }
                // Idle sessions do not need 500 ms granularity; the tick only
                // has work to do while something is actually playing.
                delay(if (player.isPlaying) ACTIVE_TICK_MS else IDLE_TICK_MS)
            }
        }

        val sessionIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        librarySession = MediaLibrarySession.Builder(this, player, sessionCallback())
            .setSessionActivity(sessionIntent)
            .setMediaButtonPreferences(commandButtons(player))
            .build()
        libraryProvider.session = librarySession
    }

    /**
     * Session callback: the library tree comes from [JamarrLibraryProvider],
     * connection filtering and resumption are the service's business because
     * they need the player and the settings store.
     */
    private fun sessionCallback(): MediaLibrarySession.Callback {
        val library = libraryProvider.callback
        // Forwarded explicitly rather than with `by`: every method on this
        // interface is a Java default, and Kotlin's delegation does not
        // generate overrides for those — the defaults would win and answer
        // every browse request with ERROR_NOT_SUPPORTED.
        return object : MediaLibrarySession.Callback {

            override fun onGetLibraryRoot(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                params: MediaLibraryService.LibraryParams?,
            ) = library.onGetLibraryRoot(session, browser, params)

            override fun onGetItem(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                mediaId: String,
            ) = library.onGetItem(session, browser, mediaId)

            override fun onGetChildren(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                page: Int,
                pageSize: Int,
                params: MediaLibraryService.LibraryParams?,
            ) = library.onGetChildren(session, browser, parentId, page, pageSize, params)

            override fun onSubscribe(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                parentId: String,
                params: MediaLibraryService.LibraryParams?,
            ) = library.onSubscribe(session, browser, parentId, params)

            override fun onAddMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>,
            ) = library.onAddMediaItems(mediaSession, controller, mediaItems)

            override fun onSetMediaItems(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
                mediaItems: List<MediaItem>,
                startIndex: Int,
                startPositionMs: Long,
            ) = library.onSetMediaItems(mediaSession, controller, mediaItems, startIndex, startPositionMs)

            override fun onSearch(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                query: String,
                params: MediaLibraryService.LibraryParams?,
            ) = library.onSearch(session, browser, query, params)

            override fun onGetSearchResult(
                session: MediaLibrarySession,
                browser: MediaSession.ControllerInfo,
                query: String,
                page: Int,
                pageSize: Int,
                params: MediaLibraryService.LibraryParams?,
            ) = library.onGetSearchResult(session, browser, query, page, pageSize, params)

            override fun onConnect(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): MediaSession.ConnectionResult {
                val caller = ControllerAccess.Caller(
                    packageName = controller.packageName,
                    uid = controller.uid,
                    trusted = controller.isTrusted,
                    packageNameVerified = controller.isPackageNameVerified,
                )
                val allowed = ControllerAccess.isAllowed(
                    caller = caller,
                    selfPackage = packageName,
                    selfUid = android.os.Process.myUid(),
                )
                if (!allowed) {
                    Log.w(TAG, "Rejected media session connection from ${controller.packageName}")
                    return MediaSession.ConnectionResult.reject()
                }
                grantArtworkAccess(controller.packageName)
                // Custom commands are only reachable by controllers accepted
                // here; the buttons go with them so the host can render them.
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailableSessionCommands(sessionCommands())
                    .setMediaButtonPreferences(commandButtons(session.player))
                    .build()
            }

            override fun onCustomCommand(
                session: MediaSession,
                controller: MediaSession.ControllerInfo,
                customCommand: SessionCommand,
                args: Bundle,
            ): ListenableFuture<SessionResult> = handleCustomCommand(session, customCommand)

            /**
             * Restores the last queue when the car (or a media button) asks to
             * resume. Failing the future is how media3 is told there is nothing
             * to resume.
             */
            override fun onPlaybackResumption(
                mediaSession: MediaSession,
                controller: MediaSession.ControllerInfo,
            ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = serviceScope.future {
                val queue = ResumeQueue.decode(settingsStore.loadResumeQueue())
                    ?: throw UnsupportedOperationException("No queue to resume")
                MediaSession.MediaItemsWithStartPosition(
                    queue.tracks.map { resumeMediaItem(it) },
                    queue.index,
                    queue.positionMs,
                )
            }
        }
    }

    private fun resumeMediaItem(track: ResumeTrack): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
        if (track.durationMs > 0L) metadata.setDurationMs(track.durationMs)
        track.artUri?.takeIf { it.isNotBlank() }?.let { metadata.setArtworkUri(Uri.parse(it)) }
        val builder = MediaItem.Builder()
            .setMediaId(track.mediaId)
            .setMediaMetadata(metadata.build())
        val trackId = extractTrackId(track.mediaId)
        if (trackId > 0L) builder.setUri(trackUri(trackId))
        return builder.build()
    }

    /** Must run on the application thread — [Player] state is not thread safe. */
    private fun saveResumeQueue(player: Player) {
        val tracks = (0 until player.mediaItemCount).map { index ->
            val item = player.getMediaItemAt(index)
            val md = item.mediaMetadata
            ResumeTrack(
                mediaId = item.mediaId,
                title = md.title?.toString().orEmpty(),
                artist = md.artist?.toString(),
                album = md.albumTitle?.toString(),
                artUri = md.artworkUri?.toString(),
                durationMs = md.durationMs ?: -1L,
            )
        }
        val snapshot = ResumeQueue(
            tracks = tracks,
            index = player.currentMediaItemIndex.coerceAtLeast(0),
            positionMs = player.currentPosition.coerceAtLeast(0L),
        )
        serviceScope.launch {
            runCatching { settingsStore.saveResumeQueue(ResumeQueue.encode(snapshot)) }
                .onFailure { Log.w(TAG, "Failed to persist resume queue", it) }
        }
    }

    private fun sessionKey(serverUrl: String, accessToken: String): String =
        "$serverUrl|${accessToken.isNotBlank()}"

    /**
     * Schedules read-ahead for the track after the current one.
     *
     * Must run on the application thread; [Player] state is not thread-safe.
     */
    private fun schedulePrefetch(player: Player) {
        val nextIndex = player.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) {
            prefetcher.prefetch(emptyList())
            return
        }
        val trackId = extractTrackId(player.getMediaItemAt(nextIndex).mediaId)
        prefetcher.prefetch(if (trackId > 0L) listOf(trackId) else emptyList())
    }

    /**
     * Publishes the quality labels for the item that just became current.
     *
     * These used to be set inside the resolver, which no longer works: a track
     * served from cache never reaches the resolver, and the resolver now also
     * runs for prefetched tracks that are not the current one.
     */
    private fun applyStreamLabels(mediaItem: MediaItem?) {
        val trackId = mediaItem?.mediaId?.let { extractTrackId(it) } ?: 0L
        // A downloaded track plays at the quality it was downloaded at.
        val quality = (if (trackId > 0L) mediaCache.downloadedQuality(trackId, activeQuality.get()) else null)
            ?: activeQuality.get()
        val known = if (trackId > 0L) streamResolver.labels(trackId, quality) else null
        currentStreamQuality.set(known?.quality ?: quality)
        currentStreamQualityLabel.set(known?.qualityLabel ?: qualityLabel(quality))
        currentOriginalQualityLabel.set(known?.originalQualityLabel ?: qualityLabel(quality))

        // A new track: the source layer is known now, the decoder and output
        // layers arrive from the analytics hooks as the pipeline builds them.
        val downloaded = trackId > 0L && mediaCache.downloadedQuality(trackId, activeQuality.get()) != null
        val source = streamResolver.source(trackId, quality)
        PlaybackTelemetry.updateDetails { previous ->
            // Same track (labels arrived after the transition, e.g. once a
            // retry resolved it): keep the decoder/output layers already
            // collected. A new track starts those layers afresh.
            val base = if (previous.trackId != null && previous.trackId == trackId) {
                previous
            } else {
                PlaybackDetails(
                    mixerSampleRateHz = previous.mixerSampleRateHz ?: mixerSampleRate(),
                    route = previous.route,
                    routeExact = previous.routeExact,
                )
            }
            base.copy(
                trackId = trackId.takeIf { it > 0L },
                source = when {
                    downloaded -> "download"
                    trackId > 0L && mediaCache.isFullyCached(trackId, quality) -> "read-ahead"
                    else -> "network"
                },
                originalLabel = known?.originalQualityLabel,
                deliveredLabel = known?.qualityLabel ?: if (downloaded) qualityLabel(quality) else null,
                deliveredQuality = quality,
                sourceSampleRateHz = source?.sampleRateHz,
                sourceBitDepth = source?.bitDepth,
            )
        }
    }

    private fun refreshRoute() {
        val route = AudioRoutes.describe(audioManager)
        PlaybackTelemetry.updateDetails { it.copy(route = route?.label, routeExact = route?.exact ?: false) }
    }

    private fun mixerSampleRate(): Int? =
        audioManager?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it > 0 }

    private fun recordBufferingEvent(player: ExoPlayer) {
        // Buffering on a fully cached track is a disk/decoder stall, not a slow
        // network, so it must not push the adaptive policy down the ladder.
        val trackId = player.currentMediaItem?.mediaId?.let { extractTrackId(it) } ?: 0L
        if (trackId > 0L && mediaCache.isFullyCached(trackId, activeQuality.get())) return

        val now = System.currentTimeMillis()
        val source = streamResolver.source(trackId, activeQuality.get())
        val next = adaptiveQualityPolicy.recordBufferingEvent(activeQuality.get(), now, source)
        if (next != null) {
            downgradeForBuffering(player, next)
        }
    }

    private fun downgradeForBuffering(player: ExoPlayer, next: String) = reloadAtQuality(player, next)

    /**
     * Switches the active quality and reloads the queue at the current item
     * and position. Cache keys carry the quality, so read-ahead at the old
     * quality is cancelled; the queue itself is untouched.
     */
    private fun reloadAtQuality(player: ExoPlayer, next: String) {
        if (!downgradeInFlight.compareAndSet(false, true)) return
        val current = activeQuality.get()
        if (next == current) {
            downgradeInFlight.set(false)
            return
        }
        prefetcher.cancel()
        serviceScope.launch(Dispatchers.Main) {
            try {
                val position = player.currentPosition.coerceAtLeast(0L)
                val index = player.currentMediaItemIndex.coerceAtLeast(0)
                val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
                val wasPlaying = player.playWhenReady
                activeQuality.set(next)
                currentStreamQuality.set(next)
                currentStreamQualityLabel.set(qualityLabel(next))
                if (items.isNotEmpty()) {
                    reloadingQueue.set(true)
                    try {
                        player.setMediaItems(items, index.coerceIn(items.indices), position)
                    } finally {
                        reloadingQueue.set(false)
                    }
                    player.prepare()
                    if (wasPlaying) player.play()
                }
                adaptiveQualityPolicy.reset()
            } finally {
                downgradeInFlight.set(false)
            }
        }
    }

    // ----- streaming quality caps (#328) ---------------------------------

    private fun currentCap(): String =
        StreamingQualityPolicy.cap(streamingPrefs.get(), connectivityManager.isActiveNetworkMetered)

    /**
     * The network or the setting changed. A cap below the active quality
     * applies now: the current track reloads at its position unless it is
     * already on the device, in which case only what follows changes. A cap
     * above it waits for the next queue (see [StreamingQualityPolicy]).
     */
    private fun onCapMaybeChanged() {
        // Called from the connectivity thread and from settings collectors;
        // the session's player may only be touched on the application thread.
        serviceScope.launch(Dispatchers.Main) {
            val player = librarySession?.player ?: return@launch
            val active = activeQuality.get()
            val cap = currentCap()
            val next = StreamingQualityPolicy.applyCapNow(active, cap)
            if (next == active) return@launch
            val trackId = player.currentMediaItem?.mediaId?.let(::extractTrackId) ?: 0L
            val onDevice = trackId > 0L && mediaCache.isFullyCached(trackId, active)
            Log.i(TAG, "streaming cap $cap (metered=${connectivityManager.isActiveNetworkMetered}): $active -> $next" +
                if (onDevice) ", current track on device, applies from the next" else ", reloading")
            if (player.mediaItemCount == 0 || onDevice || player.playbackState == Player.STATE_IDLE) {
                // Nothing streaming right now: no reload, just a new ceiling
                // for the next open (and for read-ahead, restarted below).
                prefetcher.cancel()
                activeQuality.set(next)
                adaptiveQualityPolicy.reset()
                schedulePrefetch(player)
            } else {
                reloadAtQuality(player as ExoPlayer, next)
            }
        }
    }

    /**
     * Lets an accepted controller open our artwork `content://` URIs (#331).
     * A prefix grant on the authority covers every hash; nothing else of ours
     * is reachable through it. The grant lasts until reboot or revocation.
     */
    private fun grantArtworkAccess(packageName: String) {
        if (packageName.isBlank() || packageName == this.packageName ||
            packageName == ControllerAccess.LEGACY_UNKNOWN_PACKAGE
        ) {
            return
        }
        runCatching {
            grantUriPermission(
                packageName,
                ArtworkContentProvider.baseUri(this),
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )
        }.onFailure { Log.w(TAG, "artwork grant to $packageName failed: ${it.message}") }
    }

    // ----- session buttons and custom commands (#329) ---------------------

    private fun sessionCommands(): SessionCommands =
        MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
            .apply { MediaButtonPolicy.COMMANDS.forEach { add(SessionCommand(it, Bundle.EMPTY)) } }
            .build()

    private fun currentAlbumMbid(player: Player): String? =
        player.currentMediaItem?.mediaMetadata?.extras?.getString(MediaButtonPolicy.EXTRA_ALBUM_MBID)
            ?.takeIf { it.isNotBlank() }

    /** Must run on the application thread: reads player state. */
    private fun commandButtons(player: Player): List<CommandButton> {
        val albumMbid = currentAlbumMbid(player)
        val state = MediaButtonPolicy.State(
            shuffle = player.shuffleModeEnabled,
            repeatMode = player.repeatMode,
            favouriteAlbum = albumMbid?.let { favourites.cached(it) },
            albumKnown = albumMbid != null,
            online = !(applicationContext as JamarrApplication).connectivity.state.value.isOffline &&
                tokenHolder.get().isNotBlank(),
        )
        return MediaButtonPolicy.buttons(state).map { spec ->
            CommandButton.Builder(spec.icon)
                .setSessionCommand(SessionCommand(spec.command, Bundle.EMPTY))
                .setDisplayName(spec.label)
                .setEnabled(spec.enabled)
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()
        }
    }

    /**
     * Re-publishes the buttons from confirmed state. When the current album's
     * favourite state is not cached it is looked up once, and the buttons are
     * published again when the answer arrives.
     */
    private fun updateMediaButtons() {
        serviceScope.launch(Dispatchers.Main) {
            val session = librarySession ?: return@launch
            runCatching { session.setMediaButtonPreferences(commandButtons(session.player)) }
                .onFailure { Log.w(TAG, "setMediaButtonPreferences failed", it) }
            val albumMbid = currentAlbumMbid(session.player) ?: return@launch
            if (favourites.cached(albumMbid) != null) return@launch
            favouriteLookup?.cancel()
            favouriteLookup = serviceScope.launch {
                if (serverUrl.get().isBlank() || tokenHolder.get().isBlank()) return@launch
                runCatching { favourites.isFavourite(albumMbid) }
                    .onSuccess {
                        withContext(Dispatchers.Main) {
                            // Still the same album? A fast skip may have moved on.
                            if (currentAlbumMbid(session.player) == albumMbid) {
                                runCatching { session.setMediaButtonPreferences(commandButtons(session.player)) }
                            }
                        }
                    }
                    .onFailure { Log.d(TAG, "favourite lookup failed: ${it.message}") }
            }
        }
    }

    private fun handleCustomCommand(session: MediaSession, command: SessionCommand): ListenableFuture<SessionResult> =
        serviceScope.future(Dispatchers.Main) {
            val player = session.player
            when (command.customAction) {
                MediaButtonPolicy.CMD_TOGGLE_SHUFFLE -> {
                    player.shuffleModeEnabled = !player.shuffleModeEnabled
                    SessionResult(SessionResult.RESULT_SUCCESS)
                }

                MediaButtonPolicy.CMD_CYCLE_REPEAT -> {
                    player.repeatMode = MediaButtonPolicy.nextRepeatMode(player.repeatMode)
                    SessionResult(SessionResult.RESULT_SUCCESS)
                }

                MediaButtonPolicy.CMD_TOGGLE_FAVOURITE_ALBUM -> {
                    val albumMbid = currentAlbumMbid(player)
                        ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                    val result = withContext(Dispatchers.IO) { runCatching { favourites.toggle(albumMbid) } }
                    result.fold(
                        onSuccess = {
                            // Browsers subscribed to the favourites folders learn of it too.
                            (applicationContext as JamarrApplication).libraryChanges.emit(LibraryChange.FavouriteReleases)
                            updateMediaButtons()
                            SessionResult(SessionResult.RESULT_SUCCESS)
                        },
                        onFailure = { e ->
                            Log.w(TAG, "favourite toggle failed", e)
                            // The buttons keep showing the confirmed state.
                            updateMediaButtons()
                            SessionResult(
                                if (e is JamarrApiException && (e.statusCode == 401 || e.statusCode == 403)) {
                                    SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
                                } else {
                                    SessionError.ERROR_IO
                                },
                            )
                        },
                    )
                }

                else -> SessionResult(SessionError.ERROR_NOT_SUPPORTED)
            }
        }

    // ----- terminal error recovery (#326) --------------------------------

    /** Playback is healthy: forgive the track's retry budget and clear any banner. */
    private fun notePlaying(player: Player) {
        val trackId = player.currentMediaItem?.mediaId?.let(::extractTrackId) ?: 0L
        if (trackId > 0L) errorPolicy.notePlaying(trackId)
        if (PlaybackTelemetry.errorState.value != null) {
            PlaybackTelemetry.diagnostics.record(
                diagnosticEntry(trackId, kind = null, errorCode = null, httpStatus = null, message = null, stage = "recovered"),
            )
            PlaybackTelemetry.setError(null)
        }
    }

    /**
     * Media3 stops the player on any `PlaybackException` and leaves the queue
     * in place. The policy decides whether a retry can change anything; the
     * player is only touched again from the main thread after the delay, and
     * never in a loop: each failure consumes budget.
     */
    private fun handlePlayerError(player: ExoPlayer, error: PlaybackException) {
        recoveryJob?.cancel()
        val trackId = player.currentMediaItem?.mediaId?.let(::extractTrackId) ?: 0L
        val quality = activeQuality.get()
        val downloadedAt = if (trackId > 0L) mediaCache.downloadedQuality(trackId, quality) else null
        val readAhead = downloadedAt == null && trackId > 0L && mediaCache.isFullyCached(trackId, quality)
        val context = PlaybackErrorPolicy.Context(
            trackId = trackId,
            httpStatus = httpStatusOf(error),
            cacheInvolved = downloadedAt != null || readAhead || causedByCache(error),
            hasNext = player.hasNextMediaItem(),
            canDowngrade = StreamQualityLadder.canDowngrade(quality, streamResolver.source(trackId, quality)),
        )
        val kind = errorPolicy.classify(error.errorCode, context)
        val action = errorPolicy.decide(kind, context, System.currentTimeMillis())
        val wasPlaying = player.playWhenReady
        val title = player.currentMediaItem?.mediaMetadata?.title?.toString()

        val stage = when (action) {
            is RecoveryAction.Retry -> buildString {
                append("retry ").append(action.attempt).append('/').append(PlaybackErrorPolicy.MAX_ATTEMPTS_PER_TRACK)
                append(" in ").append(action.delayMs / 1000).append('s')
                if (action.refreshCredentials) append(" +fresh-token")
                if (action.purgeCache) append(" +purge-cache")
                if (action.downgradeQuality) append(" +downgrade")
            }
            RecoveryAction.SkipTrack -> "skipped"
            RecoveryAction.GiveUp -> "gave up"
        }
        Log.w(TAG, "Player error on track $trackId: ${error.errorCodeName} -> $kind, $stage", error)
        PlaybackTelemetry.diagnostics.record(
            diagnosticEntry(
                trackId,
                kind = kind,
                errorCode = error.errorCodeName,
                httpStatus = context.httpStatus,
                message = error.message ?: error.cause?.message,
                stage = stage,
                source = when {
                    downloadedAt != null -> "download"
                    readAhead -> "read-ahead"
                    else -> "network"
                },
            ),
        )
        PlaybackTelemetry.setError(
            PlaybackErrorState(
                kind = kind,
                summary = PlaybackErrorPolicy.describe(kind),
                trackTitle = title,
                recovering = action is RecoveryAction.Retry,
                atMs = System.currentTimeMillis(),
            ),
        )

        when (action) {
            is RecoveryAction.Retry -> recoveryJob = serviceScope.launch(Dispatchers.Main) {
                delay(action.delayMs)
                if (action.refreshCredentials && trackId > 0L) streamResolver.invalidate(trackId)
                if (action.purgeCache && trackId > 0L) {
                    withContext(Dispatchers.IO) {
                        mediaCache.removeReadAhead(trackId, quality)
                        if (downloadedAt != null) {
                            runCatching { (applicationContext as JamarrApplication).downloads.redownload(trackId) }
                                .onFailure { Log.w(TAG, "redownload($trackId) failed", it) }
                        }
                    }
                }
                if (action.downgradeQuality) {
                    val next = StreamQualityLadder.nextLower(quality, streamResolver.source(trackId, quality))
                    prefetcher.cancel()
                    activeQuality.set(next)
                    currentStreamQuality.set(next)
                    currentStreamQualityLabel.set(qualityLabel(next))
                }
                // Re-preparing after an error resumes the current item at the
                // position it failed; the queue is untouched.
                player.prepare()
                if (wasPlaying) player.play()
            }

            RecoveryAction.SkipTrack -> {
                if (player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                    player.prepare()
                    if (wasPlaying) player.play()
                }
            }

            RecoveryAction.GiveUp -> {
                // Car and notification surfaces show a session error with a
                // readable reason rather than media3's generic one.
                val text = listOfNotNull(PlaybackErrorPolicy.describe(kind), title?.let { "“$it”" }).joinToString(": ")
                runCatching { librarySession?.sendError(SessionError(sessionErrorCode(kind), text)) }
                    .onFailure { Log.w(TAG, "sendError failed", it) }
            }
        }
    }

    private fun diagnosticEntry(
        trackId: Long,
        kind: PlaybackFailureKind?,
        errorCode: String?,
        httpStatus: Int?,
        message: String?,
        stage: String,
        source: String = "network",
    ): DiagnosticEntry {
        val app = applicationContext as JamarrApplication
        return DiagnosticEntry(
            atMs = System.currentTimeMillis(),
            trackId = trackId,
            quality = activeQuality.get(),
            source = source,
            kind = kind,
            errorCode = errorCode,
            httpStatus = httpStatus,
            message = message,
            network = when {
                app.connectivity.state.value.isOffline -> "offline"
                connectivityManager.isActiveNetworkMetered -> "metered"
                else -> "unmetered"
            },
            outputRoute = AudioRoutes.describe(audioManager)?.label,
            stage = stage,
        )
    }

    private fun sessionErrorCode(kind: PlaybackFailureKind): Int = when (kind) {
        PlaybackFailureKind.AUTH -> SessionError.ERROR_SESSION_AUTHENTICATION_EXPIRED
        PlaybackFailureKind.NOT_FOUND -> SessionError.ERROR_BAD_VALUE
        PlaybackFailureKind.UNSUPPORTED -> SessionError.ERROR_NOT_SUPPORTED
        PlaybackFailureKind.NETWORK, PlaybackFailureKind.SERVER, PlaybackFailureKind.CACHE -> SessionError.ERROR_IO
        else -> SessionError.ERROR_UNKNOWN
    }

    /** The HTTP status behind a data-source failure, from media3's exception or our resolver's. */
    private fun httpStatusOf(error: Throwable): Int? {
        var cause: Throwable? = error
        var hops = 0
        while (cause != null && hops++ < 8) {
            when (cause) {
                is HttpDataSource.InvalidResponseCodeException -> return cause.responseCode
                is JamarrApiException -> return cause.statusCode
            }
            cause = cause.cause
        }
        return null
    }

    private fun causedByCache(error: Throwable): Boolean {
        var cause: Throwable? = error
        var hops = 0
        while (cause != null && hops++ < 8) {
            if (cause is Cache.CacheException) return true
            cause = cause.cause
        }
        return false
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return librarySession
    }

    override fun onDestroy() {
        recoveryJob?.cancel()
        favouriteLookup?.cancel()
        networkCallback?.let { runCatching { connectivityManager.unregisterNetworkCallback(it) } }
        audioDeviceCallback?.let { runCatching { audioManager?.unregisterAudioDeviceCallback(it) } }
        prefetcher.cancel()
        // The caches deliberately outlive the service: they are process-scoped
        // singletons on JamarrApplication and SimpleCache cannot be reopened on
        // the same directory while another instance holds it.
        librarySession?.run {
            player.release()
            release()
        }
        librarySession = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun queueKey(player: Player): String? {
        val count = player.mediaItemCount
        if (count == 0) return null
        return (0 until count).joinToString(",") { player.getMediaItemAt(it).mediaId }
    }

    private fun queueSearchTracks(player: Player): List<SearchTrack> {
        val count = player.mediaItemCount
        if (count == 0) return emptyList()
        return (0 until count).map { i ->
            val item = player.getMediaItemAt(i)
            val md = item.mediaMetadata
            SearchTrack(
                id = extractTrackId(item.mediaId),
                title = md.title?.toString().orEmpty(),
                artist = md.artist?.toString(),
                album = md.albumTitle?.toString(),
            )
        }
    }

    private fun extractTrackId(mediaId: String): Long {
        return if (mediaId.startsWith("track:")) {
            mediaId.removePrefix("track:").substringBefore("|").toLongOrNull() ?: 0L
        } else {
            mediaId.toLongOrNull() ?: 0L
        }
    }

    companion object {
        private const val TAG = "JamarrPlaybackService"
        const val JAMARR_SCHEME = StreamCacheKeys.JAMARR_SCHEME

        // Back off after a failed queue/index report so an unreachable server
        // isn't retried on every 500ms tick.
        const val REPORT_RETRY_BACKOFF_MS = 5_000L

        // Reporting granularity while playing, and while parked on a paused or
        // empty queue — where the tick has nothing to do but still costs wakeups.
        const val ACTIVE_TICK_MS = 500L
        const val IDLE_TICK_MS = 5_000L

        // How often the queue is written down for playback resumption.
        const val RESUME_SNAPSHOT_INTERVAL_MS = 10_000L

        // Stream-URL caching and the settings wait now live in
        // StreamUrlResolver, which the download engine shares.

        // DefaultLoadControl's audio default (~13 MB) would stop a lossless
        // stream far short of maxBufferMs; 48 MB covers a full FLAC track.
        const val TARGET_BUFFER_BYTES = 48 * 1024 * 1024

        val currentStreamQuality = AtomicReference("original")
        val currentStreamQualityLabel = AtomicReference("Original")
        val currentOriginalQualityLabel = AtomicReference("Original")

        fun trackUri(trackId: Long): Uri =
            Uri.parse("$JAMARR_SCHEME://track/$trackId")

        fun nextLowerQuality(current: String): String = StreamQualityLadder.nextLower(current)

        fun qualityLabel(quality: String): String = StreamQualityLadder.label(quality)
    }
}

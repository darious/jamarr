package com.jamarr.tv.player

import android.app.PendingIntent
import android.content.Intent
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.jamarr.android.data.SearchTrack
import com.jamarr.android.playback.PlaybackErrorPolicy
import com.jamarr.android.playback.RecoveryAction
import com.jamarr.android.playback.StreamCacheKeys
import com.jamarr.android.playback.StreamUrlResolver
import com.jamarr.tv.JamarrTvApp
import com.jamarr.tv.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The TV's player: ExoPlayer in a MediaSessionService, so music keeps playing behind the screensaver and other apps,
 * and the remote's media keys and the Assistant reach it through the session.
 *
 * Queue items are `jamarr://track/{id}`; [StreamUrlResolver] (shared with the phone app) turns each into a signed
 * stream URL when it opens. Plays are logged by the server from this client's queue, index and progress reports
 * (`/api/player/queue|index|progress`, `X-Jamarr-Client-Id`), exactly as the phone app reports local playback.
 */
@OptIn(UnstableApi::class)
class TvPlaybackService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Exists only while something is queued (see [releaseSessionWhenEmpty]); [onGetSession] makes a new one. */
    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var openApp: PendingIntent
    private var releaseJob: Job? = null
    private lateinit var resolver: StreamUrlResolver
    private val errorPolicy = PlaybackErrorPolicy()
    private var recoveryJob: Job? = null
    private var idleJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        val container = (application as JamarrTvApp).container
        resolver = StreamUrlResolver(
            apiClient = container.api,
            serverUrlProvider = { container.serverUrl },
            tokenProvider = { container.tokenHolder.get() },
            awaitReady = { container.ready.await() },
        )
        container.streamResolver = resolver

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("JamarrTV")
            .setAllowCrossProtocolRedirects(true)
        val resolving = ResolvingDataSource.Factory(http) { spec -> resolver.resolveDataSpec(spec, container.quality) }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(resolving))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus= */ true,
            )
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // The remote's Fast forward / Rewind keys and other apps' seekForward/seekBack: the progress bar's step.
            .setSeekForwardIncrementMs(RemoteControl.SEEK_STEP_MS)
            .setSeekBackIncrementMs(RemoteControl.SEEK_STEP_MS)
            .build()
        this.player = player

        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = recover(player, error)

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) currentTrackId(player)?.let(errorPolicy::notePlaying)
                publishLabels(player)
                watchIdle(player)
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = publishLabels(player)

            // The end of the queue clears it, and an empty queue ends the session (releaseSessionWhenEmpty).
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.stop()
                    player.clearMediaItems()
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) {
                    releaseSessionWhenEmpty(RELEASE_EMPTY_MS)
                }
            }
        })

        openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        scope.launch { reportLoop(player) }
    }

    /** The session, made on demand: [TvPlayer] connects only to queue something, and so does nothing else. */
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        session ?: MediaSession.Builder(this, player).setSessionActivity(openApp).setCallback(SessionCallback()).build()
            .also {
                session = it
                // A connection that queues nothing must not leave an empty session behind either.
                releaseSessionWhenEmpty(RELEASE_UNUSED_MS)
            }

    /**
     * With nothing queued (Stop, Back out of the app, the end of the queue, the idle stop) the session is released,
     * so the system's list of media sessions, which other apps such as Orbit's remote read, has no empty Jamarr
     * entry: Media3 keeps a session active, and an idle one would stay there with state none. Released sessions
     * disconnect their controllers; [TvPlayer] connects again for the next queue. Checked again after [delayMs] so a
     * queue replaced in two steps (stop, then play) keeps its session.
     */
    private fun releaseSessionWhenEmpty(delayMs: Long) {
        releaseJob?.cancel()
        if (!isEmpty()) return
        releaseJob = scope.launch {
            delay(delayMs)
            if (isEmpty()) {
                session?.release()
                session = null
            }
        }
    }

    private fun isEmpty() = player.mediaItemCount == 0 && player.playbackState == Player.STATE_IDLE

    /** Gives each controller the commands [RemoteControl] allows it: other apps get transport, not read-only. */
    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnectAsync(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.ConnectionResult> {
            val caller = when {
                session.isMediaNotificationController(controller) -> RemoteControl.Caller.NOTIFICATION
                controller.packageName == packageName -> RemoteControl.Caller.APP
                controller.isTrusted -> RemoteControl.Caller.TRUSTED_APP
                else -> RemoteControl.Caller.OTHER_APP
            }
            val result = MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
            RemoteControl.playerCommandsFor(caller)?.let { commands ->
                result.setAvailablePlayerCommands(Player.Commands.Builder().addAll(*commands.toIntArray()).build())
            }
            if (caller != RemoteControl.Caller.APP) Log.i(TAG, "${controller.packageName} connected: $caller")
            return Futures.immediateFuture(result.build())
        }
    }

    /**
     * Music that plays never stops by itself. A pause that lasts [IDLE_STOP_MS] ends the player: the queue is
     * cleared and the session goes, so nothing lingers in the background.
     */
    private fun watchIdle(player: Player) {
        idleJob?.cancel()
        if (player.isPlaying || player.mediaItemCount == 0) return
        idleJob = scope.launch {
            delay(IDLE_STOP_MS)
            if (!player.isPlaying) {
                Log.i(TAG, "idle for ${IDLE_STOP_MS / 60_000} min: stopping")
                player.stop()
                player.clearMediaItems()
            }
        }
    }

    /** Leaving the app keeps the music; with nothing playing the service goes. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    private fun currentTrackId(player: Player): Long? =
        player.currentMediaItem?.mediaId?.let(StreamCacheKeys::trackIdFromUri)

    /** The server's quality labels for what plays now, for Now Playing ("FLAC 24-bit / 96 kHz"). */
    private fun publishLabels(player: Player) {
        val container = (application as JamarrTvApp).container
        val id = currentTrackId(player)
        container.nowPlayingLabels.value = id?.let { resolver.labels(it, container.quality) }
    }

    /** A terminal player error: retry with a fresh stream URL, skip, or stop, bounded by [PlaybackErrorPolicy]. */
    private fun recover(player: ExoPlayer, error: PlaybackException) {
        recoveryJob?.cancel()
        val trackId = currentTrackId(player) ?: 0L
        val status = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        val context = PlaybackErrorPolicy.Context(trackId = trackId, httpStatus = status, hasNext = player.hasNextMediaItem())
        val kind = errorPolicy.classify(error.errorCode, context)
        val action = errorPolicy.decide(kind, context, System.currentTimeMillis())
        Log.w(TAG, "playback error ${error.errorCodeName} ($kind): $action")
        val wasPlaying = player.playWhenReady
        when (action) {
            is RecoveryAction.Retry -> recoveryJob = scope.launch {
                delay(action.delayMs)
                if (action.refreshCredentials) resolver.invalidate(trackId)
                player.prepare()
                player.playWhenReady = wasPlaying
            }
            RecoveryAction.SkipTrack -> {
                player.seekToNextMediaItem()
                player.prepare()
                player.playWhenReady = wasPlaying
            }
            RecoveryAction.GiveUp -> Unit
        }
    }

    /**
     * Reports what plays to the server so it shows in History and scrobbles: the queue when it changes, the index on
     * every transition, the position every 5 s while playing. Best effort: failures wait and try again.
     */
    private suspend fun reportLoop(player: Player) {
        val container = (application as JamarrTvApp).container
        container.ready.await()
        val clientId = container.settings.clientId()
        var lastQueueKey: String? = null
        var lastMediaId: String? = null
        var lastProgress = 0L
        var retryAt = 0L
        while (true) {
            val server = container.serverUrl
            // Signed in = a session (refresh cookie), not a live access token: a refresh that failed once (Wi-Fi
            // waking up) leaves the token blank, and the next report's 401 is what refreshes it again.
            val signedIn = server.isNotBlank() && container.signedIn.value == true
            val now = System.currentTimeMillis()
            if (signedIn && player.mediaItemCount > 0 && now >= retryAt) {
                val items = (0 until player.mediaItemCount).mapNotNull { player.getMediaItemAt(it).toQueueTrack() }
                val queueKey = items.joinToString(",") { it.id.toString() }
                if (queueKey != lastQueueKey) {
                    val tracks = items.map { SearchTrack(it.id, it.title, it.artist, it.album, it.releaseMbid, it.durationSeconds, it.artSha1) }
                    runCatching { container.api.reportQueue(server, clientId, tracks, player.currentMediaItemIndex) }
                        .onSuccess { lastQueueKey = queueKey; lastMediaId = player.currentMediaItem?.mediaId }
                        .onFailure { Log.w(TAG, "reportQueue failed", it); retryAt = now + RETRY_MS }
                }
                val mediaId = player.currentMediaItem?.mediaId
                if (lastQueueKey == queueKey && mediaId != null && mediaId != lastMediaId) {
                    runCatching { container.api.reportIndex(server, clientId, player.currentMediaItemIndex) }
                        .onSuccess { lastMediaId = mediaId }
                        .onFailure { Log.w(TAG, "reportIndex failed", it); retryAt = now + RETRY_MS }
                }
                if (player.isPlaying && now - lastProgress >= PROGRESS_MS) {
                    lastProgress = now
                    container.api.reportProgress(server, clientId, player.currentPosition / 1000.0, isPlaying = true)
                }
            }
            delay(if (player.isPlaying) 500L else 2_000L)
        }
    }

    private companion object {
        const val TAG = "JamarrTvPlayer"
        const val PROGRESS_MS = 5_000L
        const val RETRY_MS = 10_000L
        const val IDLE_STOP_MS = 30 * 60 * 1000L
        const val RELEASE_EMPTY_MS = 1_000L
        const val RELEASE_UNUSED_MS = 10_000L
    }
}

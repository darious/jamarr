package com.jamarr.tv.player

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

/** What the UI shows of the player. Position is read on demand ([TvPlayer.positionMs]), not pushed. */
data class PlayerState(
    val queue: List<QueueTrack> = emptyList(),
    val index: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val shuffle: Boolean = false,
    /** [Player.REPEAT_MODE_OFF], [Player.REPEAT_MODE_ALL] or [Player.REPEAT_MODE_ONE]. */
    val repeatMode: Int = Player.REPEAT_MODE_OFF,
    val durationMs: Long = 0L,
) {
    val current: QueueTrack? get() = queue.getOrNull(index)
    val upNext: List<QueueTrack> get() = if (index < 0) emptyList() else queue.drop(index + 1)
}

/**
 * The UI's handle on [TvPlaybackService]: a [MediaController], its state as a [StateFlow], and the commands the
 * screens send (play a list from a track, add to the queue, play next, transport).
 *
 * It connects when something is queued, and the service ends its session (disconnecting it) once nothing is, so an
 * empty session never sits in the system's list. Commands that only act on what is queued don't connect.
 * Main thread only.
 */
class TvPlayer(private val context: Context, private val scope: CoroutineScope, private val artworkUrl: (String?) -> String?) {
    private val token = SessionToken(context, ComponentName(context, TvPlaybackService::class.java))
    private var connection: Deferred<MediaController>? = null

    private val mutable = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = mutable.asStateFlow()

    /** The live connection, or a new one when there is none or the service ended the last. */
    private fun connect(): Deferred<MediaController> {
        connection?.let { if (it.isActive || connected(it) != null) return it }
        return scope.async {
            MediaController.Builder(context, token)
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(controller: MediaController) {
                        if (completed(connection) === controller) mutable.value = PlayerState()
                    }
                })
                .buildAsync().await().also { c ->
                    c.addListener(object : Player.Listener {
                        override fun onEvents(player: Player, events: Player.Events) = publish(player)
                    })
                    publish(c)
                }
        }.also { connection = it }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun completed(d: Deferred<MediaController>?): MediaController? =
        d?.takeIf { it.isCompleted }?.let { runCatching { it.getCompleted() }.getOrNull() }

    private fun connected(d: Deferred<MediaController>?): MediaController? = completed(d)?.takeIf { it.isConnected }

    private fun publish(p: Player) {
        val queue = (0 until p.mediaItemCount).mapNotNull { p.getMediaItemAt(it).toQueueTrack() }
        mutable.value = PlayerState(
            queue = queue,
            index = if (queue.isEmpty()) -1 else p.currentMediaItemIndex,
            isPlaying = p.isPlaying,
            isBuffering = p.playbackState == Player.STATE_BUFFERING,
            shuffle = p.shuffleModeEnabled,
            repeatMode = p.repeatMode,
            durationMs = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
        )
    }

    /** Runs [block] on the controller; [connect] = false skips it when nothing is connected (nothing queued). */
    private fun command(connect: Boolean = false, block: (MediaController) -> Unit) {
        val pending = if (connect) connect() else connection ?: return
        scope.launch {
            val c = runCatching { pending.await() }.getOrNull() ?: return@launch
            if (c.isConnected) block(c)
        }
    }

    private fun items(tracks: List<QueueTrack>): List<MediaItem> = tracks.map { it.toMediaItem(artworkUrl(it.artSha1)) }

    /** Replaces the queue with [tracks] and plays from [start]. [shuffle] plays them in shuffled order. */
    fun play(tracks: List<QueueTrack>, start: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        command(connect = true) { c ->
            c.shuffleModeEnabled = shuffle
            val first = if (shuffle) tracks.indices.random() else start.coerceIn(tracks.indices)
            c.setMediaItems(items(tracks), first, 0L)
            c.prepare()
            c.play()
        }
    }

    fun addToQueue(tracks: List<QueueTrack>) {
        if (tracks.isEmpty()) return
        command(connect = true) { c ->
            val wasEmpty = c.mediaItemCount == 0
            c.addMediaItems(items(tracks))
            if (wasEmpty) { c.prepare(); c.play() }
        }
    }

    fun playNext(tracks: List<QueueTrack>) {
        if (tracks.isEmpty()) return
        command(connect = true) { c ->
            if (c.mediaItemCount == 0) {
                c.setMediaItems(items(tracks)); c.prepare(); c.play()
            } else {
                c.addMediaItems(c.currentMediaItemIndex + 1, items(tracks))
            }
        }
    }

    fun playPause() = command { c -> if (c.isPlaying) c.pause() else resume(c) }
    /** Plays what is queued (the Play key); nothing queued, nothing happens. */
    fun resume() = command { resume(it) }
    fun pause() = command { it.pause() }
    private fun resume(c: MediaController) {
        if (c.mediaItemCount == 0) return
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
    }

    /** The remote's media keys, from [com.jamarr.tv.MainActivity]: they act on the player, whatever screen is up. */
    fun onMediaKey(action: RemoteControl.KeyAction) = when (action) {
        RemoteControl.KeyAction.PLAY -> resume()
        RemoteControl.KeyAction.PAUSE -> pause()
        RemoteControl.KeyAction.PLAY_PAUSE -> playPause()
        RemoteControl.KeyAction.NEXT -> next()
        RemoteControl.KeyAction.PREVIOUS -> previous()
        RemoteControl.KeyAction.FAST_FORWARD -> seekBy(RemoteControl.SEEK_STEP_MS)
        RemoteControl.KeyAction.REWIND -> seekBy(-RemoteControl.SEEK_STEP_MS)
    }
    fun next() = command { it.seekToNextMediaItem() }
    /** Back to the start of the track, or the previous one in the first seconds (Media3's rule). */
    fun previous() = command { it.seekToPrevious() }
    /** Seeks by [deltaMs]; past the end moves on. With the length not known yet, only the start bounds it. */
    fun seekBy(deltaMs: Long) = command { c ->
        val target = (c.currentPosition + deltaMs).coerceAtLeast(0L)
        c.seekTo(if (c.duration == C.TIME_UNSET) target else target.coerceAtMost(c.duration))
    }
    fun skipTo(index: Int) = command { c -> if (index in 0 until c.mediaItemCount) { c.seekToDefaultPosition(index); c.play() } }
    fun toggleShuffle() = command { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    fun cycleRepeat() = command { c ->
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
    fun stop() = command { c -> c.stop(); c.clearMediaItems() }

    /** The current position, or 0 with nothing connected. */
    fun positionMs(): Long = connected(connection)?.currentPosition ?: 0L
}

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
 * The UI's handle on [TvPlaybackService]: a [MediaController] connected once for the app's life, its state as a
 * [StateFlow], and the commands the screens send (play a list from a track, add to the queue, play next, transport).
 */
class TvPlayer(context: Context, private val scope: CoroutineScope, private val artworkUrl: (String?) -> String?) {
    private val token = SessionToken(context, ComponentName(context, TvPlaybackService::class.java))
    private val controller: Deferred<MediaController> = scope.async {
        MediaController.Builder(context, token).buildAsync().await().also { c ->
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = publish(player)
            })
            publish(c)
        }
    }

    private val mutable = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = mutable.asStateFlow()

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

    private fun command(block: (MediaController) -> Unit) {
        scope.launch { block(controller.await()) }
    }

    private fun items(tracks: List<QueueTrack>): List<MediaItem> = tracks.map { it.toMediaItem(artworkUrl(it.artSha1)) }

    /** Replaces the queue with [tracks] and plays from [start]. [shuffle] plays them in shuffled order. */
    fun play(tracks: List<QueueTrack>, start: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        command { c ->
            c.shuffleModeEnabled = shuffle
            val first = if (shuffle) tracks.indices.random() else start.coerceIn(tracks.indices)
            c.setMediaItems(items(tracks), first, 0L)
            c.prepare()
            c.play()
        }
    }

    fun addToQueue(tracks: List<QueueTrack>) {
        if (tracks.isEmpty()) return
        command { c ->
            val wasEmpty = c.mediaItemCount == 0
            c.addMediaItems(items(tracks))
            if (wasEmpty) { c.prepare(); c.play() }
        }
    }

    fun playNext(tracks: List<QueueTrack>) {
        if (tracks.isEmpty()) return
        command { c ->
            if (c.mediaItemCount == 0) {
                c.setMediaItems(items(tracks)); c.prepare(); c.play()
            } else {
                c.addMediaItems(c.currentMediaItemIndex + 1, items(tracks))
            }
        }
    }

    fun playPause() = command { c -> if (c.isPlaying) c.pause() else { if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() } }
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

    /** The current position, or 0 before the controller connects. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun positionMs(): Long = if (controller.isCompleted) controller.getCompleted().currentPosition else 0L
}

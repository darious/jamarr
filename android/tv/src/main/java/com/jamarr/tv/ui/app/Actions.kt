package com.jamarr.tv.ui.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import com.jamarr.tv.TvContainer
import com.jamarr.tv.nav.Navigator
import com.jamarr.tv.nav.Route
import com.jamarr.tv.player.QueueTrack
import com.jamarr.tv.player.toQueueTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the long-press track menu acts on: one track, and the list it was in (for "Play from here"). */
data class TrackMenuTarget(val track: QueueTrack, val list: List<QueueTrack> = emptyList(), val index: Int = -1, val artistMbid: String? = null)

/** Playing and navigating, shared by every screen. */
@Stable
class Actions(private val c: TvContainer, val navigator: Navigator) {
    private val menu = MutableStateFlow<TrackMenuTarget?>(null)
    val menuTarget: StateFlow<TrackMenuTarget?> = menu.asStateFlow()

    private val notice = MutableStateFlow<String?>(null)
    /** A short message at the bottom of the screen ("Added to the queue"). */
    val message: StateFlow<String?> = notice.asStateFlow()

    fun say(text: String) { notice.value = text }
    fun clearMessage() { notice.value = null }

    fun openMenu(target: TrackMenuTarget) { menu.value = target }
    fun closeMenu() { menu.value = null }

    /** Plays [tracks] from [index] (OK on a track plays the list from there). */
    fun play(tracks: List<QueueTrack>, index: Int = 0, shuffle: Boolean = false) {
        c.player.play(tracks, index, shuffle)
    }

    fun playNext(tracks: List<QueueTrack>) {
        c.player.playNext(tracks)
        say(if (tracks.size == 1) "Plays next: ${tracks[0].title}" else "${tracks.size} tracks play next")
    }

    fun addToQueue(tracks: List<QueueTrack>) {
        c.player.addToQueue(tracks)
        say(if (tracks.size == 1) "Added to the queue: ${tracks[0].title}" else "${tracks.size} tracks added to the queue")
    }

    /** Loads an album's tracks, then plays, shuffles or queues them. */
    fun album(albumMbid: String?, title: String, artist: String?, how: How) {
        c.scope.launch {
            val tracks = runCatching {
                if (albumMbid != null) c.api.albumTracks(c.serverUrl, c.tokenHolder.get(), albumMbid = albumMbid)
                else c.api.albumTracks(c.serverUrl, c.tokenHolder.get(), album = title, artist = artist)
            }.getOrElse { say("Couldn't load $title"); return@launch }.map { it.toQueueTrack() }
            when (how) {
                How.Play -> play(tracks)
                How.Shuffle -> play(tracks, shuffle = true)
                How.Queue -> addToQueue(tracks)
                How.Next -> playNext(tracks)
            }
        }
    }

    enum class How { Play, Shuffle, Queue, Next }

    fun openAlbum(albumMbid: String?, title: String, artist: String?) = navigator.push(Route.Album(albumMbid, title, artist, navigator.current.section))
    fun openArtist(mbid: String?, name: String) = navigator.push(Route.Artist(mbid, name, navigator.current.section))
}

val LocalActions = staticCompositionLocalOf<Actions> { error("no Actions") }

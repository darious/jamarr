package com.jamarr.tv.ui.app

import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import com.jamarr.android.data.TopTrackList
import com.jamarr.android.data.toSearchTrack
import com.jamarr.android.data.topTrackEntries
import com.jamarr.tv.TvContainer
import com.jamarr.tv.nav.Navigator
import com.jamarr.tv.nav.Route
import com.jamarr.tv.player.QueueTrack
import com.jamarr.tv.player.toQueueTrack
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the long-press menu (hold OK, or the Menu key) acts on. */
sealed interface MenuTarget

/** One track, and the list it was in (for "Play from here"). */
data class TrackMenuTarget(
    val track: QueueTrack,
    val list: List<QueueTrack> = emptyList(),
    val index: Int = -1,
    val artistMbid: String? = null,
) : MenuTarget

data class AlbumMenuTarget(
    val albumMbid: String?,
    val title: String,
    val artist: String?,
    val artSha1: String?,
    val artistMbid: String? = null,
) : MenuTarget

data class ArtistMenuTarget(val mbid: String?, val name: String, val artSha1: String?) : MenuTarget

/** Playing and navigating, shared by every screen. */
@Stable
class Actions(private val c: TvContainer, val navigator: Navigator) {
    private val menu = MutableStateFlow<MenuTarget?>(null)
    val menuTarget: StateFlow<MenuTarget?> = menu.asStateFlow()

    private val notice = MutableStateFlow<String?>(null)
    /** A short message at the bottom of the screen ("Added to the queue"). */
    val message: StateFlow<String?> = notice.asStateFlow()

    fun say(text: String) { notice.value = text }
    fun clearMessage() { notice.value = null }

    fun openMenu(target: MenuTarget) { menu.value = target }
    fun closeMenu() { menu.value = null }

    /**
     * Plays [tracks] from [index] (OK on a track plays the list from there) and opens Now Playing over the current
     * page, so Back returns to it. Play next / Add to queue leave you where you are.
     */
    fun play(tracks: List<QueueTrack>, index: Int = 0, shuffle: Boolean = false) {
        if (tracks.isEmpty()) return
        c.player.play(tracks, index, shuffle)
        if (navigator.current != Route.NowPlaying) navigator.push(Route.NowPlaying)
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

    /** Loads a playlist's tracks and plays them (the Play key on a playlist card). */
    fun playlist(id: Long, name: String) {
        c.scope.launch {
            val tracks = runCatching { c.api.playlistDetail(c.serverUrl, c.tokenHolder.get(), id) }
                .getOrElse { say("Couldn't load $name"); return@launch }
                .tracks.map { QueueTrack(it.trackId, it.title, it.artist, it.album, it.artSha1, null, it.durationSeconds) }
            play(tracks)
        }
    }

    fun albumMenu(albumMbid: String?, title: String, artist: String?, artSha1: String?) =
        openMenu(AlbumMenuTarget(albumMbid, title, artist, artSha1))

    fun artistMenu(mbid: String?, name: String, artSha1: String?) = openMenu(ArtistMenuTarget(mbid, name, artSha1))

    /**
     * Plays an artist's top tracks that are in the library: the web's Most Scrobbled list, else Most Listened,
     * else Singles (the same lists as the artist page).
     */
    fun artist(mbid: String?, name: String, how: How) {
        c.scope.launch {
            val detail = runCatching {
                c.api.artistDetail(c.serverUrl, c.tokenHolder.get(), mbid = mbid, name = if (mbid == null) name else null)
            }.getOrNull()
            val tracks = detail?.let { d ->
                TopTrackList.entries.asSequence()
                    .map { list -> d.topTrackEntries(list).mapNotNull { it.toSearchTrack(d.name) } }
                    .firstOrNull { it.isNotEmpty() }
            }.orEmpty().map { it.toQueueTrack() }
            if (tracks.isEmpty()) { say("No tracks by $name to play"); return@launch }
            when (how) {
                How.Play -> play(tracks)
                How.Shuffle -> play(tracks, shuffle = true)
                How.Queue -> addToQueue(tracks)
                How.Next -> playNext(tracks)
            }
        }
    }

    fun openAlbum(albumMbid: String?, title: String, artist: String?) = navigator.push(Route.Album(albumMbid, title, artist, navigator.current.section))
    fun openArtist(mbid: String?, name: String) = navigator.push(Route.Artist(mbid, name, navigator.current.section))
}

val LocalActions = staticCompositionLocalOf<Actions> { error("no Actions") }

package com.jamarr.tv.presentation

import androidx.lifecycle.viewModelScope
import com.jamarr.android.data.AlbumDetail
import com.jamarr.android.data.ArtistDetail
import com.jamarr.android.data.ArtistSummary
import com.jamarr.android.data.ArtistTrackEntry
import com.jamarr.android.data.HomeAlbum
import com.jamarr.android.data.HomeArtist
import com.jamarr.android.data.PlaylistDetail
import com.jamarr.android.data.PlaylistSummary
import com.jamarr.android.data.SearchTrack
import com.jamarr.android.data.TopTrackList
import com.jamarr.android.data.toSearchTrack
import com.jamarr.android.data.topTrackEntries
import com.jamarr.tv.TvContainer
import com.jamarr.tv.player.QueueTrack
import com.jamarr.tv.player.toQueueTrack
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** An album card: what Home rows, grids and search show. */
data class AlbumCard(
    val title: String,
    val artist: String?,
    val artSha1: String?,
    val albumMbid: String?,
    val year: String? = null,
    val hires: Boolean = false,
    val trackCount: Int? = null,
    val durationSeconds: Double? = null,
) {
    val key: String get() = albumMbid ?: "$artist/$title"
}

/** An artist card (round picture). */
data class ArtistCard(val name: String, val mbid: String?, val artSha1: String?, val sub: String? = null) {
    val key: String get() = mbid ?: name
}

// Home rows' `album_mbid` is the release group; the album endpoints want the release (`mb_release_id`).
fun HomeAlbum.toCard() = AlbumCard(
    album, artistName, artSha1, mbReleaseId ?: mbid ?: albumMbid, year?.take(4), isHires == 1, trackCount, totalDuration,
)

fun AlbumDetail.toCard() = AlbumCard(
    album, artistName ?: artists.firstOrNull()?.name, artSha1, albumMbid ?: mbReleaseId, (year ?: releaseDate)?.take(4),
    isHires == 1, trackCount, totalDuration,
)

fun HomeArtist.toCard() = ArtistCard(name, mbid, artSha1)

// ---------------------------------------------------------------------------------------------------------------

data class HomeRow(val title: String, val albums: List<AlbumCard> = emptyList(), val artists: List<ArtistCard> = emptyList())

class HomeViewModel(c: TvContainer) : LoadingViewModel<List<HomeRow>>(c) {
    init { reload() }

    override suspend fun load(): List<HomeRow> {
        val home = c.api.home(server, token, limit = 24)
        return listOf(
            HomeRow("Recently added", albums = home.recentlyAddedAlbums.map { it.toCard() }),
            HomeRow("Jump back in", albums = home.recentlyPlayedAlbums.map { it.toCard() }),
            HomeRow("New releases", albums = home.newReleases.map { it.toCard() }),
            HomeRow("Artists you've played", artists = home.recentlyPlayedArtists.map { it.toCard() }),
            HomeRow("Discover", artists = home.discoverArtists.map { it.toCard() }),
        ).filter { it.albums.isNotEmpty() || it.artists.isNotEmpty() }
    }
}

// ---------------------------------------------------------------------------------------------------------------

data class ArtistsPage(
    val letters: List<String>,
    val letter: String?,
    val favouritesOnly: Boolean,
    val artists: List<ArtistSummary>,
)

class ArtistsViewModel(c: TvContainer) : LoadingViewModel<ArtistsPage>(c) {
    private var letter: String? = null
    private var favouritesOnly = false
    private var letters: List<String> = emptyList()

    init { reload() }

    override suspend fun load(): ArtistsPage {
        if (letters.isEmpty()) letters = c.api.artistIndex(server)
        if (letter == null && !favouritesOnly) letter = letters.firstOrNull { it != "#" } ?: letters.firstOrNull()
        val list = if (favouritesOnly) c.api.artists(server, favoriteOnly = true) else c.api.artists(server, startsWith = letter)
        return ArtistsPage(letters, letter, favouritesOnly, list)
    }

    fun pickLetter(l: String) {
        if (l == letter && !favouritesOnly) return
        letter = l; favouritesOnly = false; reload()
    }

    fun showFavourites(on: Boolean) {
        if (on == favouritesOnly) return
        favouritesOnly = on; reload()
    }
}

// ---------------------------------------------------------------------------------------------------------------

/** The artist page's release tabs, in the web's order. */
enum class ReleaseTab(val label: String) {
    Albums("Albums"), EPs("EPs"), Singles("Singles"), Compilations("Compilations"), Live("Live"),
    AppearsOn("Appears On"), Similar("Similar artists"),
}

data class ArtistPage(
    val detail: ArtistDetail,
    val releases: Map<ReleaseTab, List<AlbumCard>>,
) {
    fun tracks(list: TopTrackList): List<ArtistTrackEntry> = detail.topTrackEntries(list)
    fun playable(list: TopTrackList): List<SearchTrack> = tracks(list).mapNotNull { it.toSearchTrack(detail.name) }
}

class ArtistViewModel(c: TvContainer, private val mbid: String?, private val name: String) : LoadingViewModel<ArtistPage>(c) {
    init { reload() }

    override suspend fun load(): ArtistPage = coroutineScope {
        val detail = async { c.api.artistDetail(server, token, mbid = mbid, name = if (mbid == null) name else null) }
        val albums = async { mbid?.let { c.api.artistAlbums(server, token, it) }.orEmpty() }
        val d = detail.await() ?: throw IllegalStateException("$name isn't in the library.")
        ArtistPage(d, groupReleases(albums.await()))
    }

    fun toggleFavourite() {
        val page = (state.value as? Load.Ready)?.value ?: return
        val id = page.detail.mbid ?: return
        val now = !page.detail.isFavorite
        update { it.copy(detail = it.detail.copy(isFavorite = now)) }
        viewModelScope.launch {
            runCatching { c.api.setArtistFavorite(server, token, id, now) }
                .onFailure { update { p -> p.copy(detail = p.detail.copy(isFavorite = !now)) } }
        }
    }

    companion object {
        /** As the web artist page: appears-on first, then by release type (unknown types count as albums), newest first. */
        fun groupReleases(albums: List<AlbumDetail>): Map<ReleaseTab, List<AlbumCard>> {
            val groups = linkedMapOf<ReleaseTab, MutableList<AlbumDetail>>()
            for (a in albums) {
                val tab = if (a.type == "appears_on") ReleaseTab.AppearsOn else when (a.releaseType?.lowercase()) {
                    "ep" -> ReleaseTab.EPs
                    "single" -> ReleaseTab.Singles
                    "compilation" -> ReleaseTab.Compilations
                    "live" -> ReleaseTab.Live
                    else -> ReleaseTab.Albums
                }
                groups.getOrPut(tab) { mutableListOf() } += a
            }
            return ReleaseTab.entries.mapNotNull { tab ->
                groups[tab]?.sortedByDescending { it.year ?: it.releaseDate ?: "" }?.map { it.toCard() }?.let { tab to it }
            }.toMap()
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------

data class AlbumPage(val detail: AlbumDetail?, val card: AlbumCard, val tracks: List<SearchTrack>)

class AlbumViewModel(
    c: TvContainer,
    private val albumMbid: String?,
    private val title: String,
    private val artist: String?,
) : LoadingViewModel<AlbumPage>(c) {
    init { reload() }

    override suspend fun load(): AlbumPage = coroutineScope {
        val detail = async { albumMbid?.let { c.api.albumDetail(server, token, albumMbid = it) } }
        val tracks = async {
            if (albumMbid != null) c.api.albumTracks(server, token, albumMbid = albumMbid)
            else c.api.albumTracks(server, token, album = title, artist = artist)
        }
        val d = detail.await()
        val card = d?.toCard() ?: AlbumCard(title, artist, tracks.await().firstOrNull()?.artSha1, albumMbid)
        AlbumPage(d, card, tracks.await())
    }

    fun toggleFavourite() {
        val page = (state.value as? Load.Ready)?.value ?: return
        val detail = page.detail ?: return
        val id = detail.albumMbid ?: return
        val now = !detail.isFavorite
        update { it.copy(detail = it.detail?.copy(isFavorite = now)) }
        viewModelScope.launch {
            runCatching { c.api.setAlbumFavorite(server, token, id, now) }
                .onFailure { update { p -> p.copy(detail = p.detail?.copy(isFavorite = !now)) } }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------

/**
 * The Albums page: the most recently added albums. There is no A–Z here: the server's only full album list
 * (`/api/albums` without a filter) is one ~30 MB answer on a large library, too much for a TV.
 */
class AlbumsViewModel(c: TvContainer) : LoadingViewModel<List<AlbumCard>>(c) {
    init { reload() }

    override suspend fun load(): List<AlbumCard> = c.api.recentlyAddedAlbums(server, token, limit = RECENT_ALBUMS).map { it.toCard() }

    companion object {
        const val RECENT_ALBUMS = 300
    }
}

// ---------------------------------------------------------------------------------------------------------------

enum class PlaylistSort(val label: String) { Updated("Recently updated"), Name("Name") }

data class PlaylistsPage(val sort: PlaylistSort, val playlists: List<PlaylistSummary>)

class PlaylistsViewModel(c: TvContainer) : LoadingViewModel<PlaylistsPage>(c) {
    init { reload() }

    override suspend fun load(): PlaylistsPage = PlaylistsPage(PlaylistSort.Updated, sorted(c.api.playlists(server, token), PlaylistSort.Updated))

    fun sortBy(s: PlaylistSort) = update { it.copy(sort = s, playlists = sorted(it.playlists, s)) }

    private fun sorted(list: List<PlaylistSummary>, s: PlaylistSort) = when (s) {
        PlaylistSort.Updated -> list.sortedByDescending { it.updatedAt ?: "" }
        PlaylistSort.Name -> list.sortedBy { it.name.lowercase() }
    }
}

class PlaylistViewModel(c: TvContainer, private val id: Long) : LoadingViewModel<PlaylistDetail>(c) {
    init { reload() }

    override suspend fun load(): PlaylistDetail = c.api.playlistDetail(server, token, id)
}

fun PlaylistDetail.queue(): List<QueueTrack> = tracks.map {
    QueueTrack(it.trackId, it.title, it.artist, it.album, it.artSha1, null, it.durationSeconds)
}

fun List<SearchTrack>.queue(): List<QueueTrack> = map { it.toQueueTrack() }

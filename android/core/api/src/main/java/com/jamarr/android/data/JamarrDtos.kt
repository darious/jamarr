package com.jamarr.android.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LoginRequest(
    val username: String,
    val password: String,
)

@Serializable
data class LoginResponse(
    @SerialName("access_token")
    val accessToken: String,
    @SerialName("token_type")
    val tokenType: String = "bearer",
)

@Serializable
data class RefreshResponse(
    @SerialName("access_token")
    val accessToken: String,
    @SerialName("token_type")
    val tokenType: String = "bearer",
)

@Serializable
data class SearchResponse(
    val artists: List<SearchArtist> = emptyList(),
    val albums: List<SearchAlbum> = emptyList(),
    val tracks: List<SearchTrack> = emptyList(),
)

@Serializable
data class SearchArtist(
    val name: String,
    val mbid: String? = null,
    @SerialName("image_url")
    val imageUrl: String? = null,
    @SerialName("art_sha1")
    val artSha1: String? = null,
)

@Serializable
data class SearchAlbum(
    val title: String,
    val artist: String,
    val mbid: String? = null,
    @SerialName("art_sha1")
    val artSha1: String? = null,
)

@Serializable
data class SearchTrack(
    val id: Long,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    @SerialName("mb_release_id")
    val mbReleaseId: String? = null,
    @SerialName("duration_seconds")
    val durationSeconds: Double? = null,
    @SerialName("art_sha1")
    val artSha1: String? = null,
    /** Source bitrate in bits per second; only `/api/tracks` sends it. */
    val bitrate: Long? = null,
)

@Serializable
data class StreamUrlResponse(
    val url: String,
    @SerialName("stream_quality")
    val streamQuality: String = "original",
    @SerialName("stream_quality_label")
    val streamQualityLabel: String = "Original",
    @SerialName("stream_mime_type")
    val streamMimeType: String? = null,
    @SerialName("original_quality_label")
    val originalQualityLabel: String = "Original",
    // Source characteristics, so the client can skip ladder rungs that would
    // not shrink this track. Absent on older servers, hence nullable.
    @SerialName("source_sample_rate_hz")
    val sourceSampleRateHz: Int? = null,
    @SerialName("source_bit_depth")
    val sourceBitDepth: Int? = null,
)

data class HomeContent(
    val newReleases: List<HomeAlbum> = emptyList(),
    val recentlyAddedAlbums: List<HomeAlbum> = emptyList(),
    val recentlyPlayedAlbums: List<HomeAlbum> = emptyList(),
    val discoverArtists: List<HomeArtist> = emptyList(),
    val recentlyPlayedArtists: List<HomeArtist> = emptyList(),
)

@Serializable
data class HomeAlbum(
    val album: String,
    @SerialName("artist_name")
    val artistName: String,
    @SerialName("art_sha1")
    val artSha1: String? = null,
    @SerialName("is_hires")
    val isHires: Int = 0,
    val year: String? = null,
    @SerialName("track_count")
    val trackCount: Int? = null,
    @SerialName("total_duration")
    val totalDuration: Double? = null,
    val mbid: String? = null,
    @SerialName("mb_release_id")
    val mbReleaseId: String? = null,
    @SerialName("album_mbid")
    val albumMbid: String? = null,
    @SerialName("artist_mbid")
    val artistMbid: String? = null,
)

@Serializable
data class HomeArtist(
    val mbid: String? = null,
    val name: String,
    @SerialName("image_url")
    val imageUrl: String? = null,
    @SerialName("art_sha1")
    val artSha1: String? = null,
    val bio: String? = null,
)

@Serializable
data class ArtistDetail(
    val mbid: String? = null,
    val name: String,
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    val bio: String? = null,
    @SerialName("primary_album_count") val primaryAlbumCount: Int = 0,
    @SerialName("appears_on_album_count") val appearsOnAlbumCount: Int = 0,
    val listens: Int = 0,
    @SerialName("lastfm_url") val lastfmUrl: String? = null,
    @SerialName("musicbrainz_url") val musicbrainzUrl: String? = null,
    @SerialName("wikipedia_url") val wikipediaUrl: String? = null,
    @SerialName("discogs_url") val discogsUrl: String? = null,
    @SerialName("spotify_url") val spotifyUrl: String? = null,
    @SerialName("tidal_url") val tidalUrl: String? = null,
    @SerialName("qobuz_url") val qobuzUrl: String? = null,
    val homepage: String? = null,
    @SerialName("top_tracks") val topTracks: List<ArtistTrackEntry> = emptyList(),
    @SerialName("most_listened") val mostListened: List<ArtistTrackEntry> = emptyList(),
    val singles: List<ArtistTrackEntry> = emptyList(),
    @SerialName("similar_artists") val similarArtists: List<SimilarArtist> = emptyList(),
    val genres: List<ArtistGenre> = emptyList(),
    @SerialName("is_favorite") val isFavorite: Boolean = false,
)

@Serializable
data class ArtistTrackEntry(
    val name: String? = null,
    val title: String? = null,
    val album: String? = null,
    val date: String? = null,
    @SerialName("local_track_id") val localTrackId: Long? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    @SerialName("mb_release_id") val mbReleaseId: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    val plays: Int? = null,
    val popularity: Int? = null,
) {
    val displayTitle: String get() = title ?: name ?: "Untitled"
}

@Serializable
data class SimilarArtist(
    val name: String,
    val mbid: String? = null,
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    @SerialName("in_library") val inLibrary: Boolean = false,
    @SerialName("external_url") val externalUrl: String? = null,
)

@Serializable
data class ArtistGenre(val name: String, val count: Int = 0)

@Serializable
data class AlbumDetail(
    val album: String,
    @SerialName("artist_name") val artistName: String? = null,
    @SerialName("album_mbid") val albumMbid: String? = null,
    @SerialName("mb_release_id") val mbReleaseId: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    val year: String? = null,
    @SerialName("release_type") val releaseType: String? = null,
    @SerialName("peak_chart_position") val peakChartPosition: Int? = null,
    @SerialName("track_count") val trackCount: Int? = null,
    @SerialName("total_duration") val totalDuration: Double? = null,
    @SerialName("is_hires") val isHires: Int = 0,
    val label: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    val listens: Int = 0,
    val type: String? = null,
    val artists: List<AlbumArtistRef> = emptyList(),
    val description: String? = null,
    @SerialName("is_favorite") val isFavorite: Boolean = false,
)

@Serializable
data class FavoriteToggleRequest(val favorite: Boolean)

@Serializable
data class FavoriteArtist(
    val mbid: String,
    val name: String,
    @SerialName("art_sha1") val artSha1: String? = null,
    val listens: Int = 0,
)

@Serializable
data class FavoriteRelease(
    @SerialName("album_mbid") val albumMbid: String,
    val title: String,
    @SerialName("artist_name") val artistName: String? = null,
    val year: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
)

@Serializable
data class AlbumArtistRef(
    val name: String,
    val mbid: String? = null,
    @SerialName("sort_name") val sortName: String? = null,
)

@Serializable
data class PlaylistSummary(
    val id: Long,
    val name: String,
    val description: String? = null,
    @SerialName("track_count") val trackCount: Int = 0,
    @SerialName("total_duration") val totalDuration: Double = 0.0,
    @SerialName("updated_at") val updatedAt: String? = null,
    val thumbnails: List<String> = emptyList(),
)

@Serializable
data class PlaylistDetail(
    val id: Long,
    val name: String,
    val description: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("track_count") val trackCount: Int = 0,
    @SerialName("total_duration") val totalDuration: Double = 0.0,
    val tracks: List<PlaylistTrack> = emptyList(),
)

@Serializable
data class PlaylistTrack(
    @SerialName("playlist_track_id") val playlistTrackId: Long,
    val position: Int,
    @SerialName("track_id") val trackId: Long,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    val plays: Int = 0,
)

@Serializable
data class ChartAlbum(
    val position: Int,
    val title: String,
    val artist: String,
    @SerialName("last_week") val lastWeek: String? = null,
    val peak: String? = null,
    val weeks: String? = null,
    val status: String = "",
    @SerialName("release_mbid") val releaseMbid: String? = null,
    @SerialName("release_group_mbid") val releaseGroupMbid: String? = null,
    @SerialName("in_library") val inLibrary: Boolean = false,
    @SerialName("local_album_mbid") val localAlbumMbid: String? = null,
    @SerialName("local_title") val localTitle: String? = null,
    @SerialName("local_artist") val localArtist: String? = null,
    @SerialName("artist_mbid") val artistMbid: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
)

@Serializable
data class HistoryStats(
    /** Plays per day (`yyyy-MM-dd`), newest first. */
    val daily: List<HistoryDay> = emptyList(),
    val artists: List<HistoryArtistEntry> = emptyList(),
    val albums: List<HistoryAlbumEntry> = emptyList(),
    val tracks: List<HistoryTrackEntry> = emptyList(),
)

@Serializable
data class HistoryArtistEntry(
    @SerialName("artist_name") val artistName: String? = null,
    val artist: String? = null,
    @SerialName("artist_mbid") val artistMbid: String? = null,
    val mbid: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    val plays: Int = 0,
) {
    val displayName: String get() = artistName ?: artist ?: "Unknown"
    val resolvedMbid: String? get() = artistMbid ?: mbid
}

@Serializable
data class HistoryAlbumEntry(
    val album: String? = null,
    val title: String? = null,
    val artist: String? = null,
    @SerialName("mb_release_id") val mbReleaseId: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    val plays: Int = 0,
) {
    val displayTitle: String get() = album ?: title ?: "Unknown"
}

@Serializable
data class HistoryTrackEntry(
    val id: Long? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    @SerialName("mb_release_id") val mbReleaseId: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    val plays: Int = 0,
) {
    val displayTitle: String get() = title ?: "Untitled"
}

@Serializable
data class HistoryDay(val day: String, val plays: Int = 0)

@Serializable
data class PlaybackHistoryEntry(
    val track: PlaybackHistoryTrack? = null,
    val timestamp: String? = null,
    /** `local` (played through Jamarr), `listenbrainz` or `lastfm`. */
    val source: String? = null,
    @SerialName("client_id") val clientId: String? = null,
    @SerialName("client_ip") val clientIp: String? = null,
)

@Serializable
data class PlaybackHistoryTrack(
    val id: Long,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("mb_release_id") val mbReleaseId: String? = null,
)

@Serializable
data class Renderer(
    val udn: String,
    @SerialName("renderer_id") val rendererId: String? = null,
    @SerialName("name") private val apiName: String = "",
    @SerialName("friendly_name") private val friendlyName: String? = null,
    val type: String = "upnp",
    val kind: String? = null,
    @SerialName("native_id") val nativeId: String? = null,
    val ip: String? = null,
    @SerialName("icon_url") val iconUrl: String? = null,
    val manufacturer: String? = null,
    @SerialName("model_name") val modelName: String? = null,
    @SerialName("model_number") val modelNumber: String? = null,
    @SerialName("serial_number") val serialNumber: String? = null,
    @SerialName("firmware_version") val firmwareVersion: String? = null,
    @SerialName("cast_type") val castType: String? = null,
    @SerialName("supports_events") val supportsEvents: Boolean? = null,
    @SerialName("supports_gapless") val supportsGapless: Boolean? = null,
    @SerialName("supported_mime_types") val supportedMimeTypes: String? = null,
) {
    val name: String get() = apiName.ifBlank { friendlyName.orEmpty() }
    val activeKey: String get() = rendererId ?: udn
    val rendererKind: String get() = kind ?: type
    val isLocal: Boolean get() = activeKey.startsWith("local:") || udn.startsWith("local:")
}

@Serializable
data class PlayerStateResponse(
    val queue: List<PlayerStateTrack> = emptyList(),
    @SerialName("current_index") val currentIndex: Int = -1,
    @SerialName("position_seconds") val positionSeconds: Double = 0.0,
    @SerialName("is_playing") val isPlaying: Boolean = false,
    val renderer: String = "",
    @SerialName("renderer_id") val rendererId: String? = null,
    @SerialName("renderer_kind") val rendererKind: String? = null,
    @SerialName("transport_state") val transportState: String? = null,
    val volume: Int? = null,
)

@Serializable
data class PlayerStateTrack(
    val id: Long,
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("mb_release_id") val mbReleaseId: String? = null,
)

/** One play made offline, as `POST /api/history/offline` takes it. */
@Serializable
data class OfflinePlayUpload(
    @SerialName("track_id") val trackId: Long,
    /** ISO-8601 instant the track started playing. */
    @SerialName("played_at") val playedAt: String,
    @SerialName("ms_played") val msPlayed: Long,
)

@Serializable
data class OfflinePlayBatch(
    @SerialName("client_id") val clientId: String?,
    val plays: List<OfflinePlayUpload>,
)

@Serializable
data class OfflinePlayResult(
    val recorded: Int = 0,
    val duplicates: Int = 0,
    @SerialName("too_short") val tooShort: Int = 0,
    @SerialName("unknown_tracks") val unknownTracks: Int = 0,
    val invalid: Int = 0,
)

/** `/api/auth/device/start`: the codes a keyboardless client (the TV) signs in with. */
@Serializable
data class DeviceCodeStart(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_path") val verificationPath: String = "/activate",
    @SerialName("expires_in") val expiresIn: Int = 600,
    val interval: Int = 5,
)

/** One poll of `/api/auth/device/poll`. */
sealed interface DevicePoll {
    /** Not approved yet: poll again after the interval. */
    data object Pending : DevicePoll
    /** Polled too fast: wait longer. */
    data object SlowDown : DevicePoll
    /** The user refused it on /activate. */
    data object Denied : DevicePoll
    /** Unknown, expired or already used: start over. */
    data object Expired : DevicePoll
    /** Signed in; the refresh cookie is in the cookie jar. */
    data class Approved(val accessToken: String, val username: String?, val displayName: String?) : DevicePoll
}

@Serializable
data class DeviceLoginResponse(
    @SerialName("access_token") val accessToken: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
)

/** A row of `/api/artists` (the A–Z list). */
@Serializable
data class ArtistSummary(
    val mbid: String? = null,
    val name: String,
    @SerialName("sort_name") val sortName: String? = null,
    @SerialName("art_sha1") val artSha1: String? = null,
    @SerialName("primary_album_count") val primaryAlbumCount: Int = 0,
    @SerialName("appears_on_album_count") val appearsOnAlbumCount: Int = 0,
    @SerialName("is_favorite") val isFavorite: Boolean = false,
)

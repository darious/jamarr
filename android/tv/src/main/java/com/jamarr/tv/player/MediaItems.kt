package com.jamarr.tv.player

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.jamarr.android.data.SearchTrack
import com.jamarr.android.playback.StreamCacheKeys

/** A track in the TV's queue, as the UI shows it. */
data class QueueTrack(
    val id: Long,
    val title: String,
    val artist: String?,
    val album: String?,
    val artSha1: String?,
    val releaseMbid: String?,
    val durationSeconds: Double?,
)

fun SearchTrack.toQueueTrack() = QueueTrack(id, title, artist, album, artSha1, mbReleaseId, durationSeconds)

private const val EXTRA_ART = "jamarr.art_sha1"
private const val EXTRA_RELEASE = "jamarr.release_mbid"
private const val EXTRA_DURATION = "jamarr.duration_s"

/** The stable track URI the player queues; the service resolves it to a signed stream URL when it opens. */
fun trackUri(id: Long) = "${StreamCacheKeys.JAMARR_SCHEME}://track/$id"

/** A queue item; its metadata carries `orbit.kind` = `music` for other apps (Orbit protocol §3). */
fun QueueTrack.toMediaItem(artworkUrl: String?): MediaItem {
    val extras = Bundle().apply {
        putString(RemoteControl.EXTRA_KIND, RemoteControl.KIND_MUSIC)
        putString(EXTRA_ART, artSha1)
        putString(EXTRA_RELEASE, releaseMbid)
        durationSeconds?.let { putDouble(EXTRA_DURATION, it) }
    }
    return MediaItem.Builder()
        .setMediaId(trackUri(id))
        .setUri(trackUri(id))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setArtist(artist)
                .setAlbumTitle(album)
                .setArtworkUri(artworkUrl?.toUri())
                .setIsPlayable(true)
                .setIsBrowsable(false)
                .setExtras(extras)
                .build(),
        )
        .build()
}

fun MediaItem.toQueueTrack(): QueueTrack? {
    val id = StreamCacheKeys.trackIdFromUri(mediaId) ?: return null
    val m = mediaMetadata
    val extras = m.extras
    return QueueTrack(
        id = id,
        title = m.title?.toString().orEmpty(),
        artist = m.artist?.toString(),
        album = m.albumTitle?.toString(),
        artSha1 = extras?.getString(EXTRA_ART),
        releaseMbid = extras?.getString(EXTRA_RELEASE),
        durationSeconds = extras?.takeIf { it.containsKey(EXTRA_DURATION) }?.getDouble(EXTRA_DURATION),
    )
}

package com.jamarr.tv.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.jamarr.tv.ui.app.Actions
import com.jamarr.tv.ui.app.AlbumMenuTarget
import com.jamarr.tv.ui.app.ArtistMenuTarget
import com.jamarr.tv.ui.app.MenuTarget
import com.jamarr.tv.ui.app.TrackMenuTarget
import com.jamarr.tv.ui.components.ArtImage
import com.jamarr.tv.ui.components.FocusSurface
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JShapes

/**
 * The long-press menu (hold OK, or the Menu key) on a track, album or artist: a panel on the right over a dimmed
 * screen. Tracks: Play from here, Play next, Add to queue, Go to album, Go to artist. Albums: Play, Shuffle, Play
 * next, Add to queue, Go to artist. Artists: Play, Shuffle, Add to queue (their top tracks), Go to artist. Back
 * closes it. No editing: playlists are changed on the web and phone.
 */
@Composable
fun ItemMenu(target: MenuTarget, actions: Actions) {
    val first = remember { FocusRequester() }
    BackHandler { actions.closeMenu() }
    LaunchedEffect(target) { first.requestFocusWhenReady() }
    val (title, sub, art, key, round) = when (target) {
        is TrackMenuTarget -> Header(target.track.title, listOfNotNull(target.track.artist, target.track.album).joinToString(" · "), target.track.artSha1, target.track.album ?: target.track.title, false)
        is AlbumMenuTarget -> Header(target.title, target.artist.orEmpty(), target.artSha1, target.albumMbid ?: target.title, false)
        is ArtistMenuTarget -> Header(target.name, "Artist", target.artSha1, target.mbid ?: target.name, true)
    }
    Box(Modifier.fillMaxSize().background(Color(0x8C05060A))) {
        Column(
            Modifier.align(Alignment.CenterEnd).width(260.dp).fillMaxHeight().background(JColors.Raised)
                .padding(horizontal = 18.dp, vertical = 32.dp).focusGroup(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 11.dp)) {
                val px = with(LocalDensity.current) { 36.dp.roundToPx() }
                ArtImage(art, key, px, Modifier.size(36.dp).clip(if (round) JShapes.Round else JShapes.Badge))
                Column(Modifier.padding(start = 9.dp)) {
                    Text(title, style = J.type.cardTitle.copy(fontSize = J.type.cardTitle.fontSize * 1.1f), color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (sub.isNotBlank()) Text(sub, style = J.type.meta, color = JColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(0.5.dp).background(JColors.Border))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                var firstSet = false
                fun mod(): Modifier = if (!firstSet) { firstSet = true; Modifier.focusRequester(first) } else Modifier
                fun go(block: () -> Unit) = { actions.closeMenu(); block() }
                when (target) {
                    is TrackMenuTarget -> {
                        val t = target.track
                        if (target.index >= 0 && target.list.isNotEmpty()) {
                            MenuItem("Play from here", JIcons.Play, mod(), go { actions.play(target.list, target.index) })
                        } else {
                            MenuItem("Play", JIcons.Play, mod(), go { actions.play(listOf(t)) })
                        }
                        MenuItem("Play next", JIcons.PlayNext, mod(), go { actions.playNext(listOf(t)) })
                        MenuItem("Add to queue", JIcons.AddToQueue, mod(), go { actions.addToQueue(listOf(t)) })
                        Divider()
                        if (t.album != null || t.releaseMbid != null) {
                            MenuItem("Go to album", JIcons.Disc, mod(), go { actions.openAlbum(t.releaseMbid, t.album.orEmpty(), t.artist) })
                        }
                        if (t.artist != null) {
                            MenuItem("Go to artist", JIcons.Artists, mod(), go { actions.openArtist(target.artistMbid, t.artist) })
                        }
                    }
                    is AlbumMenuTarget -> {
                        val a = target
                        MenuItem("Play", JIcons.Play, mod(), go { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Play) })
                        MenuItem("Shuffle", JIcons.Shuffle, mod(), go { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Shuffle) })
                        MenuItem("Play next", JIcons.PlayNext, mod(), go { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Next) })
                        MenuItem("Add to queue", JIcons.AddToQueue, mod(), go { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Queue) })
                        if (a.artist != null) {
                            Divider()
                            MenuItem("Go to artist", JIcons.Artists, mod(), go { actions.openArtist(a.artistMbid, a.artist) })
                        }
                    }
                    is ArtistMenuTarget -> {
                        val a = target
                        MenuItem("Play top tracks", JIcons.Play, mod(), go { actions.artist(a.mbid, a.name, Actions.How.Play) })
                        MenuItem("Shuffle top tracks", JIcons.Shuffle, mod(), go { actions.artist(a.mbid, a.name, Actions.How.Shuffle) })
                        MenuItem("Add top tracks to queue", JIcons.AddToQueue, mod(), go { actions.artist(a.mbid, a.name, Actions.How.Queue) })
                        Divider()
                        MenuItem("Go to artist", JIcons.Artists, mod(), go { actions.openArtist(a.mbid, a.name) })
                    }
                }
            }
        }
    }
}

private data class Header(val title: String, val sub: String, val art: String?, val key: String, val round: Boolean)

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(0.5.dp).background(JColors.Border))
}

@Composable
private fun MenuItem(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    FocusSurface(
        onClick, modifier.fillMaxWidth().height(31.dp), shape = JShapes.Panel,
        contentPadding = PaddingValues(horizontal = 11.dp),
    ) {
        Icon(icon, null, Modifier.size(12.dp), tint = LocalContentColor.current)
        Box(Modifier.width(9.dp))
        Text(label, style = J.type.button.copy(fontSize = J.type.button.fontSize * 1.1f), color = LocalContentColor.current)
    }
}

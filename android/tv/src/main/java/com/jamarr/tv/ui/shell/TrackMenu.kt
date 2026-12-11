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
import com.jamarr.tv.ui.app.TrackMenuTarget
import com.jamarr.tv.ui.components.ArtImage
import com.jamarr.tv.ui.components.FocusSurface
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JShapes

/**
 * The track menu (long OK or the Menu key on any track): a panel on the right over a dimmed screen. Play from here
 * (when the track came from a list), Play next, Add to queue, Go to album, Go to artist. Back closes it. No editing:
 * playlists are changed on the web and phone.
 */
@Composable
fun TrackMenu(target: TrackMenuTarget, actions: Actions) {
    val first = remember { FocusRequester() }
    BackHandler { actions.closeMenu() }
    LaunchedEffect(target) { first.requestFocusWhenReady() }
    val t = target.track
    Box(Modifier.fillMaxSize().background(Color(0x8C05060A))) {
        Column(
            Modifier.align(Alignment.CenterEnd).width(260.dp).fillMaxHeight().background(JColors.Raised)
                .padding(horizontal = 18.dp, vertical = 32.dp).focusGroup(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 11.dp)) {
                val px = with(LocalDensity.current) { 36.dp.roundToPx() }
                ArtImage(t.artSha1, t.album ?: t.title, px, Modifier.size(36.dp).clip(JShapes.Badge))
                Column(Modifier.padding(start = 9.dp)) {
                    Text(t.title, style = J.type.cardTitle.copy(fontSize = J.type.cardTitle.fontSize * 1.1f), color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(t.artist, t.album).joinToString(" · "), style = J.type.meta, color = JColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(0.5.dp).background(JColors.Border))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                var firstSet = false
                fun mod(): Modifier = if (!firstSet) { firstSet = true; Modifier.focusRequester(first) } else Modifier
                if (target.index >= 0 && target.list.isNotEmpty()) {
                    MenuItem("Play from here", JIcons.Play, mod()) { actions.closeMenu(); actions.play(target.list, target.index) }
                } else {
                    MenuItem("Play", JIcons.Play, mod()) { actions.closeMenu(); actions.play(listOf(t)) }
                }
                MenuItem("Play next", JIcons.PlayNext, mod()) { actions.closeMenu(); actions.playNext(listOf(t)) }
                MenuItem("Add to queue", JIcons.AddToQueue, mod()) { actions.closeMenu(); actions.addToQueue(listOf(t)) }
                Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(0.5.dp).background(JColors.Border))
                if (t.album != null || t.releaseMbid != null) {
                    MenuItem("Go to album", JIcons.Disc, mod()) { actions.closeMenu(); actions.openAlbum(t.releaseMbid, t.album.orEmpty(), t.artist) }
                }
                if (t.artist != null) {
                    MenuItem("Go to artist", JIcons.Artists, mod()) { actions.closeMenu(); actions.openArtist(target.artistMbid, t.artist) }
                }
            }
        }
    }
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

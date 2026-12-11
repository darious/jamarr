package com.jamarr.tv.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.presentation.AlbumViewModel
import com.jamarr.tv.presentation.queue
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.app.TrackMenuTarget
import com.jamarr.tv.ui.components.ArtImage
import com.jamarr.tv.ui.components.FocusSurface
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.PillButton
import com.jamarr.tv.ui.components.QualityBadge
import com.jamarr.tv.ui.components.SectionLabel
import com.jamarr.tv.ui.components.TrackRow
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.formatDuration
import com.jamarr.tv.ui.components.formatLength
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens
import com.jamarr.tv.ui.theme.JShapes

/**
 * Album: cover, title, artist (OK opens the artist), meta and Play / Shuffle / Add to queue / favourite on the left;
 * the tracks on the right. OK on a track plays the album from it; long OK opens the track menu.
 */
@Composable
fun AlbumScreen(albumMbid: String?, title: String, artist: String?) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel(key = "album:$albumMbid:$title") { AlbumViewModel(c, albumMbid, title, artist) }
    val state by vm.state.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }

    LoadContent(state, vm::reload) { page ->
        val card = page.card
        val queue = page.tracks.queue()
        Box(Modifier.fillMaxSize()) {
            ArtImage(card.artSha1, card.key, 64, Modifier.fillMaxSize().alpha(0.32f))
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to JColors.Bg.copy(alpha = 0.35f), 0.45f to JColors.Bg.copy(alpha = 0.85f), 1f to JColors.Bg)))
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.padding(start = JDimens.ContentStart, top = 48.dp).width(260.dp)) {
                    val px = with(LocalDensity.current) { 260.dp.roundToPx() }
                    ArtImage(
                        card.artSha1, card.key, px,
                        Modifier.size(260.dp).shadow(24.dp, JShapes.ArtLarge).clip(JShapes.ArtLarge),
                    )
                    Text(card.title, style = J.type.screenTitle, color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
                    if (card.artist != null) {
                        FocusSurface(
                            { actions.openArtist(page.detail?.artists?.firstOrNull()?.mbid, card.artist) },
                            Modifier.padding(top = 2.dp).focusMemory(memory, "artist"), shape = JShapes.Badge,
                            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp),
                        ) { focused ->
                            Text(card.artist, style = J.type.rowTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = if (focused) JColors.OnFocus else JColors.AccentText)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        val total = page.tracks.sumOf { it.durationSeconds ?: 0.0 }
                        Text(
                            listOfNotNull(card.year, "${page.tracks.size} tracks", formatLength(total)).joinToString(" · "),
                            style = J.type.body, color = JColors.Muted,
                        )
                        if (card.hires) QualityBadge("HI-RES")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(top = 14.dp)) {
                        PillButton("Play", JIcons.Play, { actions.play(queue) }, primary = true, modifier = Modifier.focusRequester(first).focusMemory(memory, "play"))
                        PillButton("Shuffle", JIcons.Shuffle, { actions.play(queue, shuffle = true) }, modifier = Modifier.focusMemory(memory, "shuffle"))
                        PillButton(null, JIcons.AddToQueue, { actions.addToQueue(queue) }, contentDescription = "Add to queue", modifier = Modifier.focusMemory(memory, "queue"))
                        if (page.detail?.albumMbid != null) {
                            val fav = page.detail.isFavorite
                            PillButton(
                                null, if (fav) JIcons.Heart else JIcons.HeartOutline, vm::toggleFavourite,
                                contentDescription = if (fav) "Remove from favourites" else "Add to favourites",
                                tint = if (fav) JColors.AccentText else JColors.Text, modifier = Modifier.focusMemory(memory, "fav"),
                            )
                        }
                    }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight().padding(start = 36.dp, end = JDimens.ContentEnd).focusRestorer().testTag("album-tracks"),
                    contentPadding = PaddingValues(top = 48.dp, bottom = 60.dp),
                ) {
                    item("head") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                            SectionLabel("Tracks", Modifier.weight(1f))
                            SectionLabel("Time")
                        }
                    }
                    itemsIndexed(queue, key = { i, t -> "$i:${t.id}" }) { i, t ->
                        TrackRow(
                            (i + 1).toString(), t.title,
                            t.artist?.takeIf { it != card.artist },
                            onClick = { actions.play(queue, i) },
                            playing = player.current?.id == t.id,
                            trailing = listOf(formatDuration(t.durationSeconds)),
                            trailingWidths = listOf(40.dp),
                            onLongClick = { actions.openMenu(TrackMenuTarget(t, queue, i)) },
                            modifier = Modifier.focusMemory(memory, "t:$i"),
                        )
                    }
                    item("foot") {
                        val d = page.detail
                        val foot = listOfNotNull(d?.releaseDate?.let { "Released $it" }, d?.label).joinToString(" · ")
                        if (foot.isNotBlank()) Text(foot, style = J.type.meta, color = JColors.Subtle, modifier = Modifier.padding(start = 10.dp, top = 12.dp))
                    }
                }
            }
        }
        RestoreFocus(memory, first, page.tracks.size)
    }
}

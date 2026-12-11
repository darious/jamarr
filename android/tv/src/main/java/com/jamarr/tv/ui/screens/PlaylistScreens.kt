package com.jamarr.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.nav.Route
import com.jamarr.tv.presentation.Load
import com.jamarr.tv.presentation.PlaylistSort
import com.jamarr.tv.presentation.PlaylistViewModel
import com.jamarr.tv.presentation.PlaylistsViewModel
import com.jamarr.tv.presentation.queue
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.app.TrackMenuTarget
import com.jamarr.tv.ui.components.ArtImage
import com.jamarr.tv.ui.components.Chip
import com.jamarr.tv.ui.components.Collage
import com.jamarr.tv.ui.components.EmptyNote
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.PillButton
import com.jamarr.tv.ui.components.PlaylistTile
import com.jamarr.tv.ui.components.SectionLabel
import com.jamarr.tv.ui.components.TrackRow
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.formatDuration
import com.jamarr.tv.ui.components.formatLength
import com.jamarr.tv.ui.components.rememberEdgeSpec
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens
import com.jamarr.tv.ui.theme.JShapes

/** "updated today" / "updated 3 days ago" from an ISO timestamp. */
internal fun updatedAgo(iso: String?): String? {
    val day = iso?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() } ?: return null
    val days = java.time.temporal.ChronoUnit.DAYS.between(day, java.time.LocalDate.now())
    return when {
        days <= 0 -> "updated today"
        days == 1L -> "updated yesterday"
        days < 7 -> "updated $days days ago"
        days < 14 -> "updated last week"
        days < 60 -> "updated ${days / 7} weeks ago"
        days < 365 -> "updated ${days / 30} months ago"
        else -> "updated ${days / 365} years ago"
    }
}

/** Playlists: the web's collage covers, recently updated first or by name. Playlists are edited on the web and phone. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlaylistsScreen() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel { PlaylistsViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }
    val page = (state as? Load.Ready)?.value
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Playlists", sub = page?.let { "${it.playlists.size} playlists" }) {
            PlaylistSort.entries.forEach { s -> Chip(s.label, page?.sort == s, { vm.sortBy(s) }) }
        }
        LoadContent(state, vm::reload) { p ->
            if (p.playlists.isEmpty()) { EmptyNote("No playlists yet. Make them on the web or phone."); return@LoadContent }
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(24.dp, 60.dp)) {
                LazyVerticalGrid(
                    GridCells.Fixed(6),
                    Modifier.fillMaxSize().padding(top = 12.dp).focusRestorer(),
                    contentPadding = PaddingValues(start = JDimens.ContentStart, end = JDimens.ContentEnd, top = 4.dp, bottom = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    horizontalArrangement = Arrangement.spacedBy(JDimens.CardGap),
                ) {
                    itemsIndexed(p.playlists, key = { _, pl -> pl.id }) { i, pl ->
                        PlaylistTile(
                            pl.name, listOfNotNull("${pl.trackCount} tracks", updatedAgo(pl.updatedAt)).joinToString(" · "),
                            pl.thumbnails, "pl:${pl.id}",
                            onClick = { actions.navigator.push(Route.Playlist(pl.id, pl.name)) },
                            onPlay = { actions.playlist(pl.id, pl.name) },
                            focusModifier = Modifier.focusMemory(memory, "pl:${pl.id}").then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                        )
                    }
                }
            }
            RestoreFocus(memory, first, p.sort)
        }
    }
}

/** One playlist: collage and Play / Shuffle / Add to queue on the left, its tracks on the right. */
@Composable
fun PlaylistScreen(id: Long) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel(key = "playlist:$id") { PlaylistViewModel(c, id) }
    val state by vm.state.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }
    LoadContent(state, vm::reload) { pl ->
        val queue = pl.queue()
        val thumbs = pl.tracks.mapNotNull { it.artSha1 }.distinct().take(4)
        Box(Modifier.fillMaxSize()) {
            ArtImage(thumbs.firstOrNull(), "pl:$id", 64, Modifier.fillMaxSize().alpha(0.22f))
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to JColors.Bg.copy(alpha = 0.35f), 0.4f to JColors.Bg.copy(alpha = 0.85f), 1f to JColors.Bg)))
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.padding(start = JDimens.ContentStart, top = 48.dp).width(240.dp)) {
                    Box(Modifier.size(240.dp).shadow(24.dp, JShapes.ArtLarge).clip(JShapes.ArtLarge)) { Collage(thumbs, "pl:$id", 240.dp) }
                    Text("PLAYLIST", style = J.type.label, color = JColors.AccentText, modifier = Modifier.padding(top = 13.dp))
                    Text(pl.name, style = J.type.screenTitle, color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                    if (!pl.description.isNullOrBlank()) {
                        Text(pl.description!!, style = J.type.body, color = JColors.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                    }
                    Text(
                        listOfNotNull("${pl.trackCount} tracks", formatLength(pl.totalDuration), updatedAgo(pl.updatedAt)).joinToString(" · "),
                        style = J.type.meta, color = JColors.Subtle, modifier = Modifier.padding(top = 3.dp),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(top = 13.dp)) {
                        PillButton("Play", JIcons.Play, { actions.play(queue) }, primary = true, modifier = Modifier.focusRequester(first).focusMemory(memory, "play"))
                        PillButton("Shuffle", JIcons.Shuffle, { actions.play(queue, shuffle = true) }, modifier = Modifier.focusMemory(memory, "shuffle"))
                        PillButton(null, JIcons.AddToQueue, { actions.addToQueue(queue) }, contentDescription = "Add to queue", modifier = Modifier.focusMemory(memory, "queue"))
                    }
                }
                LazyColumn(
                    Modifier.weight(1f).fillMaxHeight().padding(start = 32.dp, end = JDimens.ContentEnd).focusRestorer(),
                    contentPadding = PaddingValues(top = 48.dp, bottom = 60.dp),
                ) {
                    item("head") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel("Track", Modifier.weight(1f))
                            SectionLabel("Time")
                        }
                    }
                    itemsIndexed(queue, key = { i, t -> "$i:${t.id}" }) { i, t ->
                        TrackRow(
                            (i + 1).toString(), t.title, listOfNotNull(t.artist, t.album).joinToString(" · "),
                            onClick = { actions.play(queue, i) },
                            artSha1 = t.artSha1, artKey = t.album ?: t.title,
                            playing = player.current?.id == t.id,
                            trailing = listOf(formatDuration(t.durationSeconds)), trailingWidths = listOf(40.dp),
                            onLongClick = { actions.openMenu(TrackMenuTarget(t, queue, i)) },
                            modifier = Modifier.focusMemory(memory, "t:$i"),
                        )
                    }
                }
            }
        }
        RestoreFocus(memory, first, pl.id)
    }
}

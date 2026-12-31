package com.jamarr.tv.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.input.key.onPreviewKeyEvent
import com.jamarr.tv.ui.components.code
import com.jamarr.tv.ui.components.isDown
import com.jamarr.tv.ui.shell.LocalShellFocus
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.jamarr.android.data.SearchResponse
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.player.toQueueTrack
import com.jamarr.tv.presentation.Load
import com.jamarr.tv.presentation.SearchFilter
import com.jamarr.tv.presentation.SearchViewModel
import com.jamarr.tv.ui.app.Actions
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.app.TrackMenuTarget
import com.jamarr.tv.ui.components.AlbumTile
import com.jamarr.tv.ui.components.ArtistTile
import com.jamarr.tv.ui.components.CardRow
import com.jamarr.tv.ui.components.Chip
import com.jamarr.tv.ui.components.EmptyNote
import com.jamarr.tv.ui.components.ErrorNote
import com.jamarr.tv.ui.components.FocusSurface
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.RoundButton
import com.jamarr.tv.ui.components.SectionLabel
import com.jamarr.tv.ui.components.TrackRow
import com.jamarr.tv.ui.components.TvTextField
import com.jamarr.tv.ui.components.formatDuration
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue

/**
 * Search: the field (focus never raises the keyboard; OK does, and so does a `jamarr://search` link), the remote's mic, filter chips, recent searches on
 * the left and results on the right: tracks, albums and artists. Results come as you type, after a short pause.
 */
@Composable
fun SearchScreen() {
    val c = LocalContainer.current
    val vm = viewModel { SearchViewModel(c) }
    val ui by vm.state.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val field = remember { FocusRequester() }
    val voice = rememberVoiceSearch()
    // jamarr://search (Orbit's remote) opens this screen typing: the field takes the request and opens the keyboard.
    val navigator = LocalActions.current.navigator
    val typingAsked by navigator.typingRequested.collectAsStateWithLifecycle()
    val askedAtStart = remember { navigator.typingRequested.value }
    var typeTrigger by remember { mutableIntStateOf(0) }
    LaunchedEffect(typingAsked) { if (typingAsked && navigator.consumeTyping()) typeTrigger++ }
    LaunchedEffect(Unit) { if (!askedAtStart) field.requestFocusWhenReady() }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(start = JDimens.ContentStart, top = JDimens.ContentTop),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val shell = LocalShellFocus.current
            TvTextField(
                ui.query, { vm.setQuery(it) }, "Artists, albums, tracks",
                // Left from the field goes to the strip (focus search would land on Recent, below it).
                Modifier.width(550.dp).onPreviewKeyEvent { e ->
                    if (e.code != android.view.KeyEvent.KEYCODE_DPAD_LEFT || shell == null) return@onPreviewKeyEvent false
                    if (e.isDown) shell.strip.focus()
                    true
                },
                label = "Search your library", height = 36.dp, leadingIcon = JIcons.Search, imeAction = ImeAction.Search,
                requester = field, testTag = "search", editTrigger = typeTrigger, onDone = { vm.setQuery(it, immediate = true, remember = true) },
            )
            if (voice != null) {
                RoundButton(JIcons.Mic, "Voice search", { voice { text -> vm.setQuery(text, immediate = true, remember = true) } }, size = 36.dp, iconSize = 15.dp, idleColor = JColors.Accent)
            }
        }
        Row(Modifier.padding(start = JDimens.ContentStart, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SearchFilter.entries.forEach { f -> Chip(f.label, ui.filter == f, { vm.setFilter(f) }) }
        }
        Row(Modifier.fillMaxSize().padding(top = 16.dp)) {
            Column(Modifier.width(170.dp).padding(start = JDimens.ContentStart - 8.dp)) {
                if (recent.isNotEmpty()) {
                    SectionLabel("Recent", Modifier.padding(start = 8.dp, bottom = 5.dp))
                    recent.forEach { q ->
                        FocusSurface({ vm.setQuery(q, immediate = true, remember = true) }, Modifier.fillMaxWidth().height(26.dp), contentPadding = PaddingValues(horizontal = 8.dp)) { focused ->
                            androidx.tv.material3.Icon(JIcons.Clock, null, Modifier.width(10.dp), tint = if (focused) JColors.OnFocus else JColors.Subtle)
                            Box(Modifier.width(7.dp))
                            Text(q, style = J.type.body, color = if (focused) JColors.OnFocus else JColors.Muted, maxLines = 1)
                        }
                    }
                }
                if (voice != null) {
                    Text(
                        "Or hold the mic button on the remote.", style = J.type.meta, color = JColors.Subtle,
                        modifier = Modifier.padding(start = 8.dp, top = 14.dp),
                    )
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (val r = ui.results) {
                    null -> EmptyNote("Type to search your library.")
                    Load.Loading -> EmptyNote("Searching…")
                    is Load.Failed -> ErrorNote(r.message, { vm.setQuery(ui.query, immediate = true) })
                    is Load.Ready -> Results(r.value, ui.filter, vm::remember)
                }
            }
        }
    }
}

@Composable
private fun Results(r: SearchResponse, filter: SearchFilter, onPicked: () -> Unit) {
    val actions = LocalActions.current
    val tracks = r.tracks.map { it.toQueueTrack() }
    if (r.artists.isEmpty() && r.albums.isEmpty() && tracks.isEmpty()) { EmptyNote("Nothing found."); return }
    LazyColumn(Modifier.fillMaxSize().focusRestorer(), contentPadding = PaddingValues(end = JDimens.ContentEnd, bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if ((filter == SearchFilter.All || filter == SearchFilter.Tracks) && tracks.isNotEmpty()) {
            item("tracks-label") { SectionLabel("Tracks", Modifier.padding(start = 26.dp)) }
            val shown = if (filter == SearchFilter.All) tracks.take(6) else tracks
            item("tracks") {
                Column(Modifier.padding(start = 16.dp)) {
                    shown.forEachIndexed { i, t ->
                        TrackRow(
                            null, t.title, listOfNotNull(t.artist, t.album).joinToString(" · "),
                            onClick = { onPicked(); actions.play(tracks, tracks.indexOf(t)) },
                            artSha1 = t.artSha1, artKey = t.album ?: t.title,
                            trailing = listOf(formatDuration(t.durationSeconds)), trailingWidths = listOf(40.dp),
                            onLongClick = { actions.openMenu(TrackMenuTarget(t, tracks, i)) },
                        )
                    }
                }
            }
        }
        if ((filter == SearchFilter.All || filter == SearchFilter.Albums) && r.albums.isNotEmpty()) {
            item("albums") {
                CardRow("Albums", Modifier.padding(start = 2.dp)) {
                    items(r.albums, key = { it.mbid ?: "${it.artist}/${it.title}" }) { a ->
                        AlbumTile(
                            a.title, a.artist, a.artSha1, a.mbid ?: a.title,
                            onClick = { onPicked(); actions.openAlbum(a.mbid, a.title, a.artist) },
                            size = 100.dp,
                            onLongClick = { actions.albumMenu(a.mbid, a.title, a.artist, a.artSha1) },
                            onPlay = { actions.album(a.mbid, a.title, a.artist, Actions.How.Play) },
                        )
                    }
                }
            }
        }
        if ((filter == SearchFilter.All || filter == SearchFilter.Artists) && r.artists.isNotEmpty()) {
            item("artists") {
                CardRow("Artists", Modifier.padding(start = 2.dp)) {
                    items(r.artists, key = { it.mbid ?: it.name }) { a ->
                        ArtistTile(
                            a.name, null, a.artSha1, a.mbid ?: a.name, onClick = { onPicked(); actions.openArtist(a.mbid, a.name) }, size = 80.dp,
                            onLongClick = { actions.artistMenu(a.mbid, a.name, a.artSha1) },
                            onPlay = { actions.artist(a.mbid, a.name, Actions.How.Play) },
                        )
                    }
                }
            }
        }
    }
}

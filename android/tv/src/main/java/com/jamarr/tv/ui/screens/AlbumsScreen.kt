package com.jamarr.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.presentation.AlbumCard
import com.jamarr.tv.presentation.AlbumsViewModel
import com.jamarr.tv.ui.app.Actions
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.components.AlbumTile
import com.jamarr.tv.ui.components.EmptyNote
import com.jamarr.tv.ui.components.FocusMemory
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.rememberEdgeSpec
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.theme.JDimens

/** Albums: a 6-wide grid of the most recently added. */
@Composable
fun AlbumsScreen() {
    val c = LocalContainer.current
    val vm = viewModel { AlbumsViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Albums", sub = "Recently added, newest first")
        LoadContent(state, vm::reload) { albums ->
            AlbumGrid(albums, memory, first, Modifier.padding(top = 12.dp))
            RestoreFocus(memory, first, albums.size)
        }
    }
}

/** A 6-wide grid of album cards (Albums, Favourites). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AlbumGrid(albums: List<AlbumCard>, memory: FocusMemory, first: FocusRequester, modifier: Modifier = Modifier, emptyText: String = "No albums.") {
    val actions = LocalActions.current
    if (albums.isEmpty()) { EmptyNote(emptyText, modifier); return }
    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(24.dp, 60.dp)) {
        LazyVerticalGrid(
            GridCells.Fixed(6),
            modifier.fillMaxSize().focusRestorer(),
            contentPadding = PaddingValues(start = JDimens.ContentStart, end = JDimens.ContentEnd, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalArrangement = Arrangement.spacedBy(JDimens.CardGap),
        ) {
            itemsIndexed(albums, key = { _, a -> a.key }) { i, a ->
                AlbumTile(
                    a.title, listOfNotNull(a.artist, a.year).joinToString(" · "), a.artSha1, a.key,
                    onClick = { actions.openAlbum(a.albumMbid, a.title, a.artist) },
                    badge = if (a.hires) "HI-RES" else null,
                    onLongClick = { actions.albumMenu(a.albumMbid, a.title, a.artist, a.artSha1) },
                    onPlay = { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Play) },
                    focusModifier = Modifier.focusMemory(memory, a.key).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                )
            }
        }
    }
}

package com.jamarr.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusGroup
import com.jamarr.tv.ui.components.tryFocus
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.presentation.ArtistsViewModel
import com.jamarr.tv.presentation.Load
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.components.ArtistTile
import com.jamarr.tv.ui.components.Chip
import com.jamarr.tv.ui.components.EmptyNote
import com.jamarr.tv.ui.components.FocusSurface
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.rememberEdgeSpec
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens
import com.jamarr.tv.ui.theme.JShapes

/** Artists: a 6-wide grid of round pictures for one letter, a letter rail on the right, or the favourites. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ArtistsScreen() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel { ArtistsViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }

    Column(Modifier.fillMaxSize()) {
        val page = (state as? Load.Ready)?.value
        ScreenHeader(
            "Artists",
            sub = page?.let { p -> if (p.favouritesOnly) "${p.artists.size} favourite artists" else "${p.artists.size} artists under ${p.letter}" },
        ) {
            Chip("A–Z", selected = page?.favouritesOnly == false, onClick = { vm.showFavourites(false) })
            Chip("Favourites", selected = page?.favouritesOnly == true, onClick = { vm.showFavourites(true) })
        }
        LoadContent(state, vm::reload) { p ->
            Row(Modifier.fillMaxSize().padding(top = 14.dp)) {
                if (p.artists.isEmpty()) {
                    Box(Modifier.weight(1f)) { EmptyNote(if (p.favouritesOnly) "No favourite artists yet. Use the heart on an artist's page." else "No artists here.") }
                } else {
                    CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(20.dp, 40.dp)) {
                        LazyVerticalGrid(
                            GridCells.Fixed(6),
                            Modifier.weight(1f).fillMaxHeight().focusRestorer().testTag("artists-grid"),
                            contentPadding = PaddingValues(start = JDimens.ContentStart - 10.dp, end = 8.dp, top = 6.dp, bottom = 40.dp),
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            itemsIndexed(p.artists, key = { _, a -> a.mbid ?: a.name }) { i, a ->
                                val sub = when {
                                    a.primaryAlbumCount > 0 -> if (a.primaryAlbumCount == 1) "1 album" else "${a.primaryAlbumCount} albums"
                                    a.appearsOnAlbumCount > 0 -> "Appears on ${a.appearsOnAlbumCount}"
                                    else -> null
                                }
                                ArtistTile(
                                    a.name, sub, a.artSha1, a.mbid ?: a.name,
                                    onClick = { actions.openArtist(a.mbid, a.name) },
                                    onLongClick = { actions.artistMenu(a.mbid, a.name, a.artSha1) },
                                    onPlay = { actions.artist(a.mbid, a.name, com.jamarr.tv.ui.app.Actions.How.Play) },
                                    focusModifier = Modifier.focusMemory(memory, a.mbid ?: a.name).then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                                )
                            }
                        }
                    }
                }
                if (!p.favouritesOnly) LetterRail(p.letters, p.letter, vm::pickLetter)
            }
            RestoreFocus(memory, first, p.letter to p.favouritesOnly)
        }
    }
}

/** The A–Z rail: OK on a letter shows its artists. */
@Composable
private fun LetterRail(letters: List<String>, selected: String?, onPick: (String) -> Unit) {
    // Coming into the rail from the grid lands on the chosen letter, not whichever is level with the card.
    val chosen = remember { FocusRequester() }
    LazyColumn(
        Modifier.width(36.dp).fillMaxHeight().padding(end = 14.dp)
            .focusProperties { onEnter = { chosen.tryFocus() } }
            .focusGroup(),
        horizontalAlignment = Alignment.CenterHorizontally,
        contentPadding = PaddingValues(bottom = 30.dp),
    ) {
        items(letters) { l ->
            val isSelected = l == selected
            FocusSurface(
                { onPick(l) }, Modifier.size(20.dp, 17.dp).then(if (isSelected) Modifier.focusRequester(chosen) else Modifier),
                shape = JShapes.Pill, selected = isSelected,
                selectedColor = JColors.Accent,
            ) { focused ->
                Text(
                    l, style = J.type.badge.copy(fontSize = J.type.meta.fontSize), textAlign = TextAlign.Center,
                    color = when {
                        focused -> JColors.OnFocus
                        isSelected -> JColors.Text
                        else -> JColors.Subtle
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

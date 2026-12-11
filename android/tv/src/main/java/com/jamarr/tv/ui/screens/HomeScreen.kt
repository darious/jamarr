package com.jamarr.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.presentation.AlbumCard
import com.jamarr.tv.presentation.ArtistCard
import com.jamarr.tv.presentation.HomeViewModel
import com.jamarr.tv.presentation.Load
import com.jamarr.tv.ui.app.Actions
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.components.AlbumTile
import com.jamarr.tv.ui.components.ArtImage
import com.jamarr.tv.ui.components.ArtistTile
import com.jamarr.tv.ui.components.CardRow
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.PillButton
import com.jamarr.tv.ui.components.QualityBadge
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.formatLength
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.components.rememberPinnedRowSpec
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens

private sealed interface Hero {
    data class Album(val card: AlbumCard, val label: String) : Hero
    data class Artist(val card: ArtistCard, val label: String) : Hero
}

/**
 * Home: the focused card fills the top right (hero) with its title, artist and Play / Shuffle; below it, a vertical
 * page of sideways rows (Recently added, Jump back in, New releases, artists). The focused row's title stays at a
 * fixed height; Up from the first row reaches the hero's buttons.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel { HomeViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    var hero by remember { mutableStateOf<Hero?>(null) }
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }

    LoadContent(state, vm::reload) { rows ->
        if (hero == null) {
            rows.firstOrNull()?.let { r ->
                hero = r.albums.firstOrNull()?.let { Hero.Album(it, r.title) } ?: r.artists.firstOrNull()?.let { Hero.Artist(it, r.title) }
            }
        }
        Box(Modifier.fillMaxSize()) {
            HeroBackdrop(hero)
            HeroText(hero, actions, Modifier.padding(start = JDimens.ContentStart, top = 42.dp).width(390.dp))
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberPinnedRowSpec(25.dp)) {
                LazyColumn(
                    Modifier.fillMaxSize().padding(top = 210.dp),
                    contentPadding = PaddingValues(bottom = 60.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(rows, key = { _, r -> r.title }) { r, row ->
                        CardRow(row.title) {
                            if (row.albums.isNotEmpty()) {
                                itemsIndexed(row.albums, key = { _, a -> a.key }) { i, a ->
                                    val k = "a:${row.title}:${a.key}"
                                    AlbumTile(
                                        a.title, a.artist, a.artSha1, a.key,
                                        onClick = { actions.openAlbum(a.albumMbid, a.title, a.artist) },
                                        badge = if (a.hires) "HI-RES" else null,
                                        onFocus = { hero = Hero.Album(a, row.title) },
                                        onLongClick = { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Queue) },
                                        focusModifier = Modifier.focusMemory(memory, k).then(if (r == 0 && i == 0) Modifier.focusRequester(first) else Modifier),
                                    )
                                }
                            } else {
                                items(row.artists, key = { it.key }) { a ->
                                    ArtistTile(
                                        a.name, null, a.artSha1, a.key,
                                        onClick = { actions.openArtist(a.mbid, a.name) },
                                        size = 110.dp,
                                        onFocus = { hero = Hero.Artist(a, row.title) },
                                        focusModifier = Modifier.focusMemory(memory, "r:${row.title}:${a.key}")
                                            .then(if (r == 0 && rows[0].albums.isEmpty() && a == row.artists.first()) Modifier.focusRequester(first) else Modifier),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        RestoreFocus(memory, first, rows)
    }
}

/** The focused card's picture, top right, faded into the background on the left and bottom. */
@Composable
private fun HeroBackdrop(hero: Hero?) {
    val (sha, key) = when (hero) {
        is Hero.Album -> hero.card.artSha1 to hero.card.key
        is Hero.Artist -> hero.card.artSha1 to hero.card.key
        null -> return
    }
    val px = with(LocalDensity.current) { 590.dp.roundToPx() }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
        Box(Modifier.size(590.dp, 320.dp)) {
            ArtImage(sha, key, px, Modifier.fillMaxSize(), crossfadeMs = 250)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to JColors.Bg, 0.35f to JColors.Bg.copy(alpha = 0.7f), 0.75f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to JColors.Bg)))
        }
    }
}

@Composable
private fun HeroText(hero: Hero?, actions: Actions, modifier: Modifier) {
    when (hero) {
        is Hero.Album -> Column(modifier) {
            val a = hero.card
            Text("${hero.label} · album".uppercase(), style = J.type.label, color = JColors.AccentText)
            Text(a.title, style = J.type.hero, color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            Text(a.artist.orEmpty(), style = J.type.rowTitle.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), color = JColors.Text.copy(alpha = 0.88f), modifier = Modifier.padding(top = 3.dp), maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.padding(top = 8.dp)) {
                val meta = listOfNotNull(a.year, a.trackCount?.let { "$it tracks" }, a.durationSeconds?.takeIf { it > 0 }?.let(::formatLength)).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, style = J.type.body, color = JColors.Muted)
                if (a.hires) QualityBadge("HI-RES")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 15.dp)) {
                PillButton("Play", JIcons.Play, { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Play) }, primary = true)
                PillButton("Shuffle", JIcons.Shuffle, { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Shuffle) })
            }
        }
        is Hero.Artist -> Column(modifier) {
            Text("${hero.label} · artist".uppercase(), style = J.type.label, color = JColors.AccentText)
            Text(hero.card.name, style = J.type.hero, color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
        null -> Unit
    }
}

package com.jamarr.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.activity.compose.ReportDrawn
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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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
import com.jamarr.tv.ui.components.prefetchArt
import com.jamarr.tv.LocalArt
import coil3.compose.LocalPlatformContext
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
import com.jamarr.tv.ui.components.QualityBadge
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.formatLength
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.components.rememberPinnedRowSpec
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens

/** How long focus rests on a card before the hero follows it. */
private const val HERO_REST_MS = 200L

/** Cards past the focused one whose pictures a row loads ahead. */
private const val PREFETCH_AHEAD = 6

private sealed interface Hero {
    data class Album(val card: AlbumCard, val label: String) : Hero
    data class Artist(val card: ArtistCard, val label: String) : Hero
}

/**
 * Home: the focused card fills the top right (hero) with its title, artist and details; below it, a vertical page
 * of sideways rows (Recently added, Jump back in, New releases, artists). The focused row's title stays at a fixed
 * height. The hero only shows the card: OK opens it, the remote's Play key plays it, hold OK for its menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel { HomeViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    // The hero is read only inside HeroBackdrop/HeroText, so a focus move doesn't recompose the page, and it follows
    // focus only once it rests on a card (fast Right presses don't load a large picture each).
    val hero = remember { mutableStateOf<Hero?>(null) }
    val focused = remember { MutableStateFlow<Hero?>(null) }
    LaunchedEffect(Unit) {
        focused.collectLatest { h ->
            if (h == null) return@collectLatest
            if (hero.value != null) delay(HERO_REST_MS)
            hero.value = h
        }
    }
    val memory = rememberFocusMemory()
    val context = LocalPlatformContext.current
    val art = LocalArt.current
    val cardPx = with(LocalDensity.current) { JDimens.Card.roundToPx() }
    val first = remember { FocusRequester() }

    LoadContent(state, vm::reload) { rows ->
        if (hero.value == null) {
            rows.firstOrNull()?.let { r ->
                hero.value = r.albums.firstOrNull()?.let { Hero.Album(it, r.title) } ?: r.artists.firstOrNull()?.let { Hero.Artist(it, r.title) }
            }
        }
        // Startup timing (am start's "Fully drawn"): Home with its rows.
        ReportDrawn()
        Box(Modifier.fillMaxSize().testTag("home")) {
            HeroBackdrop(hero)
            HeroText(hero, Modifier.padding(start = JDimens.ContentStart, top = 42.dp).width(390.dp))
            CompositionLocalProvider(LocalBringIntoViewSpec provides rememberPinnedRowSpec(25.dp)) {
                LazyColumn(
                    Modifier.fillMaxSize().padding(top = 210.dp),
                    contentPadding = PaddingValues(bottom = 60.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(rows, key = { _, r -> r.title }) { r, row ->
                        val prefetched = remember(row) { HashSet<String>() }
                        CardRow(row.title) {
                            if (row.albums.isNotEmpty()) {
                                itemsIndexed(row.albums, key = { _, a -> a.key }) { i, a ->
                                    val k = "a:${row.title}:${a.key}"
                                    AlbumTile(
                                        a.title, a.artist, a.artSha1, a.key,
                                        onClick = { actions.openAlbum(a.albumMbid, a.title, a.artist) },
                                        badge = if (a.hires) "HI-RES" else null,
                                        onFocus = {
                                            focused.value = Hero.Album(a, row.title)
                                            prefetchArt(context, art, row.albums.drop(i + 1).take(PREFETCH_AHEAD).map { it.artSha1 }, cardPx, prefetched)
                                        },
                                        onLongClick = { actions.albumMenu(a.albumMbid, a.title, a.artist, a.artSha1) },
                                        onPlay = { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Play) },
                                        focusModifier = Modifier.focusMemory(memory, k).then(if (r == 0 && i == 0) Modifier.focusRequester(first) else Modifier),
                                    )
                                }
                            } else {
                                items(row.artists, key = { it.key }) { a ->
                                    ArtistTile(
                                        a.name, null, a.artSha1, a.key,
                                        onClick = { actions.openArtist(a.mbid, a.name) },
                                        size = 110.dp,
                                        onFocus = { focused.value = Hero.Artist(a, row.title) },
                                        onLongClick = { actions.artistMenu(a.mbid, a.name, a.artSha1) },
                                        onPlay = { actions.artist(a.mbid, a.name, Actions.How.Play) },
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
private fun HeroBackdrop(state: State<Hero?>) {
    val (sha, key) = when (val hero = state.value) {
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
private fun HeroText(state: State<Hero?>, modifier: Modifier) {
    when (val hero = state.value) {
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
        }
        is Hero.Artist -> Column(modifier) {
            Text("${hero.label} · artist".uppercase(), style = J.type.label, color = JColors.AccentText)
            Text(hero.card.name, style = J.type.hero, color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        }
        null -> Unit
    }
}

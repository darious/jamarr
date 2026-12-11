package com.jamarr.tv.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import com.jamarr.android.data.TopTrackList
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.player.toQueueTrack
import com.jamarr.tv.presentation.ArtistPage
import com.jamarr.tv.presentation.ArtistViewModel
import com.jamarr.tv.presentation.ReleaseTab
import com.jamarr.tv.ui.app.Actions
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.app.TrackMenuTarget
import com.jamarr.tv.ui.components.AlbumTile
import com.jamarr.tv.ui.components.ArtImage
import com.jamarr.tv.ui.components.ArtistTile
import com.jamarr.tv.ui.components.CardRow
import com.jamarr.tv.ui.components.EmptyNote
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.PillButton
import com.jamarr.tv.ui.components.Tab
import com.jamarr.tv.ui.components.TrackRow
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.formatDuration
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens

private val TrackListCaption = mapOf(
    TopTrackList.MostScrobbled to "Ranked by ListenBrainz listens. Dimmed tracks aren't in your library and are skipped.",
    TopTrackList.MostListened to "Your own plays of this artist, most played first.",
    TopTrackList.Singles to "The artist's singles you have, oldest first.",
)

/** 22 422 930 → "22.4M", 13 986 → "14.0k": ListenBrainz listen counts in a narrow column. */
internal fun compactCount(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000 -> "%.0fk".format(n / 1_000.0)
    n >= 1_000 -> "%.1fk".format(n / 1_000.0)
    else -> n.toString()
}

/** How many tracks show before "Show all". */
private const val TRACKS_SHOWN = 10

/**
 * Artist: picture top right, name + favourite heart, meta and bio; the web's three track tabs (Most Scrobbled,
 * Most Listened, Singles) with Play all / Shuffle / Add all to queue for the chosen tab; then the release tabs.
 * OK on a track plays the tab's playable tracks from there.
 */
@Composable
fun ArtistScreen(mbid: String?, name: String) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel(key = "artist:$mbid:$name") { ArtistViewModel(c, mbid, name) }
    val state by vm.state.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }
    var list by rememberSaveable { mutableStateOf(TopTrackList.MostScrobbled) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var releaseTab by rememberSaveable { mutableStateOf<ReleaseTab?>(null) }

    LoadContent(state, vm::reload) { page ->
        val d = page.detail
        val lists = TopTrackList.entries.filter { page.tracks(it).isNotEmpty() }
        if (list !in lists && lists.isNotEmpty()) list = lists.first()
        val releaseTabs = page.releases.keys.toList() + if (d.similarArtists.isNotEmpty()) listOf(ReleaseTab.Similar) else emptyList()
        val tab = releaseTab?.takeIf { it in releaseTabs } ?: releaseTabs.firstOrNull()
        Box(Modifier.fillMaxSize()) {
            Backdrop(d.artSha1, d.mbid ?: d.name)
            LazyColumn(Modifier.fillMaxSize().testTag("artist"), contentPadding = PaddingValues(bottom = 50.dp)) {
                item("head") { Header(page, vm::toggleFavourite, Modifier.focusRequester(first).focusMemory(memory, "fav")) }
                if (lists.isNotEmpty()) {
                    item("tracks") {
                        val entries = page.tracks(list)
                        val playable = page.playable(list).map { it.toQueueTrack() }
                        Column(Modifier.padding(top = 18.dp)) {
                            Row(
                                Modifier.padding(horizontal = JDimens.ContentStart).fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                lists.forEach { l ->
                                    Tab(l.label, l == list, { list = l; showAll = false }, count = page.tracks(l).size, modifier = Modifier.focusMemory(memory, "tab:${l.name}"))
                                }
                                Box(Modifier.weight(1f))
                                val none = { actions.say("None of these tracks are in your library") }
                                PillButton("Play all", JIcons.Play, { if (playable.isEmpty()) none() else actions.play(playable) }, primary = true)
                                PillButton("Shuffle", JIcons.Shuffle, { if (playable.isEmpty()) none() else actions.play(playable, shuffle = true) })
                                PillButton("Add all to queue", JIcons.AddToQueue, { if (playable.isEmpty()) none() else actions.addToQueue(playable) })
                            }
                            Text(
                                TrackListCaption.getValue(list), style = J.type.meta, color = JColors.Subtle,
                                modifier = Modifier.padding(start = JDimens.ContentStart, top = 6.dp, bottom = 4.dp),
                            )
                            val shown = if (showAll) entries else entries.take(TRACKS_SHOWN)
                            TwoColumns(shown.withIndex().toList(), Modifier.padding(horizontal = JDimens.ContentStart - 8.dp)) { (i, e) ->
                                val track = e.localTrackId?.let { id -> playable.firstOrNull { it.id == id } }
                                val trailing = when (list) {
                                    TopTrackList.MostScrobbled -> e.popularity?.let(::compactCount)
                                    TopTrackList.MostListened -> e.plays?.let { "$it plays" }
                                    TopTrackList.Singles -> e.date?.take(4)
                                }
                                TrackRow(
                                    (i + 1).toString(), e.displayTitle,
                                    listOfNotNull(e.album, e.date?.take(4)).joinToString(" · "),
                                    onClick = { if (track != null) actions.play(playable, playable.indexOf(track)) },
                                    artSha1 = e.artSha1, artKey = e.album ?: e.displayTitle,
                                    playing = track != null && player.current?.id == track.id,
                                    dim = track == null,
                                    trailing = listOf(trailing.orEmpty(), if (track == null) "Not in library" else formatDuration(e.durationSeconds)),
                                    trailingWidths = listOf(40.dp, 72.dp),
                                    onLongClick = track?.let { t -> { actions.openMenu(TrackMenuTarget(t, playable, playable.indexOf(t), d.mbid)) } },
                                    modifier = Modifier.focusMemory(memory, "t:${list.name}:$i"),
                                )
                            }
                            if (entries.size > TRACKS_SHOWN) {
                                Box(Modifier.padding(start = JDimens.ContentStart, top = 6.dp)) {
                                    PillButton(if (showAll) "Show fewer" else "Show all ${entries.size}", null, { showAll = !showAll })
                                }
                            }
                        }
                    }
                }
                if (tab != null) {
                    item("release-tabs") {
                        Row(
                            Modifier.padding(start = JDimens.ContentStart, top = 22.dp, bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            releaseTabs.forEach { t ->
                                Tab(t.label, t == tab, { releaseTab = t }, count = page.releases[t]?.size, modifier = Modifier.focusMemory(memory, "rt:${t.name}"))
                            }
                        }
                    }
                    item("releases") {
                        if (tab == ReleaseTab.Similar) {
                            CardRow(null) {
                                items(d.similarArtists, key = { it.mbid ?: it.name }) { s ->
                                    ArtistTile(
                                        s.name, if (s.inLibrary) null else "Not in library", s.artSha1, s.mbid ?: s.name,
                                        onClick = { if (s.inLibrary) actions.openArtist(s.mbid, s.name) },
                                        onLongClick = if (s.inLibrary) { { actions.artistMenu(s.mbid, s.name, s.artSha1) } } else null,
                                        onPlay = if (s.inLibrary) { { actions.artist(s.mbid, s.name, Actions.How.Play) } } else null,
                                        focusModifier = Modifier.focusMemory(memory, "s:${s.mbid ?: s.name}"),
                                    )
                                }
                            }
                        } else {
                            val albums = page.releases[tab].orEmpty()
                            if (albums.isEmpty()) EmptyNote("Nothing here.")
                            CardRow(null) {
                                items(albums, key = { it.key }) { a ->
                                    AlbumTile(
                                        a.title, a.year, a.artSha1, a.key,
                                        onClick = { actions.openAlbum(a.albumMbid, a.title, a.artist) },
                                        onLongClick = { actions.albumMenu(a.albumMbid, a.title, a.artist ?: d.name, a.artSha1) },
                                        onPlay = { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Play) },
                                        focusModifier = Modifier.focusMemory(memory, "al:${a.key}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        RestoreFocus(memory, first, page.detail.name)
    }
}

/** Items laid out in two columns, row by row (1 2 / 3 4 …), so Down moves down a column. */
@Composable
private fun <T> TwoColumns(items: List<T>, modifier: Modifier, cell: @Composable (T) -> Unit) {
    val half = (items.size + 1) / 2
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f)) { items.take(half).forEach { cell(it) } }
        Column(Modifier.weight(1f)) { items.drop(half).forEach { cell(it) } }
    }
}

@Composable
private fun Backdrop(sha1: String?, key: String) {
    val px = with(LocalDensity.current) { 690.dp.roundToPx() }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopEnd) {
        Box(Modifier.size(690.dp, 320.dp)) {
            ArtImage(sha1, key, px, Modifier.fillMaxSize())
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to JColors.Bg, 0.3f to JColors.Bg.copy(alpha = 0.8f), 0.72f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to JColors.Bg)))
        }
    }
}

@Composable
private fun Header(page: ArtistPage, onFavourite: () -> Unit, favModifier: Modifier) {
    val d = page.detail
    Column(Modifier.padding(start = JDimens.ContentStart, top = 40.dp).width(430.dp)) {
        Text("ARTIST", style = J.type.label, color = JColors.AccentText)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
            Text(d.name, style = J.type.heroLarge, color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (d.mbid != null) {
                PillButton(
                    null, if (d.isFavorite) JIcons.Heart else JIcons.HeartOutline, onFavourite, favModifier,
                    contentDescription = if (d.isFavorite) "Remove from favourites" else "Add to favourites",
                    tint = JColors.AccentText,
                )
            }
        }
        val meta = listOfNotNull(
            d.genres.take(2).joinToString(" · ") { it.name }.takeIf { it.isNotBlank() },
            "${d.primaryAlbumCount} albums".takeIf { d.primaryAlbumCount > 0 },
            "%,d plays".format(d.listens).takeIf { d.listens > 0 },
        ).joinToString(" · ")
        if (meta.isNotBlank()) Text(meta, style = J.type.body.copy(fontSize = J.type.body.fontSize * 1.05f), color = JColors.Muted, modifier = Modifier.padding(top = 7.dp))
        if (!d.bio.isNullOrBlank()) {
            Text(d.bio!!, style = J.type.body, color = JColors.Muted, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
        }
    }
}

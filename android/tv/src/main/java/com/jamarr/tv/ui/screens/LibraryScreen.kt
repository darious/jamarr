package com.jamarr.tv.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Text
import com.jamarr.android.data.ChartAlbum
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.nav.LibraryPage
import com.jamarr.tv.nav.Route
import com.jamarr.tv.player.QueueTrack
import com.jamarr.tv.presentation.AlbumCard
import com.jamarr.tv.presentation.ChartFilter
import com.jamarr.tv.presentation.ChartsViewModel
import com.jamarr.tv.presentation.FavouriteSort
import com.jamarr.tv.presentation.FavouritesViewModel
import com.jamarr.tv.presentation.HistoryRange
import com.jamarr.tv.presentation.HistoryScope
import com.jamarr.tv.presentation.HistorySource
import com.jamarr.tv.presentation.HistoryViewModel
import com.jamarr.tv.presentation.Load
import com.jamarr.tv.ui.app.Actions
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.components.AlbumTile
import com.jamarr.tv.ui.components.ArtistTile
import com.jamarr.tv.ui.components.Badge
import com.jamarr.tv.ui.components.CardRow
import com.jamarr.tv.ui.components.Chip
import com.jamarr.tv.ui.components.EmptyNote
import com.jamarr.tv.ui.components.FocusMemory
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.SectionLabel
import com.jamarr.tv.ui.components.Tab
import com.jamarr.tv.ui.components.TrackRow
import com.jamarr.tv.ui.components.focusMemory
import com.jamarr.tv.ui.components.rememberEdgeSpec
import com.jamarr.tv.ui.components.rememberFocusMemory
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens
import com.jamarr.tv.ui.theme.JShapes
import kotlinx.coroutines.delay

/**
 * History, Favourites and Charts: the pages built from your listening, each with its own strip icon. The title and
 * the page's chips share the top row.
 */
@Composable
fun LibraryScreen(page: LibraryPage) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = JDimens.ContentStart, end = JDimens.ContentEnd, top = JDimens.ContentTop),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(page.name, style = J.type.screenTitle, color = JColors.Text, modifier = Modifier.padding(end = 6.dp))
            Box(Modifier.weight(1f))
            when (page) {
                LibraryPage.History -> HistoryControls()
                LibraryPage.Favourites -> FavouritesControls()
                LibraryPage.Charts -> ChartsControls()
            }
        }
        when (page) {
            LibraryPage.History -> HistoryPage()
            LibraryPage.Favourites -> FavouritesPage()
            LibraryPage.Charts -> ChartsPage()
        }
    }
}

private fun <T : Enum<T>> T.next(all: List<T>): T = all[(all.indexOf(this) + 1) % all.size]

// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun RowScope.HistoryControls() {
    val c = LocalContainer.current
    val vm = viewModel { HistoryViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val filter = (state as? Load.Ready)?.value?.filter ?: return
    Box(Modifier.size(5.dp).clip(JShapes.Round).background(JColors.Accent))
    Text("Live", style = J.type.button, color = JColors.Muted, modifier = Modifier.padding(end = 10.dp))
    Chip(filter.scope.label, false, { vm.setFilter(filter.copy(scope = filter.scope.next(HistoryScope.entries))) }, trailing = JIcons.ChevronDown)
    Chip(filter.source.label, false, { vm.setFilter(filter.copy(source = filter.source.next(HistorySource.entries))) }, trailing = JIcons.ChevronDown)
    Chip(filter.range.label, true, { vm.setFilter(filter.copy(range = filter.range.next(HistoryRange.entries))) }, trailing = JIcons.ChevronDown)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HistoryPage() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel { HistoryViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val player by c.player.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }
    // New plays show up while the page is open (the web listens to /api/history/events; the TV polls).
    LaunchedEffect(Unit) { while (true) { delay(30_000L); vm.reload() } }
    LaunchedEffect(player.current?.id) { delay(5_000L); vm.reload() }

    LoadContent(state, vm::reload) { p ->
        Row(Modifier.fillMaxSize().padding(top = 14.dp)) {
          CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(40.dp, 40.dp)) {
            LazyColumn(
                Modifier.weight(1f).fillMaxHeight().padding(start = JDimens.ContentStart - 8.dp).focusRestorer().testTag("history"),
                contentPadding = PaddingValues(bottom = 40.dp),
            ) {
                item("chart") {
                    Column(
                        Modifier.padding(start = 8.dp, end = 8.dp).fillMaxWidth().clip(JShapes.Panel)
                            .background(Color(0x0DFFFFFF)).padding(horizontal = 16.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("%,d plays".format(p.totalPlays), style = J.type.screenTitle, color = JColors.Text)
                            Text(
                                p.filter.range.label.lowercase(),
                                style = J.type.body, color = JColors.Muted, modifier = Modifier.padding(bottom = 2.dp),
                            )
                        }
                        Bars(p.bars.map { it.label to it.plays }, Modifier.padding(top = 10.dp).height(86.dp))
                    }
                }
                item("label") { SectionLabel("Recent plays", Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)) }
                if (p.plays.isEmpty()) item("none") { EmptyNote("Nothing played in this range.") }
                itemsIndexed(p.plays, key = { i, e -> "$i:${e.timestamp}" }) { i, e ->
                    val t = e.track ?: return@itemsIndexed
                    val qt = QueueTrack(t.id, t.title, t.artist, t.album, t.artSha1, t.mbReleaseId, t.durationSeconds)
                    TrackRow(
                        playTime(e.timestamp), t.title, listOfNotNull(t.artist, t.album).joinToString(" · "),
                        onClick = { actions.play(listOf(qt)) },
                        artSha1 = t.artSha1, artKey = t.album ?: t.title,
                        trailing = listOf(sourceLabel(e.source), clientLabel(e.clientId, p.renderers)),
                        trailingWidths = listOf(58.dp, 90.dp), numberWidth = 30.dp,
                        onLongClick = { actions.openMenu(com.jamarr.tv.ui.app.TrackMenuTarget(qt)) },
                        modifier = Modifier.focusMemory(memory, "p:$i").then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    )
                }
            }
          }
            TopPanel(p.stats, memory, Modifier.width(310.dp).fillMaxHeight().padding(start = 16.dp, end = JDimens.ContentEnd, bottom = 20.dp))
        }
        RestoreFocus(memory, first, p.filter)
    }
}

private fun playTime(iso: String?): String {
    val t = iso ?: return ""
    val time = t.substringAfter('T', "").take(5)
    val day = t.take(10)
    return if (day == java.time.LocalDate.now().toString()) time else day.drop(5).replace('-', '/')
}

private fun sourceLabel(source: String?): String = when (source) {
    "local" -> "Jamarr"
    "listenbrainz" -> "ListenBrainz"
    "lastfm" -> "Last.fm"
    else -> source.orEmpty()
}

/**
 * Where it played: a renderer's name when the server knows the id (UPnP `uuid:…`, `cast:…`), "TV" for a Jamarr TV,
 * the renderer kind otherwise, and "Jamarr app" for the web and phone clients' own ids.
 */
private fun clientLabel(id: String?, renderers: Map<String, String>): String = when {
    id.isNullOrBlank() -> ""
    renderers[id] != null -> renderers.getValue(id)
    id.startsWith("tv-") -> "TV"
    id.startsWith("cast:") -> "Chromecast"
    id.startsWith("uuid:") -> "UPnP renderer"
    else -> "Jamarr app"
}

@Composable
private fun Bars(bars: List<Pair<String, Int>>, modifier: Modifier) {
    val max = (bars.maxOfOrNull { it.second } ?: 0).coerceAtLeast(1)
    val shown = if (bars.size > 31) bars.takeLast(31) else bars
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (shown.size > 14) 3.dp else 12.dp), verticalAlignment = Alignment.Bottom) {
        shown.forEachIndexed { i, (label, n) ->
            Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                if (shown.size <= 14) Text(n.toString(), style = J.type.meta, color = JColors.Muted)
                Box(
                    Modifier.padding(top = 3.dp).fillMaxWidth(if (shown.size > 14) 1f else 0.55f)
                        .height((56f * n / max).dp.coerceAtLeast(2.dp)).clip(JShapes.Badge)
                        .background(if (i == shown.lastIndex) JColors.Accent else JColors.Accent.copy(alpha = 0.45f)),
                )
                if (shown.size <= 14) Text(label, style = J.type.meta, color = JColors.Muted, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

private enum class TopKind(val label: String) { Artists("Top artists"), Albums("Top albums"), Tracks("Top tracks") }

@Composable
private fun TopPanel(stats: com.jamarr.android.data.HistoryStats, memory: FocusMemory, modifier: Modifier) {
    val actions = LocalActions.current
    var kind by rememberSaveable { mutableStateOf(TopKind.Artists) }
    Column(modifier.clip(JShapes.Panel).background(Color(0x0DFFFFFF)).padding(horizontal = 10.dp, vertical = 10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TopKind.entries.forEach { k -> Tab(k.label, k == kind, { kind = k }, modifier = Modifier.focusMemory(memory, "top:${k.name}")) }
        }
        Column(Modifier.padding(top = 6.dp)) {
            when (kind) {
                TopKind.Artists -> stats.artists.take(10).forEachIndexed { i, a ->
                    TopRow(i, a.displayName, null, a.artSha1, a.plays, round = true, memory) { actions.openArtist(a.resolvedMbid, a.displayName) }
                }
                TopKind.Albums -> stats.albums.take(10).forEachIndexed { i, a ->
                    TopRow(i, a.displayTitle, a.artist, a.artSha1, a.plays, round = false, memory) { actions.openAlbum(a.mbReleaseId, a.displayTitle, a.artist) }
                }
                TopKind.Tracks -> stats.tracks.take(10).forEachIndexed { i, t ->
                    TopRow(i, t.displayTitle, t.artist, t.artSha1, t.plays, round = false, memory) {
                        t.id?.let { id -> actions.play(listOf(QueueTrack(id, t.displayTitle, t.artist, t.album, t.artSha1, t.mbReleaseId, null))) }
                    }
                }
            }
            val empty = when (kind) { TopKind.Artists -> stats.artists; TopKind.Albums -> stats.albums; TopKind.Tracks -> stats.tracks }.isEmpty()
            if (empty) EmptyNote("Nothing yet.")
        }
    }
}

@Composable
private fun TopRow(i: Int, title: String, sub: String?, artSha1: String?, plays: Int, round: Boolean, memory: FocusMemory, onClick: () -> Unit) {
    TrackRow(
        (i + 1).toString(), title, sub, onClick, artSha1 = artSha1, artKey = title,
        trailing = listOf("$plays"), trailingWidths = listOf(30.dp), height = 30.dp,
        modifier = Modifier.focusMemory(memory, "top:$i:$title"),
    )
}

// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun RowScope.FavouritesControls() {
    val c = LocalContainer.current
    val vm = viewModel { FavouritesViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val page = (state as? Load.Ready)?.value ?: return
    Text("${page.artists.size} artists · ${page.releases.size} releases", style = J.type.body, color = JColors.Muted, modifier = Modifier.padding(end = 10.dp))
    FavouriteSort.entries.forEach { s -> Chip(s.label, page.sort == s, { vm.sortBy(s) }) }
}

@Composable
private fun FavouritesPage() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel { FavouritesViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }
    LoadContent(state, vm::reload) { p ->
        if (p.artists.isEmpty() && p.releases.isEmpty()) {
            EmptyNote("No favourites yet. Use the heart on an artist or album.")
            return@LoadContent
        }
        val releases = p.releases.map { AlbumCard(it.title, it.artistName, it.artSha1, it.albumMbid, it.year?.take(4)) }
        LazyColumn(Modifier.fillMaxSize().padding(top = 10.dp), contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (p.artists.isNotEmpty()) item("artists") {
                CardRow("Artists") {
                    itemsIndexed(p.artists, key = { _, a -> a.mbid }) { i, a ->
                        ArtistTile(
                            a.name, if (a.listens > 0) "%,d plays".format(a.listens) else null, a.artSha1, a.mbid,
                            onClick = { actions.openArtist(a.mbid, a.name) }, size = 90.dp,
                            onLongClick = { actions.artistMenu(a.mbid, a.name, a.artSha1) },
                            onPlay = { actions.artist(a.mbid, a.name, Actions.How.Play) },
                            focusModifier = Modifier.focusMemory(memory, "a:${a.mbid}").then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                        )
                    }
                }
            }
            if (releases.isNotEmpty()) {
                item("releases-title") { Text("Releases", style = J.type.rowTitle, color = JColors.Text, modifier = Modifier.padding(start = JDimens.ContentStart)) }
                items(releases.chunked(6), key = { row -> row.first().key }) { row ->
                    Row(Modifier.padding(horizontal = JDimens.ContentStart, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(JDimens.CardGap)) {
                        row.forEach { a ->
                            AlbumTile(
                                a.title, listOfNotNull(a.artist, a.year).joinToString(" · "), a.artSha1, a.key,
                                onClick = { actions.openAlbum(a.albumMbid, a.title, a.artist) },
                                onLongClick = { actions.albumMenu(a.albumMbid, a.title, a.artist, a.artSha1) },
                                onPlay = { actions.album(a.albumMbid, a.title, a.artist, Actions.How.Play) },
                                focusModifier = Modifier.focusMemory(memory, "r:${a.key}")
                                    .then(if (p.artists.isEmpty() && a == releases.first()) Modifier.focusRequester(first) else Modifier),
                            )
                        }
                    }
                }
            }
        }
        RestoreFocus(memory, first, p.sort)
    }
}

// ---------------------------------------------------------------------------------------------------------------

@Composable
private fun RowScope.ChartsControls() {
    val c = LocalContainer.current
    val vm = viewModel { ChartsViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val page = (state as? Load.Ready)?.value ?: return
    Text("UK albums top ${page.all.size} · ${page.inLibrary} in your library", style = J.type.body, color = JColors.Muted, modifier = Modifier.padding(end = 10.dp))
    ChartFilter.entries.forEach { f -> Chip(f.label, page.filter == f, { vm.filter(f) }) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChartsPage() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val vm = viewModel { ChartsViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val memory = rememberFocusMemory()
    val first = remember { FocusRequester() }
    LoadContent(state, vm::reload) { p ->
        val shown = p.shown
        if (shown.isEmpty()) { EmptyNote("Nothing to show."); return@LoadContent }
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(24.dp, 60.dp)) {
            LazyVerticalGrid(
                GridCells.Fixed(6),
                Modifier.fillMaxSize().padding(top = 12.dp).focusRestorer(),
                contentPadding = PaddingValues(start = JDimens.ContentStart, end = JDimens.ContentEnd, top = 4.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalArrangement = Arrangement.spacedBy(JDimens.CardGap),
            ) {
                itemsIndexed(shown, key = { _, e -> e.position }) { i, e ->
                    AlbumTile(
                        e.localTitle ?: e.title, e.localArtist ?: e.artist, e.artSha1, "chart:${e.position}",
                        onClick = {
                            if (e.inLibrary) actions.openAlbum(e.localAlbumMbid, e.localTitle ?: e.title, e.localArtist ?: e.artist)
                            else actions.say("${e.title} isn't in your library")
                        },
                        badge = if (e.inLibrary) null else "NOT IN LIBRARY",
                        onLongClick = if (e.inLibrary) { { actions.albumMenu(e.localAlbumMbid, e.localTitle ?: e.title, e.localArtist ?: e.artist, e.artSha1) } } else null,
                        onPlay = if (e.inLibrary) { { actions.album(e.localAlbumMbid, e.localTitle ?: e.title, e.localArtist ?: e.artist, Actions.How.Play) } } else null,
                        dim = !e.inLibrary,
                        above = { ChartLine(e) },
                        focusModifier = Modifier.focusMemory(memory, "c:${e.position}").then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    )
                }
            }
        }
        RestoreFocus(memory, first, p.filter)
    }
}

@Composable
private fun ChartLine(e: ChartAlbum) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(bottom = 2.dp)) {
        Text(e.position.toString(), style = J.type.rowTitle.copy(fontSize = J.type.rowTitle.fontSize * 1.05f), color = JColors.Text)
        val (text, fill, color) = when (e.status) {
            "up" -> Triple("▲ ${moved(e)}", Color(0x2E00C48C), JColors.Up)
            "down" -> Triple("▼ ${moved(e)}", Color(0x29FF6B6B), JColors.Down)
            "new entry" -> Triple("NEW", JColors.Accent, JColors.Text)
            "reentry" -> Triple("RE", Color(0x2900D9FF), JColors.Reentry)
            else -> Triple("–", Color(0x14FFFFFF), JColors.Muted)
        }
        Badge(text, fill = fill, color = color)
        Text(
            listOfNotNull(e.lastWeek?.takeIf { it.isNotBlank() && !it.equals("new", ignoreCase = true) }?.let { "LW $it" }, e.weeks?.let { "$it WKS" }).joinToString(" · "),
            style = J.type.badge, color = JColors.Subtle, maxLines = 1, overflow = TextOverflow.Clip, textAlign = TextAlign.Start,
        )
    }
}

private fun moved(e: ChartAlbum): String {
    val lw = e.lastWeek?.toIntOrNull() ?: return ""
    return kotlin.math.abs(lw - e.position).toString()
}

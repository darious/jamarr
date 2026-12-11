package com.jamarr.tv.presentation

import com.jamarr.android.data.ChartAlbum
import com.jamarr.android.data.FavoriteArtist
import com.jamarr.android.data.FavoriteRelease
import com.jamarr.android.data.HistoryStats
import com.jamarr.android.data.PlaybackHistoryEntry
import com.jamarr.tv.TvContainer
import java.time.LocalDate
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** History's date ranges, as on the web History page. */
enum class HistoryRange(val label: String, val days: Long?) {
    Week("Last 7 days", 7), Month("Last 30 days", 30), Quarter("Last 90 days", 90), Year("Last 365 days", 365), All("All time", null),
}

enum class HistoryScope(val label: String, val value: String) { Mine("Mine", "mine"), Everyone("Everyone", "all") }

enum class HistorySource(val label: String, val value: String) {
    All("All sources", "all"), Jamarr("Jamarr", "local"), ListenBrainz("ListenBrainz", "listenbrainz"), LastFm("Last.fm", "lastfm"),
}

data class HistoryFilter(
    val range: HistoryRange = HistoryRange.Week,
    val scope: HistoryScope = HistoryScope.Mine,
    val source: HistorySource = HistorySource.All,
)

/** One bar of the chart: a day, month or year, as the web groups them for the range. */
data class HistoryBar(val label: String, val plays: Int)

data class HistoryPage(
    val filter: HistoryFilter,
    val stats: HistoryStats,
    val bars: List<HistoryBar>,
    val plays: List<PlaybackHistoryEntry>,
    /** Renderer names by id (UPnP UDN, `cast:…`), so plays show where they played. */
    val renderers: Map<String, String> = emptyMap(),
) {
    val totalPlays: Int get() = stats.daily.sumOf { it.plays }
}

class HistoryViewModel(c: TvContainer, private val today: () -> LocalDate = LocalDate::now) : LoadingViewModel<HistoryPage>(c) {
    private var filter = HistoryFilter()
    private var renderers: Map<String, String>? = null

    init { reload() }

    override suspend fun load(): HistoryPage = coroutineScope {
        // The stored list (no discovery); names only, failures just leave ids unnamed.
        if (renderers == null) {
            renderers = runCatching { c.api.getRenderers(server) }.getOrDefault(emptyList())
                .flatMap { r -> listOfNotNull(r.udn, r.rendererId, r.nativeId).map { it to r.name } }
                .filter { it.second.isNotBlank() }.toMap()
        }
        val to = today()
        val from = filter.range.days?.let { to.minusDays(it - 1) } ?: LocalDate.of(1970, 1, 1)
        val stats = async { c.api.historyStats(server, token, from.toString(), to.toString(), filter.scope.value, filter.source.value) }
        val plays = async { c.api.historyPlays(server, from.toString(), to.toString(), filter.scope.value, filter.source.value, limit = 50) }
        val s = stats.await()
        HistoryPage(filter, s, bars(s, from, to), plays.await(), renderers.orEmpty())
    }

    fun setFilter(f: HistoryFilter) {
        if (f == filter) return
        filter = f; reload()
    }

    /**
     * Daily bars for up to 60 days (missing days as 0), monthly up to a year, yearly beyond: the web's grouping.
     */
    private fun bars(stats: HistoryStats, from: LocalDate, to: LocalDate): List<HistoryBar> {
        val byDay = stats.daily.associate { it.day.take(10) to it.plays }
        val first = if (filter.range == HistoryRange.All) {
            stats.daily.minOfOrNull { it.day.take(10) }?.let(LocalDate::parse) ?: to
        } else from
        val days = java.time.temporal.ChronoUnit.DAYS.between(first, to) + 1
        return when {
            days <= 60 -> (0 until days).map { i ->
                val d = first.plusDays(i)
                HistoryBar(if (d == to) "Today" else d.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }, byDay[d.toString()] ?: 0)
            }
            days <= 400 -> byDay.entries.groupBy { it.key.take(7) }.toSortedMap().map { (month, e) ->
                HistoryBar(java.time.Month.of(month.takeLast(2).toInt()).name.take(3).lowercase().replaceFirstChar { it.uppercase() }, e.sumOf { it.value })
            }
            else -> byDay.entries.groupBy { it.key.take(4) }.toSortedMap().map { (year, e) -> HistoryBar(year, e.sumOf { it.value }) }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------

enum class FavouriteSort(val label: String) { Recent("Recently favourited"), AZ("A–Z") }

data class FavouritesPage(val sort: FavouriteSort, val artists: List<FavoriteArtist>, val releases: List<FavoriteRelease>)

class FavouritesViewModel(c: TvContainer) : LoadingViewModel<FavouritesPage>(c) {
    /** The server's order: most recently favourited first. */
    private var recentArtists: List<FavoriteArtist> = emptyList()
    private var recentReleases: List<FavoriteRelease> = emptyList()

    init { reload() }

    override suspend fun load(): FavouritesPage = coroutineScope {
        val a = async { c.api.favoriteArtists(server, token) }
        val r = async { c.api.favoriteReleases(server, token) }
        recentArtists = a.await()
        recentReleases = r.await()
        page(FavouriteSort.Recent)
    }

    fun sortBy(s: FavouriteSort) = update { page(s) }

    private fun page(s: FavouriteSort) = when (s) {
        FavouriteSort.Recent -> FavouritesPage(s, recentArtists, recentReleases)
        FavouriteSort.AZ -> FavouritesPage(s, recentArtists.sortedBy { it.name.lowercase() }, recentReleases.sortedBy { it.title.lowercase() })
    }
}

// ---------------------------------------------------------------------------------------------------------------

enum class ChartFilter(val label: String) { All("All"), Missing("Missing only"), New("New entries") }

data class ChartsPage(val filter: ChartFilter, val all: List<ChartAlbum>) {
    val shown: List<ChartAlbum> get() = when (filter) {
        ChartFilter.All -> all
        ChartFilter.Missing -> all.filter { !it.inLibrary }
        ChartFilter.New -> all.filter { it.status == "new entry" }
    }
    val inLibrary: Int get() = all.count { it.inLibrary }
}

class ChartsViewModel(c: TvContainer) : LoadingViewModel<ChartsPage>(c) {
    init { reload() }

    override suspend fun load(): ChartsPage = ChartsPage(ChartFilter.All, c.api.chart(server, token).sortedBy { it.position })

    fun filter(f: ChartFilter) = update { it.copy(filter = f) }
}

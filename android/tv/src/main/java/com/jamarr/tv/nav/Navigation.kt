package com.jamarr.tv.nav

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The icon strip's sections, top to bottom (Now playing and Settings sit at the bottom). */
enum class Section { Search, Home, Artists, Albums, Playlists, History, Favourites, Charts, NowPlaying, Settings }

/** The pages built from the user's listening: each has its own strip icon. */
enum class LibraryPage { History, Favourites, Charts }

sealed interface Route {
    val section: Section

    data object SignIn : Route { override val section = Section.Home }
    data object Home : Route { override val section = Section.Home }
    data object Search : Route { override val section = Section.Search }
    data object Artists : Route { override val section = Section.Artists }
    data object Albums : Route { override val section = Section.Albums }
    data object Playlists : Route { override val section = Section.Playlists }
    data class Library(val page: LibraryPage) : Route {
        override val section: Section get() = when (page) {
            LibraryPage.History -> Section.History
            LibraryPage.Favourites -> Section.Favourites
            LibraryPage.Charts -> Section.Charts
        }
    }
    data object Settings : Route { override val section = Section.Settings }
    data object NowPlaying : Route { override val section = Section.NowPlaying }

    data class Artist(val mbid: String?, val name: String, override val section: Section = Section.Artists) : Route
    data class Album(
        val albumMbid: String?,
        val title: String,
        val artist: String?,
        override val section: Section = Section.Albums,
    ) : Route
    data class Playlist(val id: Long, val name: String) : Route { override val section = Section.Playlists }
}

fun Section.root(): Route = when (this) {
    Section.Search -> Route.Search
    Section.Home -> Route.Home
    Section.Artists -> Route.Artists
    Section.Albums -> Route.Albums
    Section.Playlists -> Route.Playlists
    Section.History -> Route.Library(LibraryPage.History)
    Section.Favourites -> Route.Library(LibraryPage.Favourites)
    Section.Charts -> Route.Library(LibraryPage.Charts)
    Section.NowPlaying -> Route.NowPlaying
    Section.Settings -> Route.Settings
}

/** Full-screen routes: drawn without the icon strip. */
fun Route.fullScreen(): Boolean = this == Route.SignIn || this == Route.NowPlaying

/**
 * The back stack. A section's root replaces the stack; detail pages push onto it. Back pops; at a section's root
 * other than Home it goes Home; at Home's root it returns false (the shell then asks before exiting).
 */
class Navigator(start: Route) {
    private val stack = MutableStateFlow(listOf(start))
    val backStack: StateFlow<List<Route>> = stack.asStateFlow()
    val current: Route get() = stack.value.last()

    fun push(route: Route) {
        if (current == route) return
        stack.value = stack.value + route
    }

    fun openSection(section: Section) {
        // Now playing opens over whatever is showing, so Back returns to it.
        if (section == Section.NowPlaying) { push(Route.NowPlaying); return }
        stack.value = listOf(section.root())
    }

    fun reset(route: Route) { stack.value = listOf(route) }

    private val typing = MutableStateFlow(false)
    private val contentFocus = MutableStateFlow(0)

    /** Counts shortcuts that want focus on the screen (not on the strip); search's box takes focus itself. */
    val contentFocusRequests: StateFlow<Int> = contentFocus.asStateFlow()

    /** True after a [Shortcut] that types (search) until the search screen takes it with [consumeTyping]. */
    val typingRequested: StateFlow<Boolean> = typing.asStateFlow()

    /** Opens [shortcut]'s screen as its strip icon would; search also asks the search box to start typing. */
    fun open(shortcut: Shortcut) {
        stack.value = listOf(shortcut.section.root())
        typing.value = shortcut.typing
        if (!shortcut.typing) contentFocus.value++
    }

    /** The search screen calls this when it starts typing; true if a shortcut asked it to. */
    fun consumeTyping(): Boolean {
        val asked = typing.value
        typing.value = false
        return asked
    }

    fun back(): Boolean {
        val s = stack.value
        return when {
            s.size > 1 -> { stack.value = s.dropLast(1); true }
            s.last() != Route.Home && s.last() != Route.SignIn -> { stack.value = listOf(Route.Home); true }
            else -> false
        }
    }
}

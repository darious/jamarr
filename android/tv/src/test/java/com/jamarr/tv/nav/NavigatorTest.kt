package com.jamarr.tv.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigatorTest {
    @Test
    fun detailPagesPushAndBackPops() {
        val n = Navigator(Route.Home)
        n.openSection(Section.Artists)
        n.push(Route.Artist("m", "ABBA"))
        n.push(Route.Album("r", "Arrival", "ABBA"))
        assertTrue(n.back())
        assertEquals(Route.Artist("m", "ABBA"), n.current)
        assertTrue(n.back())
        assertEquals(Route.Artists, n.current)
    }

    @Test
    fun backFromASectionRootGoesHomeThenStops() {
        val n = Navigator(Route.Home)
        n.openSection(Section.Playlists)
        assertTrue(n.back())
        assertEquals(Route.Home, n.current)
        assertFalse(n.back())
    }

    @Test
    fun nowPlayingOpensOverTheCurrentPage() {
        val n = Navigator(Route.Home)
        n.openSection(Section.Albums)
        n.openSection(Section.NowPlaying)
        assertEquals(listOf(Route.Albums, Route.NowPlaying), n.backStack.value)
        n.back()
        assertEquals(Route.Albums, n.current)
    }

    @Test
    fun historyFavouritesAndChartsAreSectionsOfTheirOwn() {
        val n = Navigator(Route.Home)
        n.openSection(Section.Charts)
        assertEquals(listOf(Route.Library(LibraryPage.Charts)), n.backStack.value)
        assertEquals(Section.Charts, n.current.section)
        n.push(Route.Album("r", "Arrival", "ABBA", n.current.section))
        n.openSection(Section.Favourites)
        assertEquals(listOf(Route.Library(LibraryPage.Favourites)), n.backStack.value)
    }

    @Test
    fun pushingTheSamePageTwiceIsOneEntry() {
        val n = Navigator(Route.Home)
        n.push(Route.Playlist(1, "a"))
        n.push(Route.Playlist(1, "a"))
        assertEquals(2, n.backStack.value.size)
    }
}

package com.jamarr.tv.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutTest {
    @Test
    fun theCatalogueUrisOpenTheirScreens() {
        assertEquals(Shortcut.Artists, Shortcut.fromUri("jamarr://artists"))
        assertEquals(Shortcut.Playlists, Shortcut.fromUri("jamarr://playlists"))
        assertEquals(Shortcut.History, Shortcut.fromUri("jamarr://history"))
        assertEquals(Shortcut.Search, Shortcut.fromUri("jamarr://search"))
    }

    @Test
    fun aTrailingSlashOrQueryIsTolerated() {
        assertEquals(Shortcut.Artists, Shortcut.fromUri("jamarr://artists/"))
        assertEquals(Shortcut.Search, Shortcut.fromUri("jamarr://search?from=orbit"))
        assertEquals(Shortcut.History, Shortcut.fromUri("JAMARR://History"))
    }

    @Test
    fun anythingElseOpensNothing() {
        for (uri in listOf(null, "", "jamarr://", "jamarr://track/42", "jamarr://albums", "jamarr://artists/abba",
            "https://artists", "wholphin://search", "jamarr:artists")) {
            assertNull(uri, Shortcut.fromUri(uri))
        }
    }

    @Test
    fun theScreens() {
        assertEquals(Route.Artists, Shortcut.Artists.section.root())
        assertEquals(Route.Playlists, Shortcut.Playlists.section.root())
        assertEquals(Route.Library(LibraryPage.History), Shortcut.History.section.root())
        assertEquals(Route.Search, Shortcut.Search.section.root())
        assertEquals(listOf(Shortcut.Search), Shortcut.entries.filter { it.typing })
    }

    @Test
    fun openingAShortcutReplacesTheStack() {
        val n = Navigator(Route.Home)
        n.openSection(Section.Albums)
        n.push(Route.Album("r", "Arrival", "ABBA"))
        n.push(Route.NowPlaying)
        n.open(Shortcut.History)
        assertEquals(listOf<Route>(Route.Library(LibraryPage.History)), n.backStack.value)
        assertFalse(n.typingRequested.value)
    }

    @Test
    fun searchAsksToTypeOnce() {
        val n = Navigator(Route.Home)
        n.open(Shortcut.Search)
        assertEquals(Route.Search, n.current)
        assertTrue(n.typingRequested.value)
        assertTrue(n.consumeTyping())
        assertFalse(n.typingRequested.value)
        assertFalse(n.consumeTyping())
    }

    @Test
    fun onlyScreensWithoutTypingAskForContentFocus() {
        val n = Navigator(Route.Home)
        n.open(Shortcut.Artists)
        n.open(Shortcut.Search)
        n.open(Shortcut.Playlists)
        assertEquals(2, n.contentFocusRequests.value)
    }

    @Test
    fun anotherShortcutCancelsAPendingTypingRequest() {
        val n = Navigator(Route.Home)
        n.open(Shortcut.Search)
        n.open(Shortcut.Artists)
        assertFalse(n.consumeTyping())
    }
}

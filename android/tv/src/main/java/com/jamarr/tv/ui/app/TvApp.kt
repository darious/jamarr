package com.jamarr.tv.ui.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.nav.Navigator
import com.jamarr.tv.nav.Route
import com.jamarr.tv.ui.screens.AlbumScreen
import com.jamarr.tv.ui.screens.AlbumsScreen
import com.jamarr.tv.ui.screens.ArtistScreen
import com.jamarr.tv.ui.screens.ArtistsScreen
import com.jamarr.tv.ui.screens.HomeScreen
import com.jamarr.tv.ui.screens.LibraryScreen
import com.jamarr.tv.ui.screens.NowPlayingScreen
import com.jamarr.tv.ui.screens.PlaylistScreen
import com.jamarr.tv.ui.screens.PlaylistsScreen
import com.jamarr.tv.ui.screens.SearchScreen
import com.jamarr.tv.ui.screens.SettingsScreen
import com.jamarr.tv.ui.screens.SignInScreen
import com.jamarr.tv.ui.shell.ItemMenu
import com.jamarr.tv.ui.shell.TvShell

/** Route → screen, inside the shell; the track menu and notices sit over everything. */
@Composable
fun TvApp(navigator: Navigator, onExit: () -> Unit) {
    val c = LocalContainer.current
    val actions = remember(navigator) { Actions(c, navigator) }
    val player by c.player.state.collectAsStateWithLifecycle()
    val menu by actions.menuTarget.collectAsStateWithLifecycle()
    val message by actions.message.collectAsStateWithLifecycle()
    // A link from another app (jamarr://…) opens a screen under an open menu: close it.
    val stack by navigator.backStack.collectAsStateWithLifecycle()
    LaunchedEffect(stack) { actions.closeMenu() }
    CompositionLocalProvider(LocalActions provides actions) {
      // Test tags show to uiautomator as resource ids: tv/perf.sh and the Baseline Profile generator wait on them.
      Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        TvShell(
            // Backing out of the app ends the music; the remote's Home button leaves it playing.
            navigator, { c.player.stop(); onExit() },
            playing = player.isPlaying, hasQueue = player.queue.isNotEmpty(),
            message = message, onMessageShown = actions::clearMessage,
            overlayOpen = menu != null,
            overlay = { menu?.let { ItemMenu(it, actions) } },
        ) { route ->
            when (route) {
                Route.SignIn -> SignInScreen()
                Route.Home -> HomeScreen()
                Route.Search -> SearchScreen()
                Route.Artists -> ArtistsScreen()
                Route.Albums -> AlbumsScreen()
                Route.Playlists -> PlaylistsScreen()
                is Route.Library -> LibraryScreen(route.page)
                Route.Settings -> SettingsScreen()
                Route.NowPlaying -> NowPlayingScreen()
                is Route.Artist -> ArtistScreen(route.mbid, route.name)
                is Route.Album -> AlbumScreen(route.albumMbid, route.title, route.artist)
                is Route.Playlist -> PlaylistScreen(route.id)
            }
        }
      }
    }
}

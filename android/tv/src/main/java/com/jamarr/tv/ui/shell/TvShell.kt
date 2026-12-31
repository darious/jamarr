package com.jamarr.tv.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.tv.material3.Text
import com.jamarr.tv.nav.Navigator
import com.jamarr.tv.nav.Route
import com.jamarr.tv.nav.Section
import com.jamarr.tv.nav.fullScreen
import com.jamarr.tv.ui.components.code
import com.jamarr.tv.ui.components.isDown
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.components.tryFocus
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JShapes
import kotlinx.coroutines.delay

/** How long the first Back on Home's root waits for the second one that exits. */
const val EXIT_CONFIRM_MS = 2_000L

/** What a screen can ask of the shell: move focus to the icon strip (Left from a page's first column). */
@Stable
class ShellFocus internal constructor(val strip: StripState)

val LocalShellFocus = staticCompositionLocalOf<ShellFocus?> { null }

/**
 * Root of the TV UI: the [IconStrip] on the left (not on full-screen routes: sign-in, Now Playing) and the current
 * route's screen beside it; the strip never overlaps the screen.
 *
 * Keys: Left from a screen's first column reaches the strip, Right returns to where focus was. OK on a strip icon
 * opens that section. Back follows [Navigator.back]; on Home's root the first Back shows "Press Back again to exit"
 * (or "…to stop the music and exit") and a second within [EXIT_CONFIRM_MS] exits, which stops the music; the
 * remote's Home button leaves it playing. On sign-in Back exits. The remote's Search key opens Search.
 * Each back-stack entry keeps its own saveable state and ViewModels while it is on the stack.
 */
@Composable
fun TvShell(
    navigator: Navigator,
    onExit: () -> Unit,
    playing: Boolean,
    hasQueue: Boolean,
    message: String?,
    onMessageShown: () -> Unit,
    /** Whether [overlay] (the item menu) is showing: when it closes, focus goes back where it was. */
    overlayOpen: Boolean,
    overlay: @Composable () -> Unit,
    content: @Composable (route: Route) -> Unit,
) {
    val stack by navigator.backStack.collectAsStateWithLifecycle()
    val route = stack.last()
    val strip = remember { StripState() }
    val shellFocus = remember(strip) { ShellFocus(strip) }
    val contentFocus = remember { FocusRequester() }
    var exitArmedAt by remember { mutableLongStateOf(0L) }
    var exitNotice by remember { mutableStateOf(false) }

    BackHandler {
        if (navigator.back()) return@BackHandler
        if (navigator.current == Route.SignIn) { onExit(); return@BackHandler }
        val now = android.os.SystemClock.uptimeMillis()
        if (exitArmedAt != 0L && now - exitArmedAt < EXIT_CONFIRM_MS) {
            exitArmedAt = 0L
            onExit()
        } else {
            exitArmedAt = now
            exitNotice = true
        }
    }
    LaunchedEffect(exitNotice) { if (exitNotice) { delay(EXIT_CONFIRM_MS); exitNotice = false } }
    LaunchedEffect(stack) { exitArmedAt = 0L; exitNotice = false }
    LaunchedEffect(message) { if (message != null) { delay(2_500L); onMessageShown() } }
    // The menu took focus; when it goes, the screen's focusRestorer puts it back on the card or row it came from.
    val wasOpen = remember { booleanArrayOf(false) }
    LaunchedEffect(overlayOpen) {
        if (wasOpen[0] && !overlayOpen) contentFocus.requestFocusWhenReady()
        wasOpen[0] = overlayOpen
    }

    val saveable = rememberSaveableStateHolder()
    val keys = stack.mapIndexed { i, r -> "$i:$r" }
    val previousKeys = remember { arrayOf(emptyList<String>()) }
    val stores = remember { HashMap<String, ViewModelStore>() }
    LaunchedEffect(keys) {
        previousKeys[0].filter { it !in keys }.forEach { k -> saveable.removeState(k); stores.remove(k)?.clear() }
        previousKeys[0] = keys
    }
    DisposableEffect(Unit) { onDispose { stores.values.forEach { it.clear() }; stores.clear() } }
    val topKey = keys.last()
    val owner = remember(topKey) {
        val store = stores.getOrPut(topKey) { ViewModelStore() }
        object : ViewModelStoreOwner { override val viewModelStore = store }
    }

    // Started behind the TV's screensaver, the screen's own focus request can miss and focus falls on the strip's
    // first icon. Until the user presses a key, the window coming to the front puts focus on the screen instead.
    val window = LocalWindowInfo.current
    val keyPressed = remember { booleanArrayOf(false) }
    LaunchedEffect(window.isWindowFocused) {
        if (window.isWindowFocused && !keyPressed[0] && strip.hasFocus && !route.fullScreen()) contentFocus.requestFocusWhenReady()
    }
    // A link from another app (jamarr://artists…) opened a screen: focus goes onto it, not the strip icon it was on.
    val linkOpened by navigator.contentFocusRequests.collectAsStateWithLifecycle()
    LaunchedEffect(linkOpened) { if (linkOpened > 0) contentFocus.requestFocusWhenReady() }

    CompositionLocalProvider(LocalShellFocus provides shellFocus) {
        Box(
            // No background of its own: the window's (themes.xml) is already under everything.
            Modifier.fillMaxSize().onPreviewKeyEvent { keyPressed[0] = true; false }.onKeyEvent { e ->
                if (e.code != android.view.KeyEvent.KEYCODE_SEARCH || route == Route.SignIn) return@onKeyEvent false
                if (e.isDown) navigator.openSection(Section.Search)
                true
            },
        ) {
            Row(Modifier.fillMaxSize()) {
                if (!route.fullScreen()) {
                    IconStrip(
                        active = route.section, state = strip, playing = playing, hasQueue = hasQueue,
                        onSelect = { s -> if (s == route.section && stack.size == 1) contentFocus.tryFocus() else navigator.openSection(s) },
                        onRight = { contentFocus.tryFocus() },
                    )
                }
                Box(Modifier.weight(1f).fillMaxHeight().focusRequester(contentFocus).focusRestorer().focusGroup()) {
                    saveable.SaveableStateProvider(topKey) {
                        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { content(route) }
                    }
                }
            }
            overlay()
            val note = if (exitNotice) {
                if (hasQueue) "Press Back again to stop the music and exit" else "Press Back again to exit"
            } else message
            if (note != null) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).clip(JShapes.Pill)
                        .background(JColors.Raised).padding(horizontal = 12.dp, vertical = 6.dp),
                ) { Text(note, style = J.type.button, color = JColors.Text) }
            }
        }
    }
}

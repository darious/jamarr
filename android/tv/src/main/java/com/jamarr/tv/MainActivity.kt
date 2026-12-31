package com.jamarr.tv

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamarr.tv.nav.Navigator
import com.jamarr.tv.nav.Route
import com.jamarr.tv.nav.Shortcut
import com.jamarr.tv.player.RemoteControl
import com.jamarr.tv.ui.app.TvApp
import com.jamarr.tv.ui.theme.JamarrTvTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** A `jamarr://` link not yet opened: it waits for the sign-in check (and for sign-in itself if signed out). */
    private val pendingShortcut = MutableStateFlow<Shortcut?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as JamarrTvApp).container
        // A recreated activity (savedInstanceState) already opened its link.
        if (savedInstanceState == null) pendingShortcut.value = Shortcut.fromUri(intent?.dataString)
        setContent {
            JamarrTvTheme {
                CompositionLocalProvider(LocalArt provides container.art, LocalContainer provides container) {
                    val signedIn by container.signedIn.collectAsStateWithLifecycle()
                    val navigator = remember { Navigator(Route.Home) }
                    // Signed out (or the session died): sign-in; signed in from sign-in: Home.
                    LaunchedEffect(signedIn) {
                        when (signedIn) {
                            false -> navigator.reset(Route.SignIn)
                            true -> if (navigator.current == Route.SignIn) navigator.reset(Route.Home)
                            null -> Unit
                        }
                    }
                    val shortcut by pendingShortcut.collectAsStateWithLifecycle()
                    LaunchedEffect(signedIn, shortcut) {
                        val s = shortcut ?: return@LaunchedEffect
                        if (signedIn == true) { navigator.open(s); pendingShortcut.value = null }
                    }
                    if (signedIn != null) TvApp(navigator, onExit = { finish() })
                }
            }
        }
    }

    /** A `jamarr://` link while running (singleTask): Orbit's remote shortcuts open screens this way. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        Shortcut.fromUri(intent.dataString)?.let { pendingShortcut.value = it }
    }

    /**
     * Media keys no screen took (a focused card takes Play and Play/pause to play itself) act on Jamarr's player
     * here, on whatever screen is up, instead of going back to the system to route to a media session of its
     * choosing. Stop is left to the system. Keys sent to the session itself (`cmd media_session dispatch`, other
     * apps) reach the player through Media3, with the commands [RemoteControl] allows.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val action = RemoteControl.keyAction(keyCode) ?: return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0 || RemoteControl.repeats(action)) (application as JamarrTvApp).container.player.onMediaKey(action)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        RemoteControl.keyAction(keyCode) != null || super.onKeyUp(keyCode, event)

    override fun onResume() {
        super.onResume()
        // Coming back to the app is when an update notice is useful.
        val container = (application as JamarrTvApp).container
        container.scope.launch { container.updater.check() }
    }
}

package com.jamarr.tv

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jamarr.tv.nav.Navigator
import com.jamarr.tv.nav.Route
import com.jamarr.tv.ui.app.TvApp
import com.jamarr.tv.ui.theme.JamarrTvTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as JamarrTvApp).container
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
                    if (signedIn != null) TvApp(navigator, onExit = { finish() })
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back to the app is when an update notice is useful.
        val container = (application as JamarrTvApp).container
        container.scope.launch { container.updater.check() }
    }
}

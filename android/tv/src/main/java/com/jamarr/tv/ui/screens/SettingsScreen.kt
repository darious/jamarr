package com.jamarr.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.presentation.SettingsViewModel
import com.jamarr.tv.presentation.StreamQuality
import com.jamarr.tv.ui.components.FocusSurface
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.SectionLabel
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.components.secondaryColor
import com.jamarr.tv.updates.UpdateState
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens

/** Settings: account and server, streaming quality, About with in-app updates. */
@Composable
fun SettingsScreen() {
    val c = LocalContainer.current
    val vm = viewModel { SettingsViewModel(c) }
    val name by vm.displayName.collectAsStateWithLifecycle()
    val quality by vm.quality.collectAsStateWithLifecycle()
    val update by vm.update.collectAsStateWithLifecycle()
    val recent by vm.recentSearches.collectAsStateWithLifecycle()
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { first.requestFocusWhenReady() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Settings")
        LazyColumn(
            Modifier.width(560.dp).padding(start = JDimens.ContentStart - 8.dp, top = 12.dp),
            contentPadding = PaddingValues(bottom = 40.dp), verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { SectionLabel("Account", Modifier.padding(start = 8.dp, bottom = 4.dp)) }
            item { Row1("Signed in as ${name.ifBlank { "—" }}", vm.server.removePrefix("https://").removePrefix("http://"), "Sign out", vm::signOut, Modifier.focusRequester(first)) }
            item { SectionLabel("Playback", Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp)) }
            items(StreamQuality.entries.size) { i ->
                val q = StreamQuality.entries[i]
                Row1(q.label, if (q == StreamQuality.Original) "The file as it is in the library. Best on the home network." else null, if (quality == q.value) "Selected" else null, { vm.setQuality(q) }, check = quality == q.value)
            }
            item { SectionLabel("Search", Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp)) }
            item {
                Row1(
                    "Clear recent searches",
                    if (recent.isEmpty()) "None saved" else recent.take(4).joinToString(", "),
                    null, vm::clearRecentSearches,
                )
            }
            item { SectionLabel("About", Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp)) }
            item {
                val (title, sub, action) = when (val u = update) {
                    UpdateState.Idle -> Triple("Jamarr TV ${vm.version}", if (vm.updatesEnabled) "Updates come from GitHub releases" else "Development build: no updates", "Check for updates")
                    UpdateState.Checking -> Triple("Jamarr TV ${vm.version}", "Checking…", null)
                    is UpdateState.UpToDate -> Triple("Jamarr TV ${vm.version}", "Up to date", "Check again")
                    is UpdateState.Available -> Triple("Version ${u.update.versionName} is available", u.update.notes.take(2).joinToString(" · ").ifBlank { null }, "Install")
                    is UpdateState.Downloading -> Triple("Downloading ${u.update.versionName}", "${(u.progress * 100).toInt()} %", null)
                    is UpdateState.Installing -> Triple("Installing ${u.update.versionName}", "Android may ask you to confirm", null)
                    is UpdateState.NeedsPermission -> Triple("Allow Jamarr to install updates", "Android settings › Apps › Special app access › Install unknown apps", "Try again")
                    is UpdateState.Failed -> Triple("Jamarr TV ${vm.version}", u.message, "Try again")
                    is UpdateState.LeftToStore -> Triple("Jamarr TV ${vm.version}", "${u.label ?: "The app that installed it"} keeps it up to date", null)
                }
                val press: () -> Unit = {
                    when (update) {
                        is UpdateState.Available, is UpdateState.NeedsPermission -> vm.installUpdate()
                        is UpdateState.LeftToStore -> Unit
                        else -> vm.checkForUpdate()
                    }
                }
                Row1(title, sub, action, press)
            }
        }
    }
}

@Composable
private fun Row1(title: String, sub: String?, value: String?, onClick: () -> Unit, modifier: Modifier = Modifier, check: Boolean = false) {
    FocusSurface(onClick, modifier.fillMaxWidth().heightIn(min = 32.dp), contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp)) { focused ->
        Column(Modifier.weight(1f)) {
            Text(title, style = J.type.cardTitle, color = LocalContentColor.current)
            if (!sub.isNullOrBlank()) Text(sub, style = J.type.meta, color = secondaryColor(focused))
        }
        if (check) {
            Icon(JIcons.Check, null, Modifier.width(12.dp), tint = if (focused) JColors.OnFocus else JColors.AccentText)
        } else if (value != null) {
            Box(Modifier.width(8.dp))
            Text(value, style = J.type.button, color = secondaryColor(focused))
        }
    }
}

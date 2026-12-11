package com.jamarr.tv.ui.shell

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import com.jamarr.tv.R
import com.jamarr.tv.nav.Section
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.PlayingBars
import com.jamarr.tv.ui.components.code
import com.jamarr.tv.ui.components.dpadClickable
import com.jamarr.tv.ui.components.isFirstDown
import com.jamarr.tv.ui.components.tryFocus
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens
import com.jamarr.tv.ui.theme.JShapes

private val TopSections = listOf(
    Section.Search, Section.Home, Section.Artists, Section.Albums, Section.Playlists,
    Section.History, Section.Favourites, Section.Charts,
)

private fun Section.icon(): ImageVector = when (this) {
    Section.Search -> JIcons.Search
    Section.Home -> JIcons.Home
    Section.Artists -> JIcons.Artists
    Section.Albums -> JIcons.Albums
    Section.Playlists -> JIcons.Playlists
    Section.History -> JIcons.History
    Section.Favourites -> JIcons.HeartOutline
    Section.Charts -> JIcons.Charts
    Section.NowPlaying -> JIcons.Play
    Section.Settings -> JIcons.Settings
}

fun Section.label(): String = when (this) {
    Section.Search -> "Search"
    Section.Home -> "Home"
    Section.Artists -> "Artists"
    Section.Albums -> "Albums"
    Section.Playlists -> "Playlists"
    Section.History -> "History"
    Section.Favourites -> "Favourites"
    Section.Charts -> "Charts"
    Section.NowPlaying -> "Now playing"
    Section.Settings -> "Settings"
}

/** Lets screens move focus into the strip. */
@Stable
class StripState {
    internal val active = FocusRequester()
    var hasFocus by mutableStateOf(false)
        internal set

    fun focus(): Boolean = active.tryFocus()
}

/**
 * The slim icon strip (96 px = 48 dp): the Jamarr mark, Search · Home · Artists · Albums · Playlists · History ·
 * Favourites · Charts, and
 * at the bottom Now playing (while something is queued) and Settings. The active section has a white 12 % fill and a
 * pink bar at the strip's edge; the focused icon is solid white. It never expands. Entering it lands on the active
 * section; Right calls [onRight].
 */
@Composable
internal fun IconStrip(
    active: Section,
    state: StripState,
    playing: Boolean,
    hasQueue: Boolean,
    onSelect: (Section) -> Unit,
    onRight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.width(JDimens.Strip).fillMaxHeight()
            .background(JColors.Strip)
            .drawBehind { drawLine(JColors.Border, Offset(size.width - 0.25f, 0f), Offset(size.width - 0.25f, size.height), 1f) }
            .onFocusChanged { state.hasFocus = it.hasFocus }
            .focusProperties { onEnter = { state.active.tryFocus() } }
            .focusGroup()
            .onKeyEvent { e ->
                when (e.code) {
                    NativeKeyEvent.KEYCODE_DPAD_RIGHT -> { if (e.isFirstDown) onRight(); true }
                    NativeKeyEvent.KEYCODE_DPAD_LEFT -> true
                    else -> false
                }
            }
            .semantics { testTag = "strip" }
            .padding(top = 14.dp, bottom = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Image(painterResource(R.drawable.jamarr_logo), "Jamarr", Modifier.size(32.dp))
        Spacer(Modifier.height(9.dp))
        TopSections.forEach { s -> StripItem(s, s == active, state, onSelect) }
        Spacer(Modifier.weight(1f))
        if (hasQueue) StripItem(Section.NowPlaying, active == Section.NowPlaying, state, onSelect, playing = playing)
        StripItem(Section.Settings, active == Section.Settings, state, onSelect)
    }
}

@Composable
private fun StripItem(section: Section, selected: Boolean, state: StripState, onSelect: (Section) -> Unit, playing: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    Box(contentAlignment = Alignment.Center) {
        if (selected) {
            Box(Modifier.offset(x = (-24).dp).size(2.dp, 14.dp).clip(RoundedCornerShape(1.dp)).background(JColors.Accent))
        }
        Box(
            Modifier.size(30.dp)
                .then(if (selected) Modifier.focusRequester(state.active) else Modifier)
                .onFocusChanged { focused = it.isFocused }
                .semantics { contentDescription = section.label(); if (selected) this.selected = true; testTag = "strip-${section.name}" }
                .dpadClickable { onSelect(section) }
                .clip(JShapes.StripItem)
                .background(
                    when {
                        focused -> JColors.Focus
                        selected -> JColors.Selected
                        else -> Color.Transparent
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            val tint = when {
                focused -> JColors.OnFocus
                selected -> JColors.Text
                else -> JColors.Muted.copy(alpha = 0.58f)
            }
            if (section == Section.NowPlaying && playing) {
                PlayingBars(if (focused) JColors.OnFocus else JColors.Accent, height = 12.dp)
            } else {
                Icon(section.icon(), null, Modifier.size(14.dp), tint = tint)
            }
        }
    }
}

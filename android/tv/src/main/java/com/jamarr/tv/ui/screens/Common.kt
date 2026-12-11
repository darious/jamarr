package com.jamarr.tv.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.jamarr.tv.presentation.Load
import com.jamarr.tv.ui.components.EmptyNote
import com.jamarr.tv.ui.components.ErrorNote
import com.jamarr.tv.ui.components.FocusMemory
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens

/** A screen's title block: optional pink label, the title, an optional second line, and chips on the right. */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    sub: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(start = JDimens.ContentStart, end = JDimens.ContentEnd, top = JDimens.ContentTop),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            if (label != null) Text(label.uppercase(), style = J.type.label, color = JColors.AccentText)
            Text(title, style = J.type.screenTitle, color = JColors.Text)
            if (sub != null) Text(sub, style = J.type.body, color = JColors.Muted, modifier = Modifier.padding(top = 2.dp))
        }
        trailing()
    }
}

/** Loading / failed / ready for a [Load]. */
@Composable
fun <T> LoadContent(state: Load<T>, onRetry: () -> Unit, modifier: Modifier = Modifier, ready: @Composable (T) -> Unit) {
    when (state) {
        Load.Loading -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { EmptyNote("Loading…") }
        is Load.Failed -> Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ErrorNote(state.message, onRetry) }
        is Load.Ready -> ready(state.value)
    }
}

/**
 * Puts focus back where it was when the user returns to a screen (Back), or on [first] the first time. Call once
 * the content is composed.
 */
@Composable
fun RestoreFocus(memory: FocusMemory, first: FocusRequester, key: Any?) {
    LaunchedEffect(key) {
        if (key == null) return@LaunchedEffect
        if (!memory.restore()) first.requestFocusWhenReady()
    }
}

package com.jamarr.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JShapes

/** "4:12" from seconds. */
fun formatDuration(seconds: Double?): String {
    val s = seconds?.toLong() ?: return ""
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** "51 min" / "2 h 51 min" from seconds. */
fun formatLength(seconds: Double?): String {
    val m = ((seconds ?: 0.0) / 60).toLong()
    return if (m >= 60) "${m / 60} h ${m % 60} min" else "$m min"
}

/** The pink equaliser shown in place of the playing track's number. */
@Composable
fun PlayingBars(color: androidx.compose.ui.graphics.Color = JColors.Accent, height: Dp = 9.dp) {
    Row(Modifier.height(height), horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalAlignment = Alignment.Bottom) {
        for (f in listOf(0.55f, 1f, 0.4f)) Box(Modifier.width(2.dp).height(height * f).clip(JShapes.Badge).background(color))
    }
}

/**
 * A track list row (64 px): number (or the playing bars), optional picture, title and second line, then [trailing]
 * columns (plays, time). Focused = solid white; [playing] = pink title; [dim] = not playable (not in the library).
 */
@Composable
fun TrackRow(
    number: String?,
    title: String,
    sub: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artSha1: String? = null,
    artKey: String = title,
    playing: Boolean = false,
    dim: Boolean = false,
    trailing: List<String> = emptyList(),
    trailingWidths: List<Dp> = emptyList(),
    onLongClick: (() -> Unit)? = null,
    height: Dp = 32.dp,
    numberWidth: Dp = 15.dp,
) {
    val artPx = with(LocalDensity.current) { 24.dp.roundToPx() }
    FocusSurface(
        onClick,
        modifier.fillMaxWidth().height(height).semantics { contentDescription = title }.then(if (dim) Modifier.alpha(0.42f) else Modifier),
        onLongClick = onLongClick,
        // The remote's Play key on a track does what OK does: play from here.
        onPlay = if (dim) null else onClick,
        contentPadding = PaddingValues(horizontal = 10.dp),
    ) { focused ->
        val main = when {
            focused -> JColors.OnFocus
            playing -> JColors.AccentText
            else -> JColors.Text
        }
        if (number != null || playing) {
            Box(Modifier.width(numberWidth), contentAlignment = Alignment.CenterEnd) {
                if (playing) PlayingBars(if (focused) JColors.OnFocus else JColors.Accent)
                else Text(number.orEmpty(), style = J.type.body, color = secondaryColor(focused), textAlign = TextAlign.End)
            }
            Box(Modifier.width(10.dp))
        }
        if (artSha1 != null) {
            ArtImage(artSha1, artKey, artPx, Modifier.size(24.dp).clip(JShapes.Badge))
            Box(Modifier.width(9.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = J.type.cardTitle, color = main, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) {
                Text(sub, style = J.type.meta, color = secondaryColor(focused), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing.forEachIndexed { i, t ->
            Text(
                t, style = J.type.meta.copy(fontSize = J.type.body.fontSize * 0.95f), color = secondaryColor(focused),
                textAlign = TextAlign.End, maxLines = 1,
                modifier = Modifier.width(trailingWidths.getOrElse(i) { 36.dp }),
            )
        }
    }
}

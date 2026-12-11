package com.jamarr.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Text
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JShapes

/*
 * Rows, buttons, chips and tabs with the canvas's one focus treatment for non-card elements:
 * focused = solid white with dark text (and a pink glow); selected-but-not-focused = white 12 % fill or a pink
 * underline.
 */

/**
 * A focusable, clickable surface. [content] is drawn with LocalContentColor set for the state and receives
 * whether it is focused.
 */
@Composable
fun FocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = JShapes.Row,
    selected: Boolean = false,
    idleColor: Color = Color.Transparent,
    selectedColor: Color = JColors.Selected,
    /** Pink underline when selected and not focused (tabs). */
    underline: Boolean = false,
    /** Grow and glow when focused (buttons); list rows stay put. */
    lift: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    /** The remote's Play/Pause key on this element (play it now); null leaves the key to the player. */
    onPlay: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable RowScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val fill = when {
        focused -> JColors.Focus
        selected && !underline -> selectedColor
        else -> idleColor
    }
    Row(
        modifier
            .onFocusChanged { focused = it.isFocused }
            .semantics { if (selected) this.selected = true; role = Role.Button }
            .dpadClickable(onLongClick, onPlay, onClick)
            .then(if (focused && lift) Modifier.scale(1.04f).shadow(10.dp, shape, ambientColor = JColors.Glow, spotColor = JColors.Glow) else Modifier)
            .clip(shape)
            .background(fill)
            .then(if (selected && underline && !focused) Modifier.drawBehind {
                val h = 1.5.dp.toPx()
                drawRect(JColors.Accent, topLeft = Offset(0f, size.height - h), size = Size(size.width, h))
            } else Modifier)
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides if (focused) JColors.OnFocus else JColors.Text) {
            content(focused)
        }
    }
}

/** Secondary text colour for a row's state. */
fun secondaryColor(focused: Boolean): Color = if (focused) JColors.OnFocusMuted else JColors.Muted

/** A filled pill button (Play, Shuffle, Add all to queue). [primary] = pink when not focused. */
@Composable
fun PillButton(
    text: String?,
    icon: ImageVector?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    contentDescription: String? = text,
    tint: Color? = null,
) {
    FocusSurface(
        onClick,
        modifier.height(26.dp).semantics { if (contentDescription != null) this.contentDescription = contentDescription },
        shape = JShapes.Pill, idleColor = if (primary) JColors.Accent else JColors.Chip, lift = true,
        contentPadding = if (text == null) PaddingValues(0.dp) else PaddingValues(horizontal = 12.dp),
    ) { focused ->
        val color = if (focused) JColors.OnFocus else tint ?: JColors.Text
        if (text == null) {
            Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                if (icon != null) Icon(icon, null, Modifier.size(11.dp), tint = color)
            }
        } else {
            if (icon != null) {
                Icon(icon, null, Modifier.size(10.dp), tint = color)
                Box(Modifier.width(5.dp))
            }
            Text(text, style = J.type.button, color = color, maxLines = 1)
        }
    }
}

/** A filter / sort chip (44 px tall). Selected = pink tint and border. */
@Composable
fun Chip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, trailing: ImageVector? = null) {
    FocusSurface(
        onClick, modifier.height(22.dp), shape = JShapes.Pill, selected = selected,
        idleColor = JColors.Chip, selectedColor = Color(0x29FF006E),
        contentPadding = PaddingValues(horizontal = 11.dp),
    ) { focused ->
        val color = when {
            focused -> JColors.OnFocus
            selected -> JColors.Text
            else -> JColors.Muted
        }
        Text(text, style = J.type.button.copy(fontSize = J.type.button.fontSize * 0.95f), color = color, maxLines = 1)
        if (trailing != null) {
            Box(Modifier.width(4.dp))
            Icon(trailing, null, Modifier.size(9.dp), tint = color)
        }
    }
}

/** A text tab with a pink underline when selected (Artist page, Library). */
@Composable
fun Tab(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null) {
    FocusSurface(
        onClick, modifier, shape = JShapes.Badge, selected = selected, underline = true,
        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 3.dp),
    ) { focused ->
        val color = when {
            focused -> JColors.OnFocus
            selected -> JColors.Text
            else -> JColors.Subtle.copy(alpha = 0.75f)
        }
        Text(text, style = J.type.button.copy(fontSize = J.type.button.fontSize * 1.1f), color = color, maxLines = 1)
        if (count != null) {
            Box(Modifier.width(4.dp))
            Text(count.toString(), style = J.type.meta, color = if (focused) JColors.OnFocusMuted else JColors.Subtle)
        }
    }
}

/** Upper-case section label (15 px bold, 2 px tracking). */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, color: Color = JColors.Subtle) {
    Text(text.uppercase(), style = J.type.label, color = color, modifier = modifier)
}

/** Round icon button (player controls). */
@Composable
fun RoundButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    iconSize: Dp = 14.dp,
    idleColor: Color = Color.Transparent,
    tint: Color = JColors.Text,
) {
    FocusSurface(
        onClick, modifier.size(size).semantics { this.contentDescription = contentDescription },
        shape = JShapes.Round, idleColor = idleColor, lift = true,
    ) { focused ->
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(iconSize), tint = if (focused) JColors.OnFocus else tint)
        }
    }
}

/** A small badge on a picture (FLAC 24/96, NOT IN LIBRARY). */
@Composable
fun Badge(text: String, modifier: Modifier = Modifier, fill: Color = JColors.Badge, color: Color = JColors.Text) {
    Text(
        text, style = J.type.badge, color = color, maxLines = 1, overflow = TextOverflow.Clip,
        modifier = modifier.clip(JShapes.Badge).background(fill).padding(horizontal = 4.dp, vertical = 1.5.dp),
    )
}

/** A quality badge with a pink outline ("FLAC 24/96"). */
@Composable
fun QualityBadge(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = J.type.badge, color = JColors.AccentText, maxLines = 1,
        modifier = modifier
            .drawBehind {
                drawRoundRect(
                    JColors.AccentText,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.75.dp.toPx()),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
                )
            }
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
    )
}

/** A centred note for empty and loading states. */
@Composable
fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(80.dp), contentAlignment = Alignment.Center) {
        Text(text, style = J.type.body, color = JColors.Muted)
    }
}

/** A failure with a retry button. */
@Composable
fun ErrorNote(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(message, style = J.type.body, color = JColors.Muted)
        PillButton("Try again", null, onRetry)
    }
}

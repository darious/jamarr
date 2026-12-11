package com.jamarr.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens
import com.jamarr.tv.ui.theme.JShapes

/*
 * Cards: square album art (radius 10 px) and round artist pictures. The focused card grows 1.05× from its top
 * (album) or centre (artist), gets a 4 px white ring and a pink glow; its text moves down with it.
 */

/** The focusable picture of a card, with the canvas's focus treatment. */
@Composable
private fun FocusPicture(
    size: Dp,
    shape: Shape,
    label: String,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    onFocus: () -> Unit,
    origin: TransformOrigin,
    modifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier.size(size)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() }
            .semantics { contentDescription = label }
            .dpadClickable(onLongClick, onPlay, onClick)
            .graphicsLayer {
                val s = if (focused) JDimens.FocusScale else 1f
                scaleX = s; scaleY = s; transformOrigin = origin
            }
            .then(if (focused) Modifier.shadow(14.dp, shape, ambientColor = JColors.Glow, spotColor = JColors.Glow) else Modifier)
            .clip(shape),
    ) {
        content()
        if (focused) Box(Modifier.matchParentSize().border(JDimens.Ring, JColors.Focus, shape))
    }
}

/** How far a focused card's text moves down: the picture grows 5 % downwards from its top edge. */
@Composable
private fun focusDrop(size: Dp): Int = with(LocalDensity.current) { (size * (JDimens.FocusScale - 1f)).roundToPx() }

/**
 * An album card: art, title, one meta line. [badge] sits on the art bottom-left ("24/96", "NOT IN LIBRARY");
 * [dim] greys it (charts: not in the library).
 */
@Composable
fun AlbumTile(
    title: String,
    sub: String?,
    artSha1: String?,
    key: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = JDimens.Card,
    badge: String? = null,
    dim: Boolean = false,
    onFocus: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    above: (@Composable () -> Unit)? = null,
    /** Goes on the focusable picture: focus memory, focus requesters. */
    focusModifier: Modifier = Modifier,
    /** The remote's Play/Pause key on this card. */
    onPlay: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val px = with(LocalDensity.current) { size.roundToPx() }
    val drop = focusDrop(size)
    Column(modifier.width(size).onFocusChanged { focused = it.hasFocus }) {
        FocusPicture(size, JShapes.Art, title, onClick, onLongClick, onFocus, TransformOrigin(0.5f, 0f), focusModifier, onPlay) {
            ArtImage(artSha1, key, px, Modifier.fillMaxSize().then(if (dim && !focused) Modifier.alpha(0.45f) else Modifier))
            if (badge != null) Badge(badge, Modifier.align(Alignment.BottomStart).padding(5.dp))
        }
        Column(Modifier.offset { IntOffset(0, if (focused) drop else 0) }.padding(top = 5.dp)) {
            if (above != null) above()
            Text(
                title, style = J.type.cardTitle, color = if (dim && !focused) JColors.Muted else JColors.Text,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (!sub.isNullOrBlank()) {
                Text(sub, style = J.type.meta, color = JColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** An artist card: a round picture, the name centred under it, an optional second line. */
@Composable
fun ArtistTile(
    name: String,
    sub: String?,
    artSha1: String?,
    key: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = JDimens.ArtistPic,
    onFocus: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    focusModifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    Column(modifier.width(size + 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FocusPicture(size, JShapes.Round, name, onClick, onLongClick, onFocus, TransformOrigin.Center, focusModifier, onPlay) {
            ArtImage(artSha1, key, px, Modifier.fillMaxSize())
        }
        Text(
            name, style = J.type.cardTitle, color = JColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 7.dp),
        )
        if (!sub.isNullOrBlank()) {
            Text(sub, style = J.type.meta, color = JColors.Muted, maxLines = 1, textAlign = TextAlign.Center)
        }
    }
}

/** A playlist card: the web's 2×2 collage of album art (one picture fills it when there are fewer than four). */
@Composable
fun PlaylistTile(
    name: String,
    sub: String?,
    thumbnails: List<String>,
    key: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = JDimens.Card,
    onFocus: () -> Unit = {},
    focusModifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val drop = focusDrop(size)
    Column(modifier.width(size).onFocusChanged { focused = it.hasFocus }) {
        FocusPicture(size, JShapes.Art, name, onClick, null, onFocus, TransformOrigin(0.5f, 0f), focusModifier, onPlay) {
            Collage(thumbnails, key, size)
        }
        Column(Modifier.offset { IntOffset(0, if (focused) drop else 0) }.padding(top = 5.dp)) {
            Text(name, style = J.type.cardTitle, color = JColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!sub.isNullOrBlank()) Text(sub, style = J.type.meta, color = JColors.Muted, maxLines = 1)
        }
    }
}

/** 2×2 album-art collage (playlists), or the one picture there is. */
@Composable
fun Collage(thumbnails: List<String>, key: String, size: Dp, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    if (thumbnails.size < 4) {
        ArtImage(thumbnails.firstOrNull(), key, px, modifier.fillMaxSize())
        return
    }
    Column(modifier.fillMaxSize()) {
        for (row in 0..1) {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                for (col in 0..1) {
                    val i = row * 2 + col
                    ArtImage(thumbnails[i], "$key/$i", px / 2, Modifier.weight(1f).fillMaxSize())
                }
            }
        }
    }
}

/** A grey square standing in for a card while a page loads. */
@Composable
fun CardPlaceholder(size: Dp = JDimens.Card, round: Boolean = false) {
    Column(Modifier.width(size)) {
        Box(Modifier.size(size).clip(if (round) JShapes.Round else JShapes.Art).background(JColors.Chip))
        Box(Modifier.padding(top = 7.dp).size(size * 0.7f, 8.dp).clip(JShapes.Badge).background(JColors.Chip))
        Box(Modifier.padding(top = 4.dp).height(6.dp).width(size * 0.45f).clip(JShapes.Badge).background(JColors.Chip))
    }
}

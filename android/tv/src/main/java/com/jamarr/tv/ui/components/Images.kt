package com.jamarr.tv.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import com.jamarr.tv.LocalArt

/*
 * Album art and artist pictures. Coil sizes each request from the layout (ContentScale.Crop) and the server is
 * asked for a matching size (`max_size`), so a 240 px card never decodes a 1500 px cover. Until a picture arrives a
 * flat tint (picked from its key) shows, and nothing is drawn under it once it is there; cards don't crossfade, to
 * keep the TV's GPU work per frame small. With no picture at all, the canvas's gradient placeholders stand in.
 */

private val tints = listOf(
    Color(0xFF2A1020), Color(0xFF10262A), Color(0xFF2E2214), Color(0xFF1C1535),
    Color(0xFF16271A), Color(0xFF2C1610), Color(0xFF111D33), Color(0xFF2A1A24),
)

private val gradients: List<Brush> = listOf(
    Brush.linearGradient(listOf(Color(0xFFFF51A1), Color(0xFF4D0023), Color(0xFF140A1F))),
    Brush.linearGradient(listOf(Color(0xFF3FD0C9), Color(0xFF0B2E33), Color(0xFF070F14))),
    Brush.linearGradient(listOf(Color(0xFFF5B841), Color(0xFF3D2410), Color(0xFF120B06))),
    Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFF24164A), Color(0xFF0A0816))),
    Brush.linearGradient(listOf(Color(0xFF9BE15D), Color(0xFF18301A), Color(0xFF080F09))),
    Brush.linearGradient(listOf(Color(0xFFFF7A59), Color(0xFF3A1410), Color(0xFF100606))),
    Brush.linearGradient(listOf(Color(0xFF3B82F6), Color(0xFF102040), Color(0xFF060A14))),
    Brush.linearGradient(listOf(Color(0xFFFFB4C8), Color(0xFF3A1A2A), Color(0xFF100810))),
)

fun placeholderTint(key: String): Color = tints[Math.floorMod(key.hashCode(), tints.size)]
fun placeholderBrush(key: String): Brush = gradients[Math.floorMod(key.hashCode(), gradients.size)]

/**
 * A picture filling [modifier] (clip it there): [sha1] is the server's artwork hash, [key] picks the placeholder.
 * [sizePx] is the size asked of the server (the longest edge the picture is shown at, in px).
 */
@Composable
fun ArtImage(
    sha1: String?,
    key: String,
    sizePx: Int,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    crossfadeMs: Int = 0,
) {
    val url = LocalArt.current.url(sha1, sizePx)
    if (url == null) {
        Box(modifier.background(placeholderBrush(key)))
        return
    }
    // Read only while drawing: the state change redraws, it doesn't recompose.
    val loaded = remember(url) { mutableStateOf(false) }
    val tint = placeholderTint(key)
    val context = LocalPlatformContext.current
    val request = remember(url, crossfadeMs) {
        ImageRequest.Builder(context).data(url).precision(Precision.EXACT).apply {
            if (crossfadeMs > 0) crossfade(crossfadeMs)
        }.build()
    }
    AsyncImage(
        request, contentDescription,
        modifier.drawBehind { if (!loaded.value) drawRect(tint) },
        contentScale = ContentScale.Crop,
        onState = { loaded.value = it is AsyncImagePainter.State.Success },
    )
}

/**
 * Starts loading the pictures of cards just past the focused one, decoded at the card's size, so they are in memory
 * when focus gets there. Each hash is requested once per [seen] set.
 */
fun prefetchArt(context: coil3.PlatformContext, art: com.jamarr.tv.ArtUrls, sha1s: List<String?>, sizePx: Int, seen: MutableSet<String>) {
    val loader = coil3.SingletonImageLoader.get(context)
    for (sha in sha1s) {
        if (sha.isNullOrBlank() || !seen.add(sha)) continue
        val url = art.url(sha, sizePx) ?: continue
        loader.enqueue(ImageRequest.Builder(context).data(url).size(sizePx, sizePx).precision(Precision.EXACT).build())
    }
}

package com.jamarr.tv.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/*
 * The canvas's line icons (24×24 viewBox, round caps), drawn in the tint the caller passes to Icon(). Built once,
 * lazily.
 */

private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r} ${cy}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0z"

private fun stroked(name: String, width: Float, vararg paths: String) = ImageVector.Builder(
    name, 24.dp, 24.dp, 24f, 24f,
).apply {
    paths.forEach {
        addPath(
            pathData = addPathNodes(it), stroke = SolidColor(Color.Black), strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
    }
}.build()

private fun filled(name: String, vararg paths: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
    paths.forEach { addPath(pathData = addPathNodes(it), fill = SolidColor(Color.Black)) }
}.build()

object JIcons {
    val Search by lazy { stroked("Search", 2f, circle(11f, 11f, 7f), "M20 20l-4-4") }
    val Home by lazy { stroked("Home", 2f, "M3 11l9-7 9 7M5 10v10h5v-6h4v6h5V10") }
    val Artists by lazy { stroked("Artists", 2f, "M12 3a3 3 0 0 0-3 3v6a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5 11a7 7 0 0 0 14 0M12 18v3") }
    val Albums by lazy { stroked("Albums", 2f, circle(12f, 12f, 9f), circle(12f, 12f, 2.5f)) }
    val Playlists by lazy { stroked("Playlists", 2f, "M4 6h10M4 11h10M4 16h6M17 17V6l4-1", circle(15f, 17f, 2f)) }
    val History by lazy { stroked("History", 2f, "M3 12a9 9 0 1 0 3-6.7M3 4v4h4M12 7v5l3 2") }
    val Charts by lazy { stroked("Charts", 2.2f, "M5 20V11M12 20V4M19 20v-6M3 20h18") }
    val Settings by lazy { stroked("Settings", 2f, "M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1M15 4v4M9 10v4M17 16v4") }
    val Mic by lazy { Artists }
    val Clock by lazy { stroked("Recent", 2f, "M3 12a9 9 0 1 0 3-6.7M3 4v4h4M12 7v5l3 2") }
    val Shuffle by lazy { stroked("Shuffle", 2f, "M16 3h5v5M4 20L21 3M21 16v5h-5M15 15l6 6M4 4l5 5") }
    val Repeat by lazy { stroked("Repeat", 2f, "M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3") }
    val RepeatOne by lazy { stroked("Repeat one", 2f, "M17 2l4 4-4 4M3 11V9a3 3 0 0 1 3-3h15M7 22l-4-4 4-4M21 13v2a3 3 0 0 1-3 3H3M11 10l1.5-1v6") }
    val AddToQueue by lazy { stroked("Add to queue", 2f, "M4 6h12M4 12h12M4 18h7M18 15v6M15 18h6") }
    val PlayNext by lazy { stroked("Play next", 2f, "M4 6h12M4 12h8M15 15l3 3 3-3M18 9v9") }
    val ChevronDown by lazy { stroked("More", 2.4f, "M6 9l6 6 6-6") }
    val ChevronRight by lazy { stroked("Open", 2.4f, "M9 6l6 6-6 6") }
    val Disc by lazy { Albums }
    val Check by lazy { stroked("Done", 2.4f, "M5 12l5 5 9-10") }
    val Play by lazy { filled("Play", "M7 4l13 8-13 8z") }
    val Pause by lazy { filled("Pause", "M6 4h4v16H6zM14 4h4v16h-4z") }
    val Stop by lazy { filled("Stop", "M6 6h12v12H6z") }
    val Next by lazy { filled("Next", "M15.5 5H18v14h-2.5zM4 5v14l11-7z") }
    val Previous by lazy { filled("Previous", "M6 5h2.5v14H6zM20 5v14L9 12z") }
    val Heart by lazy { filled("Favourite", "M12 21s-8-5.2-8-11a4.5 4.5 0 0 1 8-2.8A4.5 4.5 0 0 1 20 10c0 5.8-8 11-8 11z") }
    val HeartOutline by lazy { stroked("Favourite", 2f, "M12 21s-8-5.2-8-11a4.5 4.5 0 0 1 8-2.8A4.5 4.5 0 0 1 20 10c0 5.8-8 11-8 11z") }
    val More by lazy { filled("More", circle(5f, 12f, 2f), circle(12f, 12f, 2f), circle(19f, 12f, 2f)) }
}

package com.jamarr.tv.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp

/*
 * How lists scroll to keep the focused element in view (the design canvas). Provided with
 * LocalBringIntoViewSpec around the list it applies to; lists nested inside provide their own.
 */

/**
 * Vertical pages of rows (Home, Artist): the focused row stays at a fixed height. The focused card's top is
 * placed [header] below the list's top, where [header] is the row title plus its gap, so the row title sits at the
 * list's top edge.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberPinnedRowSpec(header: Dp): BringIntoViewSpec {
    val px = with(LocalDensity.current) { header.toPx() }
    return remember(px) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - px
        }
    }
}

/**
 * Sideways rows and grids: scroll only when the focused element would leave the window between [leading] and
 * [trailing] (from the start / end edges), then by just enough. Keeps the 7th card peeking on Home.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberEdgeSpec(leading: Dp, trailing: Dp): BringIntoViewSpec {
    val density = LocalDensity.current
    val lead = with(density) { leading.toPx() }
    val trail = with(density) { trailing.toPx() }
    return remember(lead, trail) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val end = containerSize - trail
                return when {
                    offset < lead -> offset - lead
                    offset + size > end -> minOf(offset + size - end, offset - lead)
                    else -> 0f
                }
            }
        }
    }
}

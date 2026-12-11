package com.jamarr.tv.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.runtime.remember
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JDimens

/**
 * One sideways row of a vertical page: its title, then cards. Left/Right move along it with the next card peeking;
 * coming back to the row returns to the card that had focus. Drawn as an offscreen layer: Compose redraws the whole
 * window every frame, so a row that isn't moving is one cached texture (PipeShack's BRAVIA measurements).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CardRow(
    title: String?,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit,
) {
    Column(
        modifier.testTag("card-row").graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (title != null) {
            Text(
                title, style = J.type.rowTitle, color = JColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = JDimens.ContentStart, end = JDimens.ContentEnd),
            )
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides rememberEdgeSpec(JDimens.ContentStart, JDimens.ContentEnd)) {
            LazyRow(
                Modifier.fillMaxWidth().focusRestorer(),
                // When the page prefetches this row (the next one down), compose every card that will show, not just
                // the first two, so moving down doesn't compose the rest in that frame.
                state = rememberLazyListState(prefetchStrategy = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 8) }),
                contentPadding = PaddingValues(start = JDimens.ContentStart, end = JDimens.ContentEnd, top = 2.dp, bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(JDimens.CardGap),
                content = content,
            )
        }
    }
}

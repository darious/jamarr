package com.jamarr.tv.ui.screens

import android.os.Build
import android.view.KeyEvent as NativeKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.tv.material3.Text
import com.jamarr.tv.LocalContainer
import com.jamarr.tv.ui.app.LocalActions
import com.jamarr.tv.ui.app.TrackMenuTarget
import com.jamarr.tv.ui.components.ArtImage
import com.jamarr.tv.ui.components.Badge
import com.jamarr.tv.ui.components.FocusSurface
import com.jamarr.tv.ui.components.JIcons
import com.jamarr.tv.ui.components.PillButton
import com.jamarr.tv.ui.components.RoundButton
import com.jamarr.tv.ui.components.SectionLabel
import com.jamarr.tv.ui.components.TrackRow
import com.jamarr.tv.ui.components.code
import com.jamarr.tv.ui.components.formatDuration
import com.jamarr.tv.ui.components.requestFocusWhenReady
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors
import com.jamarr.tv.ui.theme.JShapes
import kotlinx.coroutines.delay

/**
 * Now Playing: the cover on a blurred copy of itself, title, artist, album, the stream's quality, a progress bar
 * (focus it and Left/Right seek 10 s), the transport controls (focus starts on play/pause), Up next and the queue.
 * The cover drifts slowly so a long album doesn't mark the screen, and the screen stays on while music plays here.
 * Stop ends playback and clears the queue. Back returns to where you were.
 */
@Composable
fun NowPlayingScreen() {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val player = c.player
    val state by player.state.collectAsStateWithLifecycle()
    val labels by c.nowPlayingLabels.collectAsStateWithLifecycle()
    val playButton = remember { FocusRequester() }
    var showQueue by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { playButton.requestFocusWhenReady() }
    LaunchedEffect(Unit) { while (true) { position = player.positionMs(); delay(500L) } }
    // While music plays, Now Playing stays on screen instead of the TV's screensaver (the cover drifts against
    // burn-in); paused, or on any other screen, the screensaver comes as usual.
    val view = LocalView.current
    DisposableEffect(state.isPlaying) {
        view.keepScreenOn = state.isPlaying
        onDispose { view.keepScreenOn = false }
    }

    val track = state.current
    if (track == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Nothing is playing", style = J.type.screenTitle, color = JColors.Text)
                PillButton("Back", null, { actions.navigator.back() }, modifier = Modifier.focusRequester(playButton))
            }
        }
        return
    }

    val drift = rememberInfiniteTransition(label = "drift")
    val dx by drift.animateFloat(-6f, 6f, infiniteRepeatable(tween(47_000, easing = LinearEasing), RepeatMode.Reverse), label = "dx")
    val dy by drift.animateFloat(-5f, 5f, infiniteRepeatable(tween(61_000, easing = LinearEasing), RepeatMode.Reverse), label = "dy")

    Box(Modifier.fillMaxSize().testTag("now-playing")) {
        ArtImage(
            track.artSha1, track.album ?: track.title, 160,
            Modifier.fillMaxSize().graphicsLayer { alpha = 0.85f }.then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(40.dp) else Modifier),
        )
        Box(Modifier.fillMaxSize().background(Color(0xB30F1119)))

        Row(Modifier.align(Alignment.TopEnd).padding(top = 26.dp, end = 36.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(5.dp).clip(JShapes.Round).background(JColors.Positive))
            Text("Reported to Jamarr", style = J.type.button, color = JColors.Muted, modifier = Modifier.padding(start = 6.dp))
        }

        Row(Modifier.fillMaxWidth().padding(start = 90.dp, end = 80.dp, top = 100.dp), verticalAlignment = Alignment.Top) {
            val px = with(LocalDensity.current) { 300.dp.roundToPx() }
            ArtImage(
                track.artSha1, track.album ?: track.title, px,
                Modifier.offset { IntOffset(dx.dp.roundToPx(), dy.dp.roundToPx()) }.size(300.dp).shadow(40.dp, JShapes.ArtLarge).clip(JShapes.ArtLarge),
                crossfadeMs = 300,
            )
            Column(Modifier.padding(start = 50.dp, top = 16.dp).weight(1f)) {
                SectionLabel("Now playing · track ${state.index + 1} of ${state.queue.size}", color = JColors.AccentText)
                Text(track.title, style = J.type.hero.copy(fontSize = J.type.hero.fontSize * 1.14f), color = JColors.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                if (track.artist != null) {
                    FocusSurface(
                        { actions.openArtist(null, track.artist) }, Modifier.padding(top = 5.dp), shape = JShapes.Badge,
                        contentPadding = PaddingValues(horizontal = 2.dp),
                    ) { focused ->
                        Text(track.artist, style = J.type.rowTitle.copy(fontSize = J.type.rowTitle.fontSize * 1.1f), color = if (focused) JColors.OnFocus else JColors.Text)
                    }
                }
                if (track.album != null) {
                    FocusSurface(
                        { actions.openAlbum(track.releaseMbid, track.album, track.artist) }, Modifier.padding(top = 2.dp), shape = JShapes.Badge,
                        contentPadding = PaddingValues(horizontal = 2.dp),
                    ) { focused ->
                        Text(track.album, style = J.type.body.copy(fontSize = J.type.body.fontSize * 1.15f), color = if (focused) JColors.OnFocus else JColors.Muted)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = 11.dp)) {
                    labels?.let { l ->
                        Badge(l.originalQualityLabel, fill = Color(0x38FF006E))
                        if (l.quality != "original") Badge("Streaming ${l.qualityLabel}", fill = Color(0x1AFFFFFF))
                    }
                }
                ProgressBar(position, state.durationMs, onSeek = player::seekBy, modifier = Modifier.padding(top = 24.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp), modifier = Modifier.padding(top = 13.dp)) {
                    RoundButton(JIcons.Shuffle, if (state.shuffle) "Shuffle on" else "Shuffle off", player::toggleShuffle, tint = if (state.shuffle) JColors.AccentText else JColors.Text)
                    RoundButton(JIcons.Previous, "Previous", player::previous, iconSize = 16.dp)
                    RoundButton(
                        if (state.isPlaying) JIcons.Pause else JIcons.Play, if (state.isPlaying) "Pause" else "Play", player::playPause,
                        size = 46.dp, iconSize = 18.dp, idleColor = JColors.Text.copy(alpha = 0.12f), modifier = Modifier.focusRequester(playButton),
                    )
                    RoundButton(JIcons.Next, "Next", player::next, iconSize = 16.dp)
                    RoundButton(
                        if (state.repeatMode == Player.REPEAT_MODE_ONE) JIcons.RepeatOne else JIcons.Repeat,
                        when (state.repeatMode) { Player.REPEAT_MODE_ONE -> "Repeat one"; Player.REPEAT_MODE_ALL -> "Repeat all"; else -> "Repeat off" },
                        player::cycleRepeat, tint = if (state.repeatMode != Player.REPEAT_MODE_OFF) JColors.AccentText else JColors.Text,
                    )
                    RoundButton(JIcons.Stop, "Stop", { player.stop(); actions.navigator.back() })
                    Box(Modifier.weight(1f))
                    RoundButton(JIcons.More, "Track menu", { actions.openMenu(TrackMenuTarget(track)) })
                }
            }
        }

        UpNext(state.upNext.take(3), state.queue.size, Modifier.align(Alignment.BottomStart).padding(start = 90.dp, end = 80.dp, bottom = 30.dp),
            onPick = { offset -> player.skipTo(state.index + 1 + offset) }, onQueue = { showQueue = true })

        if (showQueue) QueuePanel(state.queue.map { it.title to it.artist }, state.index, onPick = { i -> player.skipTo(i) }, onClose = { showQueue = false })
    }
}

/** The progress bar; focused, Left/Right seek 10 s. */
@Composable
private fun ProgressBar(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val fraction = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(
        modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = "Position. Left and right seek." }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.code) {
                    NativeKeyEvent.KEYCODE_DPAD_LEFT -> { onSeek(-10_000L); true }
                    NativeKeyEvent.KEYCODE_DPAD_RIGHT -> { onSeek(10_000L); true }
                    else -> false
                }
            }
            .focusable(),
    ) {
        val h = if (focused) 5.dp else 3.dp
        Box(Modifier.fillMaxWidth().height(9.dp), contentAlignment = Alignment.CenterStart) {
            Box(Modifier.fillMaxWidth().height(h).clip(JShapes.Pill).background(JColors.Track))
            Box(Modifier.fillMaxWidth(fraction).height(h).clip(JShapes.Pill).background(JColors.Accent))
            if (focused) {
                Box(Modifier.fillMaxWidth(fraction), contentAlignment = Alignment.CenterEnd) {
                    Box(Modifier.size(9.dp).clip(JShapes.Round).background(JColors.Text))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(formatDuration(positionMs / 1000.0), style = J.type.body, color = JColors.Muted, modifier = Modifier.weight(1f))
            Text(formatDuration(durationMs / 1000.0), style = J.type.body, color = JColors.Muted)
        }
    }
}

@Composable
private fun UpNext(next: List<com.jamarr.tv.player.QueueTrack>, queueSize: Int, modifier: Modifier, onPick: (Int) -> Unit, onQueue: () -> Unit) {
    val px = with(LocalDensity.current) { 32.dp.roundToPx() }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        SectionLabel("Up next", Modifier.width(56.dp))
        if (next.isEmpty()) Text("End of the queue", style = J.type.body, color = JColors.Muted)
        next.forEachIndexed { i, t ->
            FocusSurface({ onPick(i) }, Modifier.width(190.dp), shape = JShapes.Panel, contentPadding = PaddingValues(5.dp)) { focused ->
                ArtImage(t.artSha1, t.album ?: t.title, px, Modifier.size(32.dp).clip(JShapes.Badge))
                Column(Modifier.padding(start = 8.dp)) {
                    Text(t.title, style = J.type.cardTitle, color = if (focused) JColors.OnFocus else JColors.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(t.artist, formatDuration(t.durationSeconds)).joinToString(" · "), style = J.type.meta,
                        color = if (focused) JColors.OnFocusMuted else JColors.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Box(Modifier.weight(1f))
        PillButton("Queue · $queueSize", JIcons.AddToQueue, onQueue)
    }
}

/** The whole queue in a panel on the right; OK plays that track, Back closes. */
@Composable
private fun QueuePanel(items: List<Pair<String, String?>>, current: Int, onPick: (Int) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val first = remember { FocusRequester() }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    LaunchedEffect(Unit) { first.requestFocusWhenReady() }
    Box(Modifier.fillMaxSize().background(Color(0x8C05060A))) {
        Column(Modifier.align(Alignment.CenterEnd).width(320.dp).fillMaxHeight().background(JColors.Raised).padding(horizontal = 14.dp, vertical = 26.dp)) {
            Text("Queue", style = J.type.screenTitle, color = JColors.Text, modifier = Modifier.padding(start = 10.dp, bottom = 10.dp))
            LazyColumn(state = list) {
                itemsIndexed(items) { i, (title, artist) ->
                    TrackRow(
                        (i + 1).toString(), title, artist,
                        onClick = { onPick(i); onClose() },
                        playing = i == current,
                        modifier = if (i == current) Modifier.focusRequester(first) else Modifier,
                    )
                }
            }
        }
    }
}

package com.jamarr.tv.ui.components

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.focusable
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager

/** Android key code of this event (TV remotes send codes Compose's `Key` set does not always name). */
val KeyEvent.code: Int get() = key.nativeKeyCode
val KeyEvent.isDown: Boolean get() = type == KeyEventType.KeyDown
val KeyEvent.isUp: Boolean get() = type == KeyEventType.KeyUp
/** First KeyDown of a press (not an auto-repeat). */
val KeyEvent.isFirstDown: Boolean get() = isDown && nativeKeyEvent.repeatCount == 0

val KeyEvent.isSelect: Boolean
    get() = code == NativeKeyEvent.KEYCODE_DPAD_CENTER || code == NativeKeyEvent.KEYCODE_ENTER ||
        code == NativeKeyEvent.KEYCODE_NUMPAD_ENTER || code == NativeKeyEvent.KEYCODE_BUTTON_A

/**
 * Focusable + OK / long-OK for the D-pad. Click fires on KeyUp; long press fires once when the remote starts
 * auto-repeating the held key (about half a second), and then the KeyUp does not click; the Menu key is a long press
 * too. [onPlay], when set, takes the remote's Play/Pause key (play this item now). Touch is not handled (TV). A modifier node, not `composed`: every card has one, and composed modifiers cost a
 * composition of their own per card.
 */
fun Modifier.dpadClickable(
    onLongClick: (() -> Unit)? = null,
    onPlay: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = this.then(DpadClickElement(onLongClick, onPlay, onClick)).focusable()

private data class DpadClickElement(
    val onLongClick: (() -> Unit)?,
    val onPlay: (() -> Unit)?,
    val onClick: () -> Unit,
) : ModifierNodeElement<DpadClickNode>() {
    override fun create() = DpadClickNode(onLongClick, onPlay, onClick)
    override fun update(node: DpadClickNode) {
        node.onLongClick = onLongClick
        node.onPlay = onPlay
        node.onClick = onClick
    }
}

/** The remote's Play/Pause (or Play) key: with [onPlay] set it plays the focused item instead of toggling the player. */
private val KeyEvent.isPlayKey: Boolean
    get() = code == NativeKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || code == NativeKeyEvent.KEYCODE_MEDIA_PLAY

private class DpadClickNode(
    var onLongClick: (() -> Unit)?,
    var onPlay: (() -> Unit)?,
    var onClick: () -> Unit,
) : Modifier.Node(), KeyInputModifierNode {
    /** A KeyDown for OK reached this node; guards against the KeyUp of a press that began on another screen. */
    private var down = false
    private var longFired = false

    override fun onKeyEvent(event: KeyEvent): Boolean = false

    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        val play = onPlay
        if (play != null && event.isPlayKey) {
            if (event.type == KeyEventType.KeyUp) play()
            return true
        }
        val long = onLongClick
        // the remote's Menu key does what a long OK does
        if (long != null && event.code == NativeKeyEvent.KEYCODE_MENU) {
            if (event.type == KeyEventType.KeyUp) long()
            return true
        }
        if (!event.isSelect) return false
        return when (event.type) {
            KeyEventType.KeyDown -> {
                if (event.nativeKeyEvent.repeatCount == 0) {
                    down = true; longFired = false
                } else if (down && !longFired && long != null) {
                    longFired = true
                    long()
                }
                true
            }
            KeyEventType.KeyUp -> {
                if (down && !longFired) onClick()
                down = false; longFired = false
                true
            }
            else -> false
        }
    }

    override fun onDetach() { down = false; longFired = false }
}

/**
 * Requests focus once the target is attached (lazy list items may need a frame or two to compose).
 * Returns false if it never attached.
 */
suspend fun FocusRequester.requestFocusWhenReady(frames: Int = 8): Boolean {
    repeat(frames) {
        withFrameNanos { }
        if (runCatching { requestFocus() }.getOrDefault(false)) return true
    }
    return false
}

/**
 * Remembers which item of a screen had focus (by key) across navigation, so Back lands where the user left.
 * The key is a plain field, not snapshot state: moving focus doesn't recompose anything. Items mark themselves
 * with [Modifier.focusMemory]; the screen calls [restore] once its content is there.
 */
class FocusMemory internal constructor(var key: String?) {
    val requester = FocusRequester()

    /** Focuses the remembered item; false when there is none (or it isn't composed). */
    suspend fun restore(): Boolean = key != null && requester.requestFocusWhenReady()
}

@androidx.compose.runtime.Composable
fun rememberFocusMemory(): FocusMemory = androidx.compose.runtime.saveable.rememberSaveable(
    saver = androidx.compose.runtime.saveable.Saver<FocusMemory, String>(save = { it.key ?: "" }, restore = { FocusMemory(it.ifEmpty { null }) }),
) { FocusMemory(null) }

/** Marks an item for [memory] under [key]. Equal for equal arguments, so a card given it can still skip recomposition. */
fun Modifier.focusMemory(memory: FocusMemory, key: String): Modifier =
    (if (key == memory.key) this.focusRequester(memory.requester) else this).then(FocusMemoryElement(memory, key))

private data class FocusMemoryElement(val memory: FocusMemory, val key: String) : ModifierNodeElement<FocusMemoryNode>() {
    override fun create() = FocusMemoryNode(memory, key)
    override fun update(node: FocusMemoryNode) { node.memory = memory; node.key = key }
}

private class FocusMemoryNode(var memory: FocusMemory, var key: String) : Modifier.Node(), FocusEventModifierNode {
    override fun onFocusEvent(focusState: FocusState) { if (focusState.isFocused) memory.key = key }
}

/** [FocusRequester.requestFocus] that never throws (the target may not be composed). */
fun FocusRequester.tryFocus(): Boolean = runCatching { requestFocus() }.getOrDefault(false)

/**
 * D-pad behaviour for text fields on TV: the arrows always move focus to the neighbouring control instead of
 * moving the text cursor (editing happens in the system keyboard). [onOk] handles OK (e.g. opening the keyboard).
 */
fun Modifier.tvTextFieldNavigation(onOk: (() -> Unit)? = null): Modifier = composed {
    val focusManager = LocalFocusManager.current
    onPreviewKeyEvent { e ->
        if (onOk != null && e.isSelect) {
            if (e.type == KeyEventType.KeyUp) onOk()
            return@onPreviewKeyEvent true
        }
        val direction = when (e.code) {
            NativeKeyEvent.KEYCODE_DPAD_UP -> FocusDirection.Up
            NativeKeyEvent.KEYCODE_DPAD_DOWN -> FocusDirection.Down
            NativeKeyEvent.KEYCODE_DPAD_LEFT -> FocusDirection.Left
            NativeKeyEvent.KEYCODE_DPAD_RIGHT -> FocusDirection.Right
            else -> return@onPreviewKeyEvent false
        }
        if (e.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
        true
    }
}

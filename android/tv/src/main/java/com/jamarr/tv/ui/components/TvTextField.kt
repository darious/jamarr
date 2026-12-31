package com.jamarr.tv.ui.components

import android.view.KeyEvent as NativeKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.jamarr.tv.ui.theme.J
import com.jamarr.tv.ui.theme.JColors

/**
 * A text field for the remote. Focus only highlights it (solid white); it never raises the keyboard. OK swaps in
 * the editable field and opens the keyboard; the keyboard's action key calls [onDone] and returns to the plain
 * field; Back or a D-pad move ends editing too. While not editing it is just a focusable box showing [value]
 * (or [placeholder]).
 *
 * [testTag] tags the box; the editable field inside is tagged "$testTag-input". Each new [editTrigger] above 0
 * starts editing as OK would (focus, the editable field, the keyboard): for a link that opens a screen to type in.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String = placeholder,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(50),
    height: Dp = 27.dp,
    leadingIcon: ImageVector? = null,
    imeAction: ImeAction = ImeAction.Done,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    testTag: String = "text-field",
    requester: FocusRequester = remember { FocusRequester() },
    editTrigger: Int = 0,
    onDone: (String) -> Unit = {},
) {
    var editing by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val input = remember { FocusRequester() }
    var inputHadFocus by remember { mutableStateOf(false) }
    var refocus by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val highlighted = focused && !editing
    val fill = if (highlighted) JColors.Focus else JColors.Chip
    val textColor = if (highlighted) JColors.OnFocus else JColors.Text
    val hintColor = if (highlighted) JColors.OnFocusMuted else JColors.Muted

    LaunchedEffect(editing) {
        if (editing) {
            input.requestFocusWhenReady()
            keyboard?.show()
        } else {
            keyboard?.hide()
            if (refocus) { refocus = false; requester.requestFocusWhenReady() }
        }
    }

    LaunchedEffect(editTrigger) {
        if (editTrigger <= 0) return@LaunchedEffect
        if (editing) {
            input.requestFocusWhenReady()
            keyboard?.show()
        } else {
            requester.requestFocusWhenReady()
            editing = true
        }
    }

    fun finish(done: Boolean) {
        inputHadFocus = false
        refocus = true
        editing = false
        if (done) onDone(value)
    }

    Row(
        modifier.height(height).clip(shape).background(fill)
            .focusRequester(requester)
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = label }
            .testTag(testTag)
            .then(if (editing) Modifier else Modifier.dpadClickable { editing = true })
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(leadingIcon, null, Modifier.size(11.dp), tint = hintColor)
            Box(Modifier.width(6.dp))
        }
        if (editing) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = J.type.body.copy(color = JColors.Text),
                cursorBrush = SolidColor(JColors.Accent),
                visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(imeAction = imeAction, keyboardType = if (password) KeyboardType.Password else keyboardType, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions { finish(done = true) },
                modifier = Modifier.weight(1f).focusRequester(input).testTag("$testTag-input")
                    // Left by the D-pad: back to the plain field (the keyboard closes with the editor).
                    .onFocusChanged { if (it.isFocused) inputHadFocus = true else if (inputHadFocus) { inputHadFocus = false; editing = false } }
                    .onPreviewKeyEvent { e ->
                        if (e.nativeKeyEvent.keyCode == NativeKeyEvent.KEYCODE_BACK) { if (e.isUp) finish(done = false); true } else false
                    }
                    .tvTextFieldNavigation(),
            )
        } else {
            val shown = when {
                value.isEmpty() -> placeholder
                password -> "•".repeat(value.length)
                else -> value
            }
            Text(shown, style = J.type.body, color = if (value.isEmpty()) hintColor else textColor,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }
}

package com.newoether.agora.ui.chat.bottombar

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange

/** Read the latest layout only on touch. Typing and caret movement need no host recomposition. */
internal class ComposerRefocus {
    var focused = false
    var layout: (() -> TextLayoutResult?)? = null

    fun tapOffset(field: TextFieldState, position: Offset, padding: PaddingValues, scroll: Int): Int? {
        if (!field.selection.collapsed || field.text.isEmpty() || field.composition != null) return null
        val result = layout?.invoke() ?: return null
        // The composer has no output transformation. Use the same shaped layout as Foundation
        // for line breaks, bidi runs and emoji boundaries. Ignore stale layouts during edits.
        if (!result.layoutInput.text.text.contentEquals(field.text)) return null
        val origin = with(result.layoutInput.density) {
            Offset(
                padding.calculateLeftPadding(result.layoutInput.layoutDirection).roundToPx().toFloat(),
                (padding.calculateTopPadding().roundToPx() - scroll).toFloat(),
            )
        }
        return result.getOffsetForPosition(position - origin).takeIf { it in 0..field.text.length }
    }
}

// An ordinary Foundation tap creates a separate cursor-handle window even without a selection.
// During IME startup that window can animate instead of the activity receiving intermediate
// bottom insets. Handle only a simple touch reopening the IME. Once open, let Foundation own
// all taps and handles. Long presses, selection, drags and active composition always stay native.
internal fun Modifier.refocusWithHiddenIme(
    target: ComposerRefocus,
    field: TextFieldState,
    requester: FocusRequester,
    scroll: ScrollState,
    padding: PaddingValues,
    keyboard: SoftwareKeyboardController?,
    imeVisible: Boolean,
): Modifier = pointerInput(target, field, requester, scroll, padding, keyboard, imeVisible) {
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        val hadFocus = target.focused
        if (imeVisible || down.type != PointerType.Touch || (hadFocus && keyboard == null) ||
            !field.selection.collapsed || field.text.isEmpty() || field.composition != null
        ) return@awaitEachGesture
        val scrollStart = scroll.value
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                ?: break
            if (change.id != down.id || change.isConsumed ||
                change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            ) break
            if (!change.pressed) {
                val bounds = Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
                if (!change.changedToUp() || change.position !in bounds ||
                    target.focused != hadFocus || scroll.value != scrollStart
                ) break
                val offset = target.tapOffset(field, change.position, padding, scrollStart) ?: break
                if (!hadFocus && !requester.requestFocus()) break
                if (field.selection.end != offset) field.edit { selection = TextRange(offset) }
                if (hadFocus) keyboard?.show()
                change.consume()
                break
            }
        }
    }
}

package com.newoether.agora.ui.chat.bottombar

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection

/** Read the latest layout only on touch. Typing and caret movement need no host recomposition. */
internal class ComposerRefocus {
    var focused = false
    var layout: (() -> TextLayoutResult?)? = null

    fun atDraftEnd(field: TextFieldState, position: Offset): Boolean {
        if (!field.selection.collapsed || field.selection.end != field.text.length ||
            field.text.isEmpty() || field.composition != null
        ) return false
        val text = layout?.invoke() ?: return false
        val last = text.lineCount - 1
        return text.layoutInput.layoutDirection == LayoutDirection.Ltr &&
            text.layoutInput.text.length == field.text.length &&
            text.getLineForVerticalPosition(position.y) == last &&
            text.getParagraphDirection(field.selection.end) == ResolvedTextDirection.Ltr &&
            position.x > text.getLineRight(last) &&
            text.getOffsetForPosition(position) == field.selection.end
    }
}

// Back can hide the IME while keeping the text field focused. In that case a tap
// in empty space after the unchanged end caret only needs to reopen the keyboard.
// Foundation's normal non-empty tap also creates an Android cursor-handle window.
internal fun Modifier.refocusAtDraftEnd(
    target: ComposerRefocus,
    field: TextFieldState,
    requester: FocusRequester,
    scroll: ScrollState,
    top: Dp,
    keyboard: SoftwareKeyboardController?,
    imeVisible: Boolean,
): Modifier = pointerInput(target, field, requester, scroll, top, keyboard, imeVisible) {
    awaitEachGesture {
        val down = awaitFirstDown(pass = PointerEventPass.Initial)
        val hadFocus = target.focused
        if (down.type != PointerType.Touch || (hadFocus && (imeVisible || keyboard == null))) {
            return@awaitEachGesture
        }
        val padding = Offset(
            (COMPOSER_TEXT_START_INSET - COMPOSER_HOST_SIDE_PADDING).toPx(),
            top.toPx() - scroll.value,
        )
        if (!target.atDraftEnd(field, down.position - padding)) return@awaitEachGesture
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull()
                ?: break
            if (change.id != down.id || change.isConsumed ||
                change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis ||
                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
            ) break
            if (!change.pressed) {
                val bounds = Rect(0f, 0f, size.width.toFloat(), size.height.toFloat())
                if (change.changedToUp() && change.position in bounds &&
                    target.focused == hadFocus && target.atDraftEnd(field, change.position - padding)
                ) {
                    if (hadFocus) {
                        keyboard?.show()
                        change.consume()
                    } else if (requester.requestFocus()) {
                        change.consume()
                    }
                }
                break
            }
        }
    }
}

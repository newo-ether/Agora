package com.newoether.agora.ui.chat

import android.app.Application
import android.view.View
import android.view.WindowInsets
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import com.newoether.agora.ui.chat.bottombar.ChatComposerLayout
import com.newoether.agora.ui.components.clearFocusOnTap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w480dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposerRefocusTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var host: View

    private fun showComposer(field: TextFieldState) {
        compose.setContent {
            MaterialTheme {
                host = LocalView.current
                Box(Modifier.fillMaxSize().testTag("host").clearFocusOnTap()) {
                    ChatComposerLayout(
                        field, remember { FocusRequester() }, {}, false, false, {}, {},
                        controls = {},
                    )
                }
            }
        }
    }

    @Test
    fun typeTwentyBlurAndRefocusBlankTailWithoutPopupThenEditNormally() {
        val field = TextFieldState()
        showComposer(field)
        val input = compose.onNode(hasSetTextAction())
        val draft = "12345678901234567890"
        input.performClick()
        draft.forEach { input.performTextInput(it.toString()) }
        repeat(3) {
            compose.onNodeWithTag("host").performTouchInput { click(bottomCenter - Offset(0f, 10f)) }
            input.assertIsNotFocused()
            input.performTouchInput { click(Offset(width - 80f, centerY)) }
            input.assertIsFocused()
            compose.onAllNodes(isPopup()).assertCountEquals(0)
            compose.runOnIdle {
                assertEquals(draft, field.text.toString())
                assertEquals(draft.length, field.selection.end)
            }
        }
        // The next tap edits with the IME already open, including the native cursor handle.
        compose.runOnIdle {
            host.dispatchApplyWindowInsets(
                WindowInsets.Builder().setVisible(WindowInsets.Type.ime(), true)
                    .setInsets(WindowInsets.Type.ime(), android.graphics.Insets.of(0, 0, 0, 200)).build(),
            )
        }
        compose.waitForIdle()
        input.performTouchInput { click(Offset(36f, centerY)) }
        compose.runOnIdle { assertTrue(field.selection.end < draft.length) }
        compose.onAllNodes(isPopup()).assertCountEquals(1)
    }

    @Test
    fun wrappedEmojiReopensHiddenKeyboardWithoutLosingOrReselectingDraft() {
        val field = TextFieldState()
        var shows = 0
        val keyboard = object : SoftwareKeyboardController {
            override fun show() { shows++ }
            override fun hide() {}
        }
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                    Box(Modifier.fillMaxSize().testTag("host").clearFocusOnTap()) {
                        ChatComposerLayout(
                            field, remember { FocusRequester() }, {}, false, false, {}, {},
                            modifier = Modifier.width(195.dp), controls = {},
                        )
                    }
                }
            }
        }
        val input = compose.onNode(hasSetTextAction())
        input.performClick()
        val emoji = "\uD83D\uDE00"
        repeat(20) { input.performTextInput(emoji) }
        val results = mutableListOf<TextLayoutResult>()
        input.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        assertTrue("Expected wrapped emoji, got ${results.single().size}", results.single().lineCount > 1)
        compose.onNodeWithTag("host").performTouchInput { click(bottomCenter - Offset(0f, 10f)) }
        input.assertIsNotFocused()
        input.performTouchInput { click(Offset(width - 16f, height - 8f)) }
        input.assertIsFocused()
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        // Back can dismiss the IME without changing Compose focus. This host has zero IME inset.
        repeat(3) {
            val before = shows
            input.performTouchInput {
                // Separate IME reopen gestures from native double-tap word selection.
                advanceEventTime(600L)
                click(Offset(width - 16f, height - 8f))
            }
            input.assertIsFocused()
            compose.onAllNodes(isPopup()).assertCountEquals(0)
            compose.runOnIdle {
                assertEquals(before + 1, shows)
                assertEquals(emoji.repeat(20), field.text.toString())
                assertEquals(40, field.selection.end)
            }
        }
        input.performTouchInput {
            advanceEventTime(600L)
            click(Offset(30f, 14f))
        }
        compose.onAllNodes(isPopup()).assertCountEquals(0)
        compose.runOnIdle { assertTrue(field.selection.end < 40 && field.selection.end % 2 == 0) }
    }

    @Test
    fun refocusOnEmojiPlacesCaretWithoutPopupWhileKeyboardIsHidden() {
        val draft = "\uD83D\uDE00".repeat(20)
        val field = TextFieldState(draft)
        showComposer(field)
        val input = compose.onNode(hasSetTextAction())
        val results = mutableListOf<TextLayoutResult>()
        input.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.single()
        for (index in listOf(10, 4)) {
            val cursor = layout.getCursorRect(index).center
            input.performTouchInput {
                advanceEventTime(600L)
                click(cursor + Offset(14f, 8f))
            }
            input.assertIsFocused()
            compose.runOnIdle {
                assertEquals(draft, field.text.toString())
                assertEquals(TextRange(index), field.selection)
            }
            compose.onAllNodes(isPopup()).assertCountEquals(0)
            compose.onNodeWithTag("host").performTouchInput { click(bottomCenter - Offset(0f, 10f)) }
            input.assertIsNotFocused()
        }
    }

    @Test
    fun unfocusedTapOnEarlierLinePlacesCaretOnTappedLine() {
        val field = TextFieldState("first line\nsecond line")
        showComposer(field)
        val input = compose.onNode(hasSetTextAction())
        input.performTouchInput { click(Offset(width - 80f, 12f)) }
        input.assertIsFocused()
        compose.runOnIdle { assertEquals(TextRange("first line".length), field.selection) }
        compose.onAllNodes(isPopup()).assertCountEquals(0)
    }

    // Exercise native long-press selection before platform Magnifier was introduced.
    // Robolectric has no backing Surface for Magnifier on newer SDKs.
    @Test
    @Config(sdk = [26])
    fun longPressOnUnfocusedDraftSelectsText() {
        val field = TextFieldState("first line")
        showComposer(field)
        val input = compose.onNode(hasSetTextAction())
        input.assertIsNotFocused()
        input.performTouchInput { longClick(Offset(32f, 12f)) }
        compose.runOnIdle { assertTrue(!field.selection.collapsed) }
    }
}

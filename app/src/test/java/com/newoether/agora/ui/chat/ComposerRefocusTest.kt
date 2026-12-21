package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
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

    private fun showComposer(field: TextFieldState) {
        compose.setContent {
            MaterialTheme {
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
        input.performTouchInput { click(Offset(36f, centerY)) }
        compose.runOnIdle { assertTrue(field.selection.end < draft.length) }
        compose.onAllNodes(isPopup()).assertCountEquals(1)
    }

    @Test
    fun unfocusedTapOnEarlierLineKeepsNativeCaretPlacement() {
        val field = TextFieldState("first line\nsecond line")
        showComposer(field)
        val input = compose.onNode(hasSetTextAction())
        input.performTouchInput { click(Offset(width - 80f, 12f)) }
        input.assertIsFocused()
        compose.runOnIdle { assertTrue(field.selection.end <= "first line".length) }
        compose.onAllNodes(isPopup()).assertCountEquals(1)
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

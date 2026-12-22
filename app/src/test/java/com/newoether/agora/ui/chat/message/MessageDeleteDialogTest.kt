package com.newoether.agora.ui.chat.message

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.R
import com.newoether.agora.ui.theme.AgoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w640dp-h320dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageDeleteDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun messageDeleteDialogScrollsScopeNoteAndKeepsActionsAvailable() {
        assertScrollableWarning(R.string.delete_message_title, R.string.delete_message_confirm) { note, confirm ->
            MessageDeleteDialog(scopeNote = note, onConfirm = confirm, onDismiss = {})
        }
    }

    @Test
    fun compactDeleteDialogScrollsScopeNoteAndKeepsActionsAvailable() {
        assertScrollableWarning(R.string.delete_compact_message_title, R.string.delete_compact_message_confirm) { note, confirm ->
            ContextCompactDeleteDialog(scopeNote = note, onConfirm = confirm, onDismiss = {})
        }
    }

    private fun assertScrollableWarning(
        titleRes: Int,
        warningRes: Int,
        dialog: @Composable (String, () -> Unit) -> Unit,
    ) {
        val note = "${label(R.string.peer_local_delete_desc)}\n".repeat(8) + "End of the deletion scope."
        var confirmations = 0
        compose.setContent {
            AgoraTheme(fontPreference = "system", uiFontScalePercent = 150) {
                dialog(note) { confirmations++ }
            }
        }

        val viewport = compose.onNode(hasScrollAction(), useUnmergedTree = true)
        val body = compose.onNodeWithText("${label(warningRes)}\n\n$note", useUnmergedTree = true)
        val title = compose.onNodeWithText(label(titleRes))
        val confirm = compose.onNodeWithText(label(R.string.delete)).assertIsEnabled()
        val cancel = compose.onNodeWithText(label(R.string.cancel))
        fun fixedBounds() = listOf(title, confirm, cancel).map {
            it.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        }
        fun scrollRange() = viewport.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

        val initialFixedBounds = fixedBounds()
        val layouts = mutableListOf<TextLayoutResult>()
        body.assertIsDisplayed().performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val finalLine = layout.lineCount - 1
        assertFalse("Warning text is truncated vertically", layout.didOverflowHeight)
        assertEquals(layout.layoutInput.text.length, layout.getLineEnd(finalLine))
        // A wrap-content dialog can be narrower than the paragraph's unused layout width.
        for (line in 0..finalLine) {
            assertFalse(layout.isLineEllipsized(line))
            assertTrue(layout.getLineLeft(line) >= -1f && layout.getLineRight(line) <= layout.size.width + 1f)
        }
        val initialBodyTop = body.fetchSemanticsNode().positionInRoot.y
        val initialViewportBounds = viewport.fetchSemanticsNode().boundsInRoot
        assertTrue("Scope note initially extends below the viewport",
            initialBodyTop + layout.getLineTop(finalLine) > initialViewportBounds.bottom)
        assertEquals(0f, scrollRange().value(), 0f)

        val maxScroll = scrollRange().maxValue()
        viewport.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, maxScroll) }

        assertEquals(maxScroll, scrollRange().value(), 0f)
        val scrolledBodyTop = body.fetchSemanticsNode().positionInRoot.y
        val viewportBounds = viewport.fetchSemanticsNode().boundsInRoot
        assertTrue("Final scope line is fully visible",
            scrolledBodyTop + layout.getLineTop(finalLine) >= viewportBounds.top - 1f &&
                scrolledBodyTop + layout.getLineBottom(finalLine) <= viewportBounds.bottom + 1f)
        assertEquals(initialFixedBounds, fixedBounds())
        confirm.assertIsEnabled().performTouchInput { click() }
        compose.runOnIdle { assertEquals(1, confirmations) }
    }

    private fun label(id: Int) = ApplicationProvider.getApplicationContext<Application>().getString(id)
}

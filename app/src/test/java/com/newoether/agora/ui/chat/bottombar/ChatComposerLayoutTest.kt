package com.newoether.agora.ui.chat.bottombar

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.ui.theme.AgoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
class ChatComposerLayoutTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val files = TemporaryFolder()

    @Test fun viewportReservesTheDraftWithoutPackingInfinityOrInvertingTheRange() {
        val unbounded = Constraints(maxWidth = 900)
        assertTrue(runCatching { unbounded.copy(maxHeight = unbounded.maxHeight - 60) }.isFailure)
        assertEquals(1140, composerViewportConstraints(unbounded, 60, 1200).maxHeight)
        assertEquals(0, composerViewportConstraints(unbounded, 60, 0).maxHeight)
        assertEquals(Constraints.fixed(360, 0), composerViewportConstraints(Constraints.fixed(360, 30), 60, 800))
        val normal = Constraints(maxWidth = 360, maxHeight = 800)
        assertEquals(normal.copy(maxHeight = 740), composerViewportConstraints(normal, 60, 900))
        val wide = composerViewportConstraints(Constraints(maxWidth = 50_000), 60, 100_000)
        assertEquals(50_000, wide.maxWidth)
        assertTrue(wide.hasBoundedHeight && wide.maxHeight > 0)
    }

    @Test fun sixLinesScrollWithoutShrinkingSend() = assertConstrainedDraftCanScrollAndSend()

    @Test fun resizingWhileExpandedKeepsTheDraftAndSendAfterTheWindowReturns() {
        val bounds = mutableStateOf(400.dp to 234.dp)
        val draft = "draft line\n".repeat(12)
        var sent: String? = null
        showComposer(
            draft,
            frame = { Modifier.size(bounds.value.first, bounds.value.second) },
            statusContent = { ComposerStatusColumn(listOf("Queued"), { it }) { QueuedMessageRow(text = it) } },
        ) { sent = it }
        compose.onNodeWithContentDescription(text(R.string.expand)).performTouchInput { click() }
        for (size in listOf(220.dp to 75.dp, 1.dp to 1.dp, 0.dp to 0.dp, 300.dp to 420.dp, 400.dp to 234.dp)) {
            compose.runOnIdle { bounds.value = size }
            compose.waitForIdle()
        }
        compose.onNode(hasSetTextAction()).assertIsDisplayed().assertTextContains(draft)
        sendButton().assertIsDisplayed().performTouchInput { click() }
        compose.runOnIdle { assertEquals(draft, sent) }
    }

    @Test fun attachmentAndSixLinesLeaveSendFullSizeAndClickable() {
        assertConstrainedDraftCanScrollAndSend(
            SelectedAttachment(uri = "note", type = "file", fileName = "note.txt",
                mimeType = "text/plain", preparedText = "notes", draftOriginal = "note"),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun queuedRowsAndImageLeaveDraftEditableAndSendReachable() {
        val png = files.newFile("preview.png")
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(android.graphics.Color.BLUE)
            png.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val image = SelectedAttachment(uri = png.path, type = "image", localPath = png.path, mimeType = "image/png")
        val queued = listOf("Queued 1", "Queued 2")
        val draft = (1..6).joinToString("\n") { "Line $it" }
        val editedDraft = draft.replace("Line 1", "Edited first line")
        var sentDraft: String? = null
        val scrollState = showComposer(draft, image, statusContent = {
            ComposerStatusColumn(queued, { it }) { QueuedMessageRow(text = it) }
        }) { sentDraft = it }

        val input = compose.onNode(hasSetTextAction()).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        input.performTouchInput { swipeUp(startY = height * 0.65f, endY = height * 0.18f) }
        compose.runOnIdle { assertTrue("The draft should scroll independently", scrollState.value > 0) }
        input.performTouchInput { click() }.assertIsFocused()
        input.performTextInputSelection(TextRange(0, "Line 1".length))
        input.performTextInput("Edited first line")
        input.assertTextContains(editedDraft)

        val first = compose.onNodeWithText(queued.first()).assertIsDisplayed()
        compose.onNodeWithText(queued.last()).assertIsDisplayed()
        compose.onNode(hasScrollAction() and hasAnyDescendant(hasText(queued.first())))
            .performTouchInput { swipeUp() }
        compose.onNodeWithContentDescription(text(R.string.remove)).assertIsDisplayed().assertHasClickAction()
        first.assertIsNotDisplayed().performScrollTo().assertIsDisplayed()

        val send = sendButton().assertIsDisplayed().assertIsEnabled()
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        compose.onNodeWithContentDescription(text(R.string.expand)).assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithTag("composer").assertHeightIsEqualTo(234.dp)
        input.assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertTextContains(editedDraft)
        compose.onNodeWithContentDescription(text(R.string.collapse)).assertIsDisplayed().performTouchInput { click() }
        compose.onNodeWithContentDescription(text(R.string.expand)).assertIsDisplayed()
        send.assertIsDisplayed().assertHeightIsEqualTo(48.dp).performTouchInput { click() }
        compose.runOnIdle { assertEquals(editedDraft, sentDraft) }
    }

    @Test fun remoteQueueCanScrollToBothEndsWithoutDisplacingDraftOrSend() {
        val queued = (1..12).map { "Queued $it" }
        showComposer("Draft first line\nDraft second line", statusContent = {
            ComposerStatusColumn(queued, { it }) { QueuedMessageRow(text = it) }
        })

        val first = compose.onNodeWithText(queued.first()).assertIsDisplayed()
        val last = compose.onNodeWithText(queued.last()).assertIsNotDisplayed()
        last.performScrollTo().assertIsDisplayed()
        first.assertIsNotDisplayed().performScrollTo().assertIsDisplayed()
        compose.onNode(hasSetTextAction()).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithContentDescription(text(R.string.expand)).assertIsDisplayed()
        sendButton().assertIsDisplayed().assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
    }

    @Test fun singleLineStaysCompactUntilExpanded() {
        showComposer("One line")
        val composer = compose.onNodeWithTag("composer")
        val input = compose.onNode(hasSetTextAction()).assertIsDisplayed()
        val collapsedHeight = composer.getUnclippedBoundsInRoot().let { it.bottom - it.top }
        val collapsedInputHeight = input.fetchSemanticsNode().size.height
        assertTrue("The collapsed composer should leave space above it", collapsedHeight < 234.dp)

        compose.onNodeWithContentDescription(text(R.string.expand)).performTouchInput { click() }

        composer.assertHeightIsEqualTo(234.dp)
        assertTrue("The expanded input should fill the extra space",
            input.fetchSemanticsNode().size.height > collapsedInputHeight)
        sendButton().assertIsDisplayed().assertHeightIsEqualTo(48.dp)
    }

    private fun assertConstrainedDraftCanScrollAndSend(attachment: SelectedAttachment? = null) {
        val draft = (1..6).joinToString("\n") { "Line $it" }
        var sentDraft: String? = null
        val scrollState = showComposer(draft, attachment) { sentDraft = it }
        attachment?.fileName?.let { compose.onNodeWithText(it).assertIsDisplayed() }
        val send = sendButton().assertIsDisplayed().assertIsEnabled()
            .assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)

        compose.onNode(hasSetTextAction()).assertIsDisplayed().performTouchInput { swipeUp() }
        compose.runOnIdle { assertTrue("The constrained draft should scroll", scrollState.value > 0) }
        send.performTouchInput { click() }
        compose.runOnIdle { assertEquals(draft, sentDraft) }
    }

    private fun showComposer(
        draft: String,
        attachment: SelectedAttachment? = null,
        frame: @Composable () -> Modifier = { Modifier.size(400.dp, 234.dp) },
        statusContent: @Composable () -> Unit = {},
        onSend: (String) -> Unit = {},
    ): ScrollState {
        val scrollState = ScrollState(0)
        compose.setContent {
            AgoraTheme(chatFontScalePercent = 150) {
                Box(frame(), contentAlignment = Alignment.BottomCenter) {
                    var expanded by remember { mutableStateOf(false) }
                    val state = remember { TextFieldState(draft, TextRange.Zero) }
                    ChatComposerLayout(
                        textFieldState = state,
                        focusRequester = remember { FocusRequester() },
                        onInputFocusChanged = {},
                        isExpanded = expanded,
                        isExpandAnimating = false,
                        onExpand = { expanded = true },
                        onCollapse = { expanded = false },
                        modifier = Modifier.testTag("composer"),
                        scrollState = scrollState,
                        statusContent = statusContent,
                        attachmentContent = {
                            if (attachment != null) {
                                AttachmentPreviewRow(
                                    attachments = listOf(attachment),
                                    editable = true,
                                    onRemove = {},
                                    onRetry = {},
                                    onAllMediaClick = null,
                                    onFileContentClick = null,
                                    onPdfPagesClick = null,
                                )
                            }
                        },
                    ) {
                        ComposerSendButton(isActionable = state.text.isNotBlank(), isBusy = false) {
                            onSend(state.text.toString())
                        }
                    }
                }
            }
        }
        return scrollState
    }

    private fun sendButton() = compose.onNodeWithContentDescription(text(R.string.action))
    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)
}

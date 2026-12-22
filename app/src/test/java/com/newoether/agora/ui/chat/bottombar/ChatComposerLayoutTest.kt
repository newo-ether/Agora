package com.newoether.agora.ui.chat.bottombar

import android.app.Application
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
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
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.ui.theme.AgoraTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
class ChatComposerLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sixLinesScrollWithoutShrinkingSend() = assertConstrainedDraftCanScrollAndSend()

    @Test fun attachmentAndSixLinesLeaveSendFullSizeAndClickable() {
        assertConstrainedDraftCanScrollAndSend(
            SelectedAttachment(uri = "note", type = "file", fileName = "note.txt",
                mimeType = "text/plain", preparedText = "notes", draftOriginal = "note"),
        )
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
        onSend: (String) -> Unit = {},
    ): ScrollState {
        val scrollState = ScrollState(0)
        compose.setContent {
            AgoraTheme(chatFontScalePercent = 150) {
                Box(Modifier.size(400.dp, 234.dp), contentAlignment = Alignment.BottomCenter) {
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

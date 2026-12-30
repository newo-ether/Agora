package com.newoether.agora.ui.chat.message

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.newoether.agora.R
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunMessagePresentation
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.ui.chat.bottombar.ChatComposerLayout
import com.newoether.agora.ui.motion.AgoraMotionPolicy
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.theme.AgoraTheme
import com.newoether.agora.ui.theme.WithChatFontSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h900dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantMessageLayoutRegressionTest {
    @get:Rule val compose = createComposeRule()
    private val resources get() = ApplicationProvider.getApplicationContext<Application>().resources

    private fun host(message: ChatMessage, mode: String = ToolCallDisplayModes.DEFAULT) {
        compose.setContent {
            val context = LocalContext.current
            val mediaScope = rememberCoroutineScope()
            val media = remember(context, mediaScope) {
                ShellMarkdownMedia(context, devices = { emptyList() }, sandboxEnabled = { false },
                    sandbox = { null }, scope = mediaScope)
            }
            CompositionLocalProvider(
                LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true),
                LocalShellMarkdownMedia provides media,
            ) {
                MaterialTheme {
                    Box(Modifier.width(360.dp).testTag("message")) {
                        MessageItem(
                            message = message,
                            onEdit = { _, _ -> },
                            segmentAppearanceRegistry = remember { SegmentAppearanceRegistry() },
                            toolCallDisplayMode = mode,
                            thinkingSegmentDisplayMode = ThinkingSegmentDisplayModes.CARD,
                            presentation = RunMessagePresentation(),
                        )
                    }
                }
            }
        }
    }

    private fun textBounds(text: String): Rect {
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().size == 1
        }
        compose.waitForIdle()
        return compose.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    }

    private fun textLineHeight(node: SemanticsNodeInteraction): Float {
        val layouts = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        return layout.getLineBottom(0) - layout.getLineTop(0)
    }

    private fun assertNoMessageDisclosure() {
        compose.onNodeWithText(resources.getString(R.string.expand)).assertDoesNotExist()
        compose.onNodeWithText(resources.getString(R.string.collapse)).assertDoesNotExist()
    }

    @Test
    fun appAndChatFontPreferencesResizeOnlyTheirOwnText() {
        var uiScale by mutableIntStateOf(100)
        var chatScale by mutableIntStateOf(100)
        var codeSize by mutableIntStateOf(14)
        val assistant = ChatMessage(id = "answer", text = "Answer prose\n\n```\ncode line\n```", participant = Participant.MODEL)
        val user = ChatMessage(id = "question", text = "Question prose", participant = Participant.USER)
        val placeholder = resources.getString(R.string.ask_agora)
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f, fontScale = 1.2f),
                LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true),
            ) {
                AgoraTheme(uiFontScalePercent = uiScale, chatFontScalePercent = chatScale, codeBlockFontSizeSp = codeSize) {
                    val registry = remember { SegmentAppearanceRegistry() }
                    Column {
                        Text("App label")
                        MessageItem(user, { _, _ -> }, registry, presentation = RunMessagePresentation(
                            showBranchSelector = true, totalBranches = 2,
                        ))
                        MessageItem(assistant, { _, _ -> }, registry, presentation = RunMessagePresentation(
                            showActions = true, copyText = assistant.text, showBranchSelector = true, totalBranches = 3,
                        ))
                        WithChatFontSize {
                            MarkdownHtmlPreviewCard(link = "/storage/emulated/0/Download/missing.html")
                        }
                        ChatComposerLayout(
                            textFieldState = remember { TextFieldState() },
                            focusRequester = remember { FocusRequester() },
                            onInputFocusChanged = {},
                            isExpanded = false,
                            isExpandAnimating = false,
                            onExpand = {},
                            onCollapse = {},
                        ) {}
                    }
                }
            }
        }

        val uiLabels = listOf("App label", "1 / 2", "1 / 3", "CODE", resources.getString(R.string.retry))
        val chatLabels = listOf("Question prose", "Answer prose", placeholder)
        val codeLabel = "code line"
        val labels = uiLabels + chatLabels + codeLabel
        val baseline = labels.associateWith { textBounds(it).height }
        compose.runOnIdle { chatScale = 150 }
        for (label in labels) {
            val height = textBounds(label).height
            if (label in chatLabels) {
                assertTrue("Chat text should grow: $label", height > baseline.getValue(label))
            } else {
                assertEquals(label, baseline.getValue(label), height, 0f)
            }
        }

        val largerChat = labels.associateWith { textBounds(it).height }
        compose.runOnIdle { uiScale = 150 }
        for (label in labels) {
            val height = textBounds(label).height
            if (label in uiLabels) {
                assertTrue("UI text should grow: $label", height > largerChat.getValue(label))
            } else {
                assertEquals(label, largerChat.getValue(label), height, 0f)
            }
        }
        val largerUi = labels.associateWith { textBounds(it).height }
        compose.runOnIdle { codeSize = 20 }
        for (label in labels) {
            val height = textBounds(label).height
            if (label == codeLabel) {
                assertTrue("Code text should grow: $label", height > largerUi.getValue(label))
            } else {
                assertEquals(label, largerUi.getValue(label), height, 0f)
            }
        }
    }

    @Test
    fun emptyTranscriptionPromptsUseChatFontInBothTimelineModes() {
        var uiScale by mutableIntStateOf(100)
        var chatScale by mutableIntStateOf(100)
        val grouped = ToolCallDisplayModes.GROUPED_TIMELINE
        val modes = listOf(grouped, ToolCallDisplayModes.TIMELINE)
        val message = ChatMessage(
            id = "empty-transcription",
            text = "Answer after transcription",
            participant = Participant.MODEL,
            segments = listOf(MessageSegment("transcription"), MessageSegment("answer", "Answer after transcription")),
        )
        compose.setContent {
            CompositionLocalProvider(LocalAgoraMotionPolicy provides AgoraMotionPolicy(reduceMotion = true)) {
                AgoraTheme(uiFontScalePercent = uiScale, chatFontScalePercent = chatScale) {
                    Column(Modifier.width(360.dp)) {
                        for (mode in modes) {
                            Box(Modifier.testTag(mode)) {
                                MessageItem(
                                    message = message,
                                    onEdit = { _, _ -> },
                                    segmentAppearanceRegistry = remember { SegmentAppearanceRegistry() },
                                    toolCallDisplayMode = mode,
                                    thinkingSegmentDisplayMode = ThinkingSegmentDisplayModes.CARD,
                                    presentation = RunMessagePresentation(),
                                )
                            }
                        }
                    }
                }
            }
        }

        val prompts = modes.associateWith { mode ->
            compose.onNode(
                hasText("Image transcription is empty.") and hasAnyAncestor(hasTestTag(mode)),
                useUnmergedTree = true,
            )
        }
        prompts.getValue(grouped).assertDoesNotExist()
        compose.onNode(
            hasText(resources.getString(R.string.transcription_label)) and hasAnyAncestor(hasTestTag(grouped)),
        ).performClick()
        compose.waitForIdle()

        val initial = prompts.mapValues { (_, prompt) -> textLineHeight(prompt) }
        compose.runOnIdle { uiScale = 150 }
        for ((mode, prompt) in prompts) {
            assertEquals(mode, initial.getValue(mode), textLineHeight(prompt), 0f)
        }

        compose.runOnIdle { chatScale = 150 }
        for ((mode, prompt) in prompts) {
            assertTrue("Chat scale should grow the empty prompt in $mode", textLineHeight(prompt) > initial.getValue(mode))
        }
    }

    @Test
    fun inlineEditorAndEditButtonsUseIndependentScales() {
        var uiScale by mutableIntStateOf(100)
        var chatScale by mutableIntStateOf(100)
        val message = ChatMessage(id = "edit", text = "Edit this", participant = Participant.USER)
        compose.setContent {
            AgoraTheme(uiFontScalePercent = uiScale, chatFontScalePercent = chatScale) {
                MessageItem(
                    message = message,
                    onEdit = { _, _ -> },
                    segmentAppearanceRegistry = remember { SegmentAppearanceRegistry() },
                    isEditing = true,
                    userBubbleSizeAnimationReady = false,
                )
            }
        }
        val editor = compose.onNode(hasSetTextAction())
        val buttons = listOf(R.string.cancel, R.string.send).map { id ->
            compose.onNodeWithText(resources.getString(id), useUnmergedTree = true)
        }
        val initialEditor = textLineHeight(editor)
        val initialButtons = buttons.map(::textLineHeight)
        compose.runOnIdle { chatScale = 150 }
        val largerEditor = textLineHeight(editor)
        assertTrue(largerEditor > initialEditor)
        assertEquals(initialButtons, buttons.map(::textLineHeight))

        compose.runOnIdle { uiScale = 150 }
        assertEquals(largerEditor, textLineHeight(editor), 0f)
        val largerButtons = buttons.map(::textLineHeight)
        assertTrue(largerButtons.zip(initialButtons).all { (larger, initial) -> larger > initial })
    }

    @Test
    fun messageMenuAndDeleteDialogUseUiScaleInTheirOwnWindows() {
        var uiScale by mutableIntStateOf(100)
        var chatScale by mutableIntStateOf(100)
        val message = ChatMessage(id = "delete", text = "Delete this", participant = Participant.USER)
        compose.setContent {
            AgoraTheme(uiFontScalePercent = uiScale, chatFontScalePercent = chatScale) {
                MessageItem(message, { _, _ -> }, remember { SegmentAppearanceRegistry() })
            }
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
            .performSemanticsAction(SemanticsActions.OnLongClick) { it() }
        val delete = resources.getString(R.string.delete)
        val menuLabel = compose.onNode(hasText(delete) and hasAnyAncestor(isPopup()), useUnmergedTree = true)
        val initialMenu = textLineHeight(menuLabel)
        compose.runOnIdle { chatScale = 150 }
        assertEquals(initialMenu, textLineHeight(menuLabel), 0f)
        compose.runOnIdle { uiScale = 150 }
        assertTrue(textLineHeight(menuLabel) > initialMenu)

        compose.onNode(hasText(delete) and hasAnyAncestor(isPopup())).performClick()
        val title = resources.getString(R.string.delete_message_title)
        val dialogTitle = compose.onNode(hasText(title) and hasAnyAncestor(isDialog()), useUnmergedTree = true)
        val largerTitle = textLineHeight(dialogTitle)
        compose.runOnIdle { chatScale = 100 }
        assertEquals(largerTitle, textLineHeight(dialogTitle), 0f)
        compose.runOnIdle { uiScale = 100 }
        assertTrue(textLineHeight(dialogTitle) < largerTitle)
    }

    @Test
    fun stoppedLabelFollowsTheCompleteOrdinaryAnswerWithoutOverlap() {
        val first = "First answer paragraph"
        val last = "Last answer paragraph"
        val answer = "$first\n\nSecond answer paragraph\n\n$last"
        host(ChatMessage(id = "stopped-answer", text = answer, participant = Participant.MODEL,
            status = MessageStatus.STOPPED))
        textBounds(first)
        val body = textBounds(last)
        val terminal = textBounds(resources.getString(R.string.generation_stopped))
        assertTrue("Stopped must be below the entire answer: $body -> $terminal", terminal.top >= body.bottom)
        assertEquals(8f, terminal.top - body.bottom, 0.5f)
        assertNoMessageDisclosure()
    }

    @Test
    fun stoppedTimelineKeepsEachAnswerAndItsTerminalLabelInSeparateRows() {
        val first = "Answer before thinking"
        val last = "Answer after thinking"
        host(ChatMessage(id = "stopped-timeline", text = "$first\n\n$last", participant = Participant.MODEL,
            status = MessageStatus.STOPPED, segments = listOf(
                MessageSegment("answer", first),
                MessageSegment("thought", "Intermediate reasoning", durationMs = 1000),
                MessageSegment("answer", last),
            )), ToolCallDisplayModes.TIMELINE)
        val firstBounds = textBounds(first)
        val lastBounds = textBounds(last)
        val terminal = textBounds(resources.getString(R.string.generation_stopped))
        assertTrue("Timeline cards must retain their space", lastBounds.top > firstBounds.bottom)
        assertTrue("Stopped must follow the final timeline answer", terminal.top >= lastBounds.bottom)
        assertEquals(8f, terminal.top - lastBounds.bottom, 0.5f)
        assertNoMessageDisclosure()
    }

    @Test
    fun longAssistantAnswerRetainsItsFullHeightWithoutUserDisclosure() {
        val paragraphs = (1..15).map { "Assistant answer paragraph $it" }
        val answer = paragraphs.joinToString("\n\n")
        host(ChatMessage(id = "long-assistant", text = answer, participant = Participant.MODEL))
        val first = textBounds(paragraphs.first())
        val last = textBounds(paragraphs.last())
        assertTrue("The assistant answer exceeds the user preview limit", last.bottom - first.top > 320f)
        val message = compose.onNodeWithTag("message").fetchSemanticsNode().boundsInRoot
        assertTrue("The full answer remains inside the assistant message", message.bottom >= last.bottom)
        assertNoMessageDisclosure()
    }

    @Test
    fun assistantHtmlToolbarAfterLongProseIsVisibleWithoutMessageExpansion() {
        val paragraphs = (1..12).map { "Assistant introduction paragraph $it" }
        val prose = paragraphs.joinToString("\n\n")
        val html = "<p>Full assistant HTML</p>\n"
        host(ChatMessage(id = "assistant-html", text = "$prose\n\n```html-preview\n$html```",
            participant = Participant.MODEL))
        val body = textBounds(paragraphs.last())
        val toolbar = compose.onNodeWithContentDescription(resources.getString(R.string.html_preview_fullscreen))
        compose.waitUntil(10_000) {
            compose.onAllNodesWithContentDescription(resources.getString(R.string.html_preview_fullscreen))
                .fetchSemanticsNodes().isNotEmpty()
        }
        toolbar.assertIsDisplayed()
        assertTrue("HTML follows all preceding assistant prose",
            toolbar.fetchSemanticsNode().boundsInRoot.top >= body.bottom)
        assertNoMessageDisclosure()
    }
}

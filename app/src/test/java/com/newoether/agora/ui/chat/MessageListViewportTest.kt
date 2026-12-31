package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.StableMessageList
import com.newoether.agora.util.gradientBlur
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessageListViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun animatedComposerInsetsChangePaddingWithoutRecomposingTheVisibleMarkdownRow() {
        val question = ChatMessage(id = "q", text = "Question", participant = Participant.USER)
        val answer = ChatMessage(
            id = "a", parentId = question.id, participant = Participant.MODEL,
            text = (1..32).joinToString("\n\n") { "## Section $it\n\nSome **bold** and `inline code`." },
        )
        val rows = listOf(question, answer)
        var answerReads = 0
        var commits = 0
        val insets = LocalChatInsets(mutableFloatStateOf(60f))
        lateinit var scroll: ChatScrollCoordinator
        compose.setContent {
            MaterialTheme {
                scroll = rememberChatScrollCoordinator("reader", 0)
                val padding = insets.messagePadding(LocalDensity.current, 0.dp)
                SideEffect { commits++ }
                MessageList(
                    timeline = MessageTimeline("reader", StableMessageList(rows), initialMessage = { id ->
                        // payload() calls this once per MessageListRow execution, even on a cache hit.
                        if (id == answer.id) answerReads++
                        rows.first { it.id == id }
                    }),
                    viewport = MessageViewport(scroll, contentPadding = padding),
                    run = MessageRun(), commands = MessageCommands.Local(), media = MessageMedia(),
                    modifier = Modifier.size(320.dp, 400.dp).gradientBlur(0f, 0f, 40f) {
                        insets.barHeightPx.dp + 12.dp
                    },
                )
            }
        }
        compose.runOnIdle { scroll.recordViewportHeight(400) }
        compose.waitUntil(10_000) { (scroll.messageHeights[answer.id] ?: 0) > 400 }
        compose.runOnIdle { scroll.listState.requestScrollToItem(0, 220) }
        val baseline = compose.runOnIdle { commits to answerReads }
        assertTrue(baseline.first > 0 && baseline.second > 0)
        for (height in listOf(100, 140, 180, 140, 100, 60)) {
            compose.runOnIdle { insets.barHeightPx = height.toFloat() }
            compose.runOnIdle {
                assertEquals(400, scroll.viewportHeightPx)
                assertEquals(height + 8, scroll.listState.layoutInfo.afterContentPadding)
                assertEquals(220, scroll.listState.firstVisibleItemScrollOffset)
            }
        }
        assertEquals(baseline, commits to answerReads)
    }
    @Test
    fun shortTailAndSearchCenterFollowTheSameMeasuredClearance() {
        val question = ChatMessage(id = "q", text = "Hi", participant = Participant.USER)
        val insets = LocalChatInsets(mutableFloatStateOf(60f))
        lateinit var viewport: MessageViewport
        compose.setContent {
            MaterialTheme {
                val scroll = rememberChatScrollCoordinator("short", 0)
                viewport = MessageViewport(scroll, contentPadding = insets.messagePadding(LocalDensity.current, 68.dp))
                MessageList(
                    timeline = MessageTimeline("short", StableMessageList(listOf(question)), initialMessage = { question }),
                    viewport = viewport, modifier = Modifier.size(320.dp, 600.dp),
                )
            }
        }
        compose.runOnIdle { viewport.scroll.recordViewportHeight(600) }
        for ((bar, tools) in listOf(60 to 0, 160 to 32, 60 to 0)) {
            compose.runOnIdle {
                insets.barHeightPx = bar.toFloat()
                insets.messageToolsInsetPx = tools.toFloat()
            }
            compose.runOnIdle {
                val layout = viewport.scroll.listState.layoutInfo
                val clearance = bar + tools + 68
                assertEquals(clearance + 8, layout.afterContentPadding)
                assertEquals(600 - 140 - clearance - 8, layout.visibleItemsInfo.first().size)
                assertEquals((600 + 140 - clearance) / 2f, viewport.centerY(compose.density), 0.01f)
            }
        }
    }

    @Test
    fun delayedBodiesAndNewTailActivityPreserveHistoryReader() {
        val stubs = List(60) { index ->
            ChatMessage(
                id = "m$index", parentId = if (index == 0) null else "m${index - 1}",
                text = "", participant = if (index % 2 == 0) Participant.USER else Participant.MODEL,
            )
        }
        val bodies = stubs.associate { it.id to MutableStateFlow<ChatMessage?>(null) }
        val rows = mutableStateOf(stubs)
        val tail = mutableStateOf<ChatMessage?>(null)
        val state = LazyListState(12, 17)
        compose.setContent {
            MaterialTheme {
                val scroll = rememberChatScrollCoordinator("reader", 0, state)
                MessageList(
                    timeline = MessageTimeline(
                        "reader", StableMessageList(rows.value),
                        observeMessage = { bodies.getValue(it) },
                    ),
                    viewport = MessageViewport(scroll),
                    modifier = Modifier.size(320.dp, 400.dp),
                    run = MessageRun(isLoading = tail.value != null, streamingMessage = tail.value),
                )
            }
        }
        fun checkReader() = compose.runOnIdle {
            assertEquals(12, state.firstVisibleItemIndex)
            assertEquals(17, state.firstVisibleItemScrollOffset)
        }
        checkReader()
        for (batch in listOf(1, 0)) {
            compose.runOnIdle {
                stubs.filterIndexed { i, _ -> i % 2 == batch }.forEach {
                    bodies.getValue(it.id).value = it.copy(text = "A hydrated line of history. ".repeat(6))
                }
            }
            checkReader()
        }
        for (status in listOf(MessageStatus.SENDING, MessageStatus.TOOL_CALLING, MessageStatus.SENDING)) {
            compose.runOnIdle {
                val last = stubs.last().copy(status = status)
                rows.value = stubs.dropLast(1) + last
                tail.value = last.copy(text = "A new response: $status")
            }
            checkReader()
        }
    }
    @Test
    fun navigationTargetsAssistantWithinTheTurnInBothMotionModes() {
        val rows = List(18) { i ->
            ChatMessage(
                id = "r$i", text = "Row $i", parentId = if (i == 0) null else "r${i - 1}",
                participant = if (i % 2 == 0) Participant.USER else Participant.MODEL,
            )
        }
        val state = LazyListState()
        val nav = MessageNavigation()
        lateinit var scope: kotlinx.coroutines.CoroutineScope
        compose.setContent {
            scope = androidx.compose.runtime.rememberCoroutineScope()
            MaterialTheme {
                val scroll = rememberChatScrollCoordinator("navigate", 0, state)
                MessageList(
                    timeline = MessageTimeline(
                        "navigate", StableMessageList(rows),
                        initialMessage = { id -> rows.first { it.id == id } },
                    ),
                    viewport = MessageViewport(scroll, nav),
                    modifier = Modifier.size(320.dp, 400.dp),
                )
            }
        }
        for ((index, animate) in listOf(9 to true, 3 to false)) {
            var result: Boolean? = null
            compose.runOnIdle { scope.launch { result = nav.seek(state, "r$index", animate, 2f) } }
            compose.mainClock.advanceTimeUntil(5000) { result != null }
            compose.runOnIdle {
                assertEquals(true, result)
                assertEquals(index, nav.current(state, rows))
            }
        }
    }
}

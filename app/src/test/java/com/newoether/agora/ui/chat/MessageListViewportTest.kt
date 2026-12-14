package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.StableMessageList
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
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
                MessageList(
                    messages = StableMessageList(rows.value),
                    conversationId = "reader",
                    modifier = Modifier.size(320.dp, 400.dp),
                    state = state,
                    observeMessage = { bodies.getValue(it) },
                    isLoading = tail.value != null,
                    streamingMessage = tail.value,
                    streamingAutoFollowEnabled = false,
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
}

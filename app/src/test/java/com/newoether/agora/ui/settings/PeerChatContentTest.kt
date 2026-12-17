package com.newoether.agora.ui.settings

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.ChatConversation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
class PeerChatContentTest {
    @get:Rule val compose = createComposeRule()
    private lateinit var list: LazyListState
    private val statuses = mutableStateOf(mapOf("240" to "Paused"))
    private var refreshes = 0
    private val changes = mutableListOf<Pair<String, Boolean>>()

    private fun open() {
        val chats = (0..240).map {
            ChatConversation(id = it.toString(), title = if (it % 2 == 0) "Result $it" else "Other $it")
        }
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(400.dp, 600.dp)) {
                    list = rememberLazyListState()
                    PeerChatContent(
                        conversations = chats,
                        paired = true,
                        shares = PeerShares(setOf("2", "240")),
                        statuses = statuses,
                        listState = list,
                        refreshing = false,
                        onRefresh = { refreshes++ },
                        onBack = {},
                        onChange = { id, enable -> changes.add(id to enable) },
                    ) { Text("Connection") }
                }
            }
        }
    }

    @Test
    fun allChatsAndSearchReachEndAndStatusDoesNotRepositionList() {
        open()
        compose.onNodeWithText("Conversation Sync").assertDoesNotExist()
        val fieldHeight = compose.onNode(hasSetTextAction()).fetchSemanticsNode().size.height
        compose.runOnIdle {
            val items = list.layoutInfo.visibleItemsInfo
            val search = items.single { it.key == "sync_search" }
            val first = items.single { it.key == "chat:0" }
            assertEquals(search.offset + search.size, first.offset)
            assertEquals(fieldHeight + 20, search.size)
        }
        val column = compose.onNode(hasScrollToIndexAction())
        fun end() {
            val count = compose.runOnIdle { list.layoutInfo.totalItemsCount }
            column.performScrollToIndex(count - 1)
            compose.onNodeWithText("Result 240").assertIsDisplayed()
        }
        compose.runOnIdle { assertTrue(list.layoutInfo.visibleItemsInfo.size < 40) }
        end()
        compose.runOnIdle { assertEquals(1, refreshes) }
        column.performScrollToIndex(0)
        compose.onNode(hasSetTextAction()).performTextInput("result")
        compose.runOnIdle { assertEquals(126, list.layoutInfo.totalItemsCount) }
        end()
        val previous = compose.runOnIdle { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
        compose.runOnIdle { statuses.value = mapOf("240" to "Synced") }
        compose.onNodeWithText("Full conversation · Synced").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(previous, list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset)
            assertEquals(2, refreshes)
        }
    }

    @Test
    fun pairedDesktopShowsItsAddressAndKeepsForgetSeparateFromPause() {
        var paused = false
        var forget = false
        compose.setContent {
            MaterialTheme {
                PairedDesktopRow("192.168.0.5", true, "Synced", { paused = !it }, { forget = true })
            }
        }
        compose.onNodeWithText("Synced · 192.168.0.5").assertIsDisplayed()
        compose.onNodeWithContentDescription("Forget Device").performClick()
        compose.runOnIdle { assertTrue(forget && !paused) }
        compose.onNodeWithText("Windows").performClick()
        compose.runOnIdle { assertTrue(paused) }
    }

    @Test
    fun everyEnabledChatSharesItsTreeAndCanStopDirectly() {
        open()
        compose.onNodeWithText("Result 0").performClick()
        compose.onNodeWithText("Share Full Conversation?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("0" to true), changes) }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(5)
        compose.onNodeWithText("Result 2").performClick()
        compose.onNodeWithText("Upgrade").assertDoesNotExist()
        compose.onNodeWithText("Stop Sharing?").assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("0" to true, "2" to false), changes) }
    }
}

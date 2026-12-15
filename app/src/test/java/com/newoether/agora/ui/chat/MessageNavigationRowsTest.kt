package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "en-w360dp-h720dp-mdpi")
class MessageNavigationRowsTest {
    @get:Rule val compose = createComposeRule()

    private val rows = List(1000) {
        ChatMessage(id = "$it", text = "", participant = if (it % 2 == 0) Participant.USER else Participant.MODEL)
    }

    @Test fun delayedPreviewsLeaveScrollAnchorAndBubbleBoundsUnchanged() {
        val sources = mutableMapOf<String, MutableStateFlow<ChatMessage?>>()
        var selected: String? = null
        compose.setContent {
            Box(Modifier.size(340.dp, 240.dp)) {
                NavigationRows(rows, 0, { sources.getOrPut(it) { MutableStateFlow(null) } }, null) { selected = it.id }
            }
        }
        val list = compose.onNode(hasScrollAction())
        list.performScrollToIndex(800)
        val buttons = compose.onAllNodes(hasClickAction())
        fun bounds() = buttons.fetchSemanticsNodes().map { it.boundsInRoot }
        val initial = bounds()
        assertTrue(sources.size < 50)
        assertFalse("400" in sources)
        buttons[0].performClick()
        compose.runOnIdle {
            assertEquals("800", selected)
            sources.getValue("800").value = rows[800].copy(text = "Hi")
            sources.getValue("801").value = rows[801].copy(text = "消息🙂".repeat(80))
        }
        compose.onNodeWithText("Hi").assertExists()
        assertEquals(initial, bounds())
        fun bubble() = compose.onNodeWithText("Hi", useUnmergedTree = true).onParent().fetchSemanticsNode().boundsInRoot
        val short = bubble()
        compose.runOnIdle { sources.getValue("800").value = rows[800].copy(text = "Hi".repeat(100)) }
        val long = compose.onNodeWithText("Hi".repeat(100), useUnmergedTree = true).onParent().fetchSemanticsNode().boundsInRoot
        assertEquals(short, long)
        assertEquals(initial, bounds())
    }

    @Test fun localStatusOnlyStubsAreRemovedBeforeAnchoringTheList() {
        val interrupted = rows.map { if (it.participant == Participant.MODEL) it.copy(status = MessageStatus.STOPPED) else it }
        compose.setContent {
            Box(Modifier.size(340.dp, 240.dp)) {
                NavigationRows(interrupted, 801, {
                    val row = interrupted[it.toInt()]
                    flowOf(if (it.toInt() % 2 == 0 || it == "799") row.copy(text = "item $it") else row)
                }, null) {}
            }
        }
        compose.onNodeWithText("item 799").assertExists()
        compose.onNodeWithText("item 800").assertExists()
        compose.onNodeWithText("item 802").assertExists()
    }

    @Test fun remoteMetadataNeedsNoOffscreenReads() {
        val items = rows.mapIndexed { i, row ->
            if (i in listOf(1, 3, 901)) row.copy(status = MessageStatus.STOPPED) else row
        }
        val observed = mutableSetOf<String>()
        compose.setContent {
            Box(Modifier.size(340.dp, 240.dp)) {
                NavigationRows(items, 0, {
                    observed.add(it)
                    flowOf(items[it.toInt()].copy(text = "item $it"))
                }, setOf("3", "901")) {}
            }
        }
        compose.onNodeWithText("item 3").assertExists()
        assertFalse("1" in observed)
        assertFalse("901" in observed)
    }
}

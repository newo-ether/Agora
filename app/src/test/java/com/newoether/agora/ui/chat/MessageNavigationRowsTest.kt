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

    @Test fun delayedPreviewsFitTheirTextWithoutMovingTheRowsOrTheOutsideEdge() {
        val sources = mutableMapOf<String, MutableStateFlow<ChatMessage?>>()
        val topology = rows.toMutableList().apply { this[801] = rows[801].copy(text = "Partial preview") }
        var selected: String? = null
        compose.setContent {
            Box(Modifier.size(340.dp, 240.dp)) {
                NavigationRows(topology, 0, { sources.getOrPut(it) { MutableStateFlow(null) } }, null) { selected = it.id }
            }
        }
        val list = compose.onNode(hasScrollAction())
        list.performScrollToIndex(800)
        val buttons = compose.onAllNodes(hasClickAction())
        fun bounds() = buttons.fetchSemanticsNodes().map { it.boundsInRoot }
        val initial = bounds()
        assertTrue(sources.size < 50)
        assertFalse("400" in sources)
        compose.onNodeWithText("Partial preview").assertDoesNotExist()
        val pending = compose.onAllNodes(hasClickAction(), useUnmergedTree = true)
        pending[0].onChildren().assertCountEquals(0)
        pending[1].onChildren().assertCountEquals(0)
        buttons[0].performClick()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            assertEquals("800", selected)
            sources.getValue("800").value = rows[800].copy(text = "🥹")
            sources.getValue("801").value = rows[801].copy(text = "消息🙂".repeat(80))
            sources.getValue("802").value = rows[802].copy(text = "A short question")
            sources.getValue("803").value = rows[803].copy(text = "🤐")
        }
        fun bubble(text: String) = compose.onNodeWithText(text, useUnmergedTree = true)
            .onParent().fetchSemanticsNode().boundsInRoot
        compose.mainClock.advanceTimeBy(96)
        val duringFade = bubble("🥹")
        val longDuringFade = bubble("消息🙂".repeat(80))
        assertEquals(initial, bounds())
        compose.mainClock.autoAdvance = true
        val short = bubble("🥹")
        val reply = bubble("🤐")
        val full = bubble("消息🙂".repeat(80))
        val medium = bubble("A short question")
        assertEquals(duringFade, short)
        assertEquals(longDuringFade, full)
        assertTrue("Single emoji $short", short.width in 48f..72f)
        assertTrue(short.width < medium.width && medium.width < full.width)
        assertEquals(initial[0].width * 0.86f, full.width, 1f)
        assertEquals(initial[0].right, short.right, 0f)
        assertEquals(initial[1].left, full.left, 0f)
        assertEquals(full.left, reply.left, 0f)
        assertEquals(short.height, full.height, 0f)
        assertEquals(initial, bounds())
        val longText = "Hi".repeat(160)
        compose.runOnIdle { sources.getValue("800").value = rows[800].copy(text = longText) }
        val long = bubble(longText)
        assertEquals(full.width, long.width, 0f)
        assertEquals(short.right, long.right, 0f)
        assertEquals(short.top, long.top, 0f)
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

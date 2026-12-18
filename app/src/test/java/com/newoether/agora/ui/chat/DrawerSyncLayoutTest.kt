package com.newoether.agora.ui.chat

import android.app.Application
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DrawerSyncLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun endEdgeAndTitleStayPutThroughLabelAndIndicatorChanges() {
        var status by mutableStateOf("Synced")
        var indicator by mutableStateOf(DrawerConversationIndicator.NONE)
        lateinit var synced: String
        lateinit var pending: String
        lateinit var unread: String
        compose.setContent {
            MaterialTheme {
                synced = stringResource(R.string.peer_synced)
                pending = stringResource(R.string.peer_pending_chat)
                unread = stringResource(R.string.conversation_unread_generation)
                Row(Modifier.width(300.dp)) {
                    Text("Title", Modifier.weight(1f))
                    DrawerTrailingStatus(status, indicator, Color.White)
                }
            }
        }
        compose.waitForIdle()
        fun titleWidth() = compose.onNodeWithText("Title").fetchSemanticsNode().size.width
        fun rightEdge(label: String): Float {
            val node = compose.onNodeWithText(label, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return node.fetchSemanticsNode().boundsInRoot.left + layouts.single().getLineRight(0)
        }
        val width = titleWidth()
        val right = rightEdge(synced)
        compose.mainClock.autoAdvance = false
        compose.runOnIdle {
            status = "Waiting for desktop"
            indicator = DrawerConversationIndicator.UNREAD
        }
        compose.mainClock.advanceTimeBy(96)
        assertEquals(width, titleWidth())
        assertEquals(right, rightEdge(synced), 1f)
        compose.mainClock.advanceTimeBy(250)
        assertEquals(width, titleWidth())
        assertEquals(right, rightEdge(pending), 1f)
        val gap = with(compose.density) { 6.dp.toPx() }
        val dot = compose.onNodeWithContentDescription(unread).fetchSemanticsNode()
        assertEquals(gap, compose.onNodeWithText(pending).fetchSemanticsNode().boundsInRoot.left - dot.boundsInRoot.right, 1f)
        compose.mainClock.autoAdvance = true
        compose.runOnIdle {
            status = "Synced"
            indicator = DrawerConversationIndicator.GENERATING
        }
        compose.waitForIdle()
        val spinner = compose.onNodeWithTag("DrawerGenerating", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(gap, compose.onNodeWithText(synced).fetchSemanticsNode().boundsInRoot.left - spinner.boundsInRoot.right, 1f)
        assertEquals(width, titleWidth())
        assertEquals(right, rightEdge(synced), 1f)
    }
}

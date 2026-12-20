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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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

    @Test fun deliveryUsesOneIconAndGivesAllUnusedSpaceToTheTitle() {
        var status by mutableStateOf<String?>("Synced")
        var indicator by mutableStateOf(DrawerConversationIndicator.NONE)
        lateinit var synced: String
        lateinit var pending: String
        lateinit var unread: String
        lateinit var question: String
        lateinit var approval: String
        compose.setContent {
            MaterialTheme {
                synced = stringResource(R.string.peer_synced)
                pending = stringResource(R.string.peer_pending_chat)
                unread = stringResource(R.string.conversation_unread_generation)
                question = stringResource(R.string.interaction_ask_user)
                approval = stringResource(R.string.interaction_approval)
                Row(Modifier.width(300.dp)) {
                    Text("Title", Modifier.weight(1f))
                    DrawerTrailingStatus(status, indicator, Color.White)
                }
            }
        }
        compose.waitForIdle()
        fun titleWidth() = compose.onNodeWithText("Title").fetchSemanticsNode().size.width
        fun icon(label: String) = compose.onNodeWithContentDescription(label).fetchSemanticsNode().boundsInRoot
        val right = icon(synced).right
        val width = titleWidth()
        compose.onNodeWithText(synced).assertDoesNotExist()
        compose.runOnIdle { status = "Some chats pending" }
        assertEquals(width, titleWidth())
        assertEquals(right, icon(pending).right, 1f)
        val gap = with(compose.density) { 8.dp.toPx() }
        compose.runOnIdle { indicator = DrawerConversationIndicator.UNREAD }
        val center = icon(unread).center
        val unreadWidth = titleWidth()
        compose.runOnIdle { indicator = DrawerConversationIndicator.GENERATING }
        compose.waitForIdle()
        val spinner = compose.onNodeWithTag("DrawerGenerating", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(gap, icon(pending).left - spinner.boundsInRoot.right, 1f)
        assertEquals(center.x, spinner.boundsInRoot.center.x, 1f)
        assertEquals(center.y, spinner.boundsInRoot.center.y, 1f)
        val runningWidth = titleWidth()
        assertEquals(unreadWidth, runningWidth)
        compose.runOnIdle { indicator = DrawerConversationIndicator.QUESTION }
        assertEquals(center.x, icon(question).center.x, 1f)
        assertEquals(runningWidth, titleWidth())
        compose.runOnIdle { indicator = DrawerConversationIndicator.APPROVAL }
        assertEquals(center.x, icon(approval).center.x, 1f)
        assertEquals(runningWidth, titleWidth())
        compose.runOnIdle { indicator = DrawerConversationIndicator.NONE; status = null }
        org.junit.Assert.assertTrue(titleWidth() > width && width > runningWidth)
    }
}

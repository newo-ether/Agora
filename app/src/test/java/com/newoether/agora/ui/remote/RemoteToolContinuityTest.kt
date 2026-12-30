package com.newoether.agora.ui.remote

import androidx.compose.ui.test.onNodeWithTag
import com.newoether.agora.model.ConversationTodoItem
import com.newoether.agora.remote.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w600dp-h850dp-mdpi")
internal class RemoteToolContinuityTest : RemoteConversationFixture() {
    @Test fun rowSurvivesRuntimeInvalidationAndCatalogReentry() {
        val chat = RemoteSession("native", "Example", "", 0)
        val live = RemoteRuntime("running", "turn", plan = listOf(ConversationTodoItem("Step")),
            goal = RemoteGoal("Finish", "active"))
        val page = RemoteConversationPage(emptyList(), null, emptyList(), live,
            agents = listOf(RemoteChildAgent("child", "Worker")))
        state = state.copy(session = chat, draftSessionId = null).withHistoryPage(page, live, true)
        show()
        val slots = listOf("todo", "goal", "subagents:${state.sessionKey(chat.id)}")
        fun ids() = slots.map {
            val node = compose.onNodeWithTag("tools-slot:$it").fetchSemanticsNode()
            assertTrue(it, node.size.width > 0)
            node.id
        }
        val before = ids()
        compose.runOnIdle { state = state.copy(runtime = null, loading = true) }
        assertEquals(before, ids())
        compose.runOnIdle { state = state.copy(session = chat) }
        assertEquals(before, ids())
        compose.runOnIdle { state = state.withHistoryPage(page, live, true) }
        assertEquals(before, ids())
    }
}

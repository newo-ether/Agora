package com.newoether.agora.webui

import io.mockk.coVerify
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebUiViewportTest {
    private val fixture = WebUiSyncTest()

    @Test fun staleOpenAndServerMoveCannotRedirectOrReplayTheCurrentWatch() = fixture.sync { send, received ->
        received()
        send("""{"type":"open","conversationId":"a","seq":4}""")
        send("""{"type":"watch","messageIds":["m1"]}""")
        verify(exactly = 1) { fixture.hydration.observeMessages("a", listOf("m1"), any()) }
        verify(exactly = 1) { fixture.conversations.observeMessageTopology("a") }
        coVerify(exactly = 1) { fixture.conversations.recoverConversationRuntime("a", any()) }

        send("""{"type":"open","seq":3}""")
        assertEquals(WebUiChatSession.OpenTarget("a", 4, false), fixture.openTarget.value)
        send("""{"type":"watch","messageIds":["m1"]}""")
        verify(exactly = 1) { fixture.hydration.observeMessages("a", listOf("m1"), any()) }

        fixture.openTarget.value = WebUiChatSession.OpenTarget(null, 4, true)
        runCurrent()
        fixture.openTarget.value = WebUiChatSession.OpenTarget("a", 4, true)
        runCurrent()
        verify(exactly = 1) { fixture.hydration.observeMessages("a", listOf("m1"), any()) }
        send("""{"type":"watch","messageIds":["m1"]}""")
        verify(exactly = 2) { fixture.hydration.observeMessages("a", listOf("m1"), any()) }
        coVerify(exactly = 2) { fixture.conversations.recoverConversationRuntime("a", any()) }
    }
}

package com.newoether.agora.remote

import com.newoether.agora.model.ConversationTodoItem
import org.junit.Assert.*
import org.junit.Test

internal class RemoteToolPreviewTest {
    private val caps = RemoteCapabilities(history = true, live = true, stop = true)
    private val adapter = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val device = RemoteDevice("device", "test", "", RemoteDeviceStatus.CONNECTED,
        adapters = listOf(adapter), multiAdapter = true)
    private val access = RemoteSessionAccess("scope", "canonical", "binding", caps)
    private val chat = RemoteSession("id", "title", "", 0, access = access)
    private val initial = RemoteState(devices = listOf(device), deviceId = device.id, session = chat,
        adapterSelections = mapOf(device.id to adapter.id))
    private val children = listOf(RemoteChildAgent("agent", "Research"))
    private val running = RemoteRuntime("running", "turn", plan = listOf(ConversationTodoItem("work")),
        goal = RemoteGoal("finish", "active"))
    private fun RemoteState.page(runtime: RemoteRuntime?, agents: List<RemoteChildAgent>?) =
        withHistoryPage(RemoteConversationPage(emptyList(), null, emptyList(), runtime, agents = agents), runtime, true)
    private val open = initial.page(running, children)
    private fun RemoteState.tools() = presentation.tools(this)

    @Test fun refreshAndReturnPreserveDisplayWithoutControls() {
        val sending = open.copy(runtime = null, loading = true)
        val left = sending.copy(session = null)
        assertNull(left.tools())
        val returned = left.copy(session = chat.copy(access = access.copy(binding = "new")))
        for (state in listOf(sending, returned, returned.page(null, null))) {
            assertEquals(RemoteToolPreview(running.plan, running.goal, children), state.tools())
            assertFalse(state.canStop)
            assertFalse(state.canReplyToPrompt)
        }
    }

    @Test fun suppliedRuntimeAndExplicitChildrenClearIndependently() {
        val idle = open.page(RemoteRuntime("idle"), null)
        assertEquals(RemoteToolPreview(emptyList(), null, children), idle.tools())
        assertNull(idle.page(null, emptyList()).tools())
        assertEquals(emptyList<RemoteChildAgent>(), open.page(null, emptyList()).tools()?.agents)
        assertEquals(running.goal, open.page(null, emptyList()).tools()?.goal)
    }

    @Test fun noCrossSessionScopeOrGrantLeak() {
        for (other in listOf(open.copy(session = chat.copy(id = "other")),
            open.copy(session = chat.copy(access = null)),
            open.copy(session = chat.copy(access = access.copy(canonicalSessionRef = "other"))),
            open.copy(session = chat.copy(access = access.copy(nativeScopeId = "other"))),
            open.copy(deviceId = "other"), open.copy(draftSessionId = chat.id),
            open.copy(failure = RemoteFailure.AUTHENTICATION))) assertNull(other.tools())
    }

    @Test fun evictionIsBounded() {
        var next = open
        repeat(8) { next = next.copy(session = chat.copy(id = "other$it")).page(running, children) }
        assertNull(next.copy(session = chat).tools())
        assertNotNull(next.tools())
    }
}

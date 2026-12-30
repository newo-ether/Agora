package com.newoether.agora.ui.remote

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.*
import com.newoether.agora.R
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.remote.*
import io.mockk.every
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "en-w400dp-h800dp-mdpi")
internal class RemoteModelActionsTest : RemoteConversationFixture() {
    private val caps = RemoteCapabilities(history = true, live = true, idleSend = true,
        controls = RemoteControls(messageActions = true))
    private val grant = RemoteMessageActions("answer", "native", regenerate = true, fork = true,
        delete = true, branchCount = 2)
    private val reply = ChatMessage(id = "answer", text = "Reply", participant = Participant.MODEL,
        runId = "earlier", status = MessageStatus.STOPPED)

    private fun frame(actions: RemoteMessageActions?, runtime: RemoteRuntime = RemoteRuntime("idle"),
        capabilities: RemoteCapabilities = caps): RemoteState {
        val adapter = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
            nativeScopeId = "scope", capabilities = caps)
        val session = RemoteSession("chat", "Chat", "", 0,
            access = RemoteSessionAccess("scope", "canonical", "binding", capabilities))
        val nodes = listOf(RemoteMessageNode(reply.id, "earlier", null, "assistant", 2, "body",
            reply.text.length, nativeId = reply.id, actions = actions, generationStatus = "stopped"))
        return state.copy(devices = state.devices.map { it.copy(adapters = listOf(adapter), multiAdapter = true) },
            adapterSelections = mapOf("device" to adapter.id), session = session, draftSessionId = null,
            hydrationEnabled = true, runtime = runtime, nodes = nodes,
            messageGroups = listOf(RemoteMessageGroup(reply, nodes)), stoppingOwner = null)
    }

    private fun change(next: RemoteState) {
        compose.runOnIdle { state = next; Snapshot.sendApplyNotifications() }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    private fun fork() = compose.onNodeWithContentDescription(text(R.string.conversation_fork_from_here))

    // Match the ordinary bar without adding Remote-only test tags or changing accessible labels.
    private fun regenerate(): SemanticsNodeInteraction {
        val fork = fork().assertIsDisplayed()
        val buttons = fork.onParent().onChildren().filter(hasClickAction())
        val forkId = fork.fetchSemanticsNode().id
        return buttons[buttons.fetchSemanticsNodes().indexOfFirst { it.id == forkId } - 1].assertIsDisplayed()
    }

    @Test fun stoppedHistoryKeepsItsControlsWhileBusyAndRegainsOnlyGrantedActions() {
        every { vm.observeMessage(any(), reply.id) } returns flowOf(reply)
        every { vm.cachedMessage(any(), reply.id) } returns reply
        state = frame(grant)
        val calls = mutableListOf<String>()
        every { vm.messageAction(state.accessOwner!!, reply.id, grant, any(), null, any()) } answers {
            calls += arg<String>(3)
            true
        }
        show()
        compose.mainClock.advanceTimeBy(1000)
        compose.mainClock.autoAdvance = false
        regenerate().assertIsEnabled()
        fork().assertIsEnabled()
        change(frame(null, RemoteRuntime("active", "newer")))
        regenerate().assertIsNotEnabled()
        fork().assertIsNotEnabled()

        val position = RemoteMessageActions(reply.id, "", branchCount = 2)
        change(frame(position, RemoteRuntime("active", "newer")))
        regenerate().assertIsNotEnabled()
        compose.onNodeWithText("1 / 2").assertIsDisplayed()
        compose.onAllNodes(hasAnySibling(hasText("1 / 2")) and hasClickAction() and isEnabled()).assertCountEquals(0)
        change(frame(grant, RemoteRuntime("idle", compacting = true)))
        regenerate().assertIsNotEnabled()
        change(frame(grant).copy(stoppingOwner = state.owner, stoppingAccessKey = state.attemptAccessKey))
        regenerate().assertIsNotEnabled()
        change(frame(grant, capabilities = caps.copy(controls = RemoteControls())))
        regenerate().assertIsNotEnabled()
        fork().assertIsNotEnabled()
        change(frame(grant.copy(regenerate = false)))
        regenerate().assertIsNotEnabled()
        fork().assertIsEnabled()
        change(frame(grant))
        regenerate().assertIsEnabled().performClick()
        assertEquals(listOf("regenerate"), calls)
    }
}

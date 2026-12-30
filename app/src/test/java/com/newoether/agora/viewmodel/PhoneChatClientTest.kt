package com.newoether.agora.viewmodel

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.Participant
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneChatClientTest {
    private class Fixture(scope: CoroutineScope) {
        val id = MutableStateFlow<String?>("a")
        val newChat = MutableStateFlow(false)
        val switching = MutableStateFlow(false)
        val model = MutableStateFlow("provider:model")
        val path = MutableStateFlow<List<ChatMessage>>(emptyList())
        val selection = mockk<ConversationSelectionController>()
        val projection = mockk<ConversationUiStateAssembler>()
        val scroll = ScrollRequestCoordinator()
        val accepted = mutableListOf<String>()

        init {
            every { selection.currentConversationId } returns id
            every { selection.isNewChatMode } returns newChat
            every { selection.isSwitching } returns switching
            every { selection.currentActiveModel } returns model
            every { projection.messages } returns path
        }

        val phone = PhoneChatClient(
            selection, projection, mockk(), scroll, mockk(), scope, {}, { it.uppercase() },
            accepted = { owner, message -> accepted += "$owner/$message" },
            frozen = { it == "a" },
        )
    }

    @Test fun acceptedHapticsFollowTheVisibleConversationOrNewWorkspace() = runTest {
        val fixture = Fixture(backgroundScope)
        fixture.phone.onSendAccepted("b", "ignored")
        fixture.phone.onSendAccepted("a", "send")
        fixture.id.value = null
        fixture.phone.onSendAccepted("b", "closed")
        fixture.newChat.value = true
        fixture.phone.onSendAccepted("new", "first")
        assertEquals(listOf("a/send", "new/first"), fixture.accepted)
        assertTrue(fixture.phone.isSubmissionFrozen("a"))
        assertFalse(fixture.phone.isSubmissionFrozen("b"))
    }

    @Test fun switchingOwnersReleasesTheWaitWithoutReplayingOldShareEvents() = runTest {
        val fixture = Fixture(backgroundScope)
        val wait = async { fixture.phone.awaitProjectedPath("a", "answer") }
        fixture.phone.showShareText("old")
        val share = async { fixture.phone.conversationShareText.first() }
        runCurrent()
        assertFalse(wait.isCompleted)
        assertFalse(share.isCompleted)
        fixture.id.value = "different"
        fixture.phone.showShareText("new")
        runCurrent()
        assertTrue(wait.isCompleted)
        assertEquals("NEW", share.await())
    }

    @Test fun staleNewChatAcceptanceNeverSuppressesTheNextOpenScroll() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val fixture = Fixture(backgroundScope)
            every { fixture.selection.publishAcceptedConversationIfOriginStillOpen("a", "m", 1L) } returns false
            every { fixture.selection.publishAcceptedConversationIfOriginStillOpen("b", "m", 2L) } returns true
            val first = async { fixture.phone.firstMessageCommitted.first() }
            runCurrent()
            assertFalse(fixture.phone.publishAcceptedNewConversation("a", "m", 1L))
            runCurrent()
            assertFalse(first.isCompleted)
            assertFalse(fixture.scroll.consumeOpenScrollSuppression())
            assertTrue(fixture.phone.publishAcceptedNewConversation("b", "m", 2L))
            assertTrue(fixture.scroll.consumeOpenScrollSuppression())
            assertEquals("b", first.await())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test fun switchingRejectsDeletionOnceAndRegenerationSamplesTheLatestOwnerAndPath() = runTest {
        val fixture = Fixture(backgroundScope)
        val runtime = mockk<ChatRuntime>()
        val actions = PhoneMessageCommands(runtime, fixture.phone, fixture.selection, fixture.projection)
        fixture.switching.value = true
        val results = mutableListOf<Boolean>()
        assertEquals(0, actions.deleteMessage("a") { results += it })
        assertEquals(listOf(false), results)
        verify(exactly = 0) { runtime.messageGeneration }

        fixture.switching.value = false
        fixture.id.value = "next"
        fixture.model.value = "p:second"
        val rows = listOf(ChatMessage(id = "target", text = "test", participant = Participant.USER))
        fixture.path.value = rows
        val controller = mockk<MessageGenerationController>()
        every { runtime.messageGeneration } returns controller
        every { controller.regenerate(fixture.phone, "next", "target", "p:second", rows) } returns true
        assertTrue(actions.regenerate("target"))
        verify(exactly = 1) { controller.regenerate(fixture.phone, "next", "target", "p:second", rows) }
    }
}

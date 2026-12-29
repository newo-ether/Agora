package com.newoether.agora.viewmodel

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.ConversationCommand
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEffect
import com.newoether.agora.model.RunEffectIdentity
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GenerationStopAdapterTest {
    @Test
    fun noOpenConversationOrRuntimeIsANoOp() {
        val fixture = Fixture(currentConversationId = null)

        fixture.stop()
        fixture.client.open = "missing"
        every { fixture.registry.get("missing") } returns null
        fixture.stop()

        verify(exactly = 0) { fixture.state.requestStop(null, any()) }
    }

    @Test
    fun phoneStopTargetsOnlyTheOwnerVisibleAtDispatch() {
        val fixture = Fixture()
        val snapshots = kotlinx.coroutines.flow.MutableStateFlow(ConversationGenerationSnapshot())
        every { fixture.state.generationSnapshot } returns snapshots
        fixture.stop()
        verify(exactly = 0) { fixture.state.requestStop(any(), any()) }
        snapshots.value = ConversationGenerationSnapshot(stopTarget = GenerationStopTarget(37))
        every { fixture.state.requestStop(37L, any()) } returns Job().apply { complete() }
        fixture.stop()
        verify(exactly = 1) { fixture.state.requestStop(37L, any()) }
    }

    @Test
    fun staleBrowserStopCannotMatchAnotherInstanceWithTheSameOwnerCounter() {
        val fixture = Fixture()
        val current = GenerationStopTarget(1)
        val stale = GenerationStopTarget(1)
        every { fixture.state.generationSnapshot } returns kotlinx.coroutines.flow.MutableStateFlow(
            ConversationGenerationSnapshot(stopTarget = current),
        )
        every { fixture.state.requestStop(1L, any()) } returns Job().apply { complete() }
        fixture.adapter.stopExpected("conversation", fixture.client, stale.requestId)
        verify(exactly = 0) { fixture.state.requestStop(any(), any()) }
        fixture.adapter.stopExpected("conversation", fixture.client, current.requestId)
        verify(exactly = 1) { fixture.state.requestStop(1L, any()) }
    }

    @Test
    fun missingStreamingOverlaySnapshotsOnlyVisibleInflightModelRows() {
        val fixture = Fixture()
        fixture.renderStore.replaceGraph(
            allMessages = listOf(USER, SENDING_MODEL, SUCCESS_MODEL),
            selectedChildren = emptyMap(),
        )
        fixture.stubStop(stoppedMessage = null)
        val capturedMessages = slot<List<ChatMessage>>()
        fixture.stubFinalization(
            outcome = ConversationGenerationState.StopFinalizationOutcome.RECORDED,
            success = true,
            capturedMessages = capturedMessages,
        )

        fixture.stop()

        assertEquals(listOf("sending"), capturedMessages.captured.map { it.id })
        assertEquals(MessageStatus.STOPPED, capturedMessages.captured.single().status)
        assertEquals(
            MessageStatus.STOPPED,
            fixture.renderStore.allMessages.single { it.id == "sending" }.status,
        )
        assertEquals(MessageStatus.SUCCESS, fixture.renderStore.allMessages
            .single { it.id == "success" }.status)
        verify(exactly = 1) { fixture.state.clearStoppedOverlay(IDENTITY) }
        assertTrue(fixture.failures.isEmpty())
    }

    @Test
    fun staleCompletionCannotClearOrCommitStoppedOverlay() {
        val fixture = Fixture()
        fixture.renderStore.commitGraph(
            committedMessages = listOf(USER, SENDING_MODEL),
            selectedChildren = emptyMap(),
            streamingMessage = SENDING_MODEL,
        )
        val stopped = SENDING_MODEL.copy(status = MessageStatus.STOPPED)
        fixture.stubStop(stoppedMessage = stopped)
        fixture.stubFinalization(
            outcome = ConversationGenerationState.StopFinalizationOutcome.REJECTED,
            success = true,
        )

        fixture.stop()

        assertEquals(MessageStatus.SENDING, fixture.renderStore.streamingMessage?.status)
        verify(exactly = 0) { fixture.state.clearStoppedOverlay(any()) }
        assertTrue(fixture.failures.isEmpty())
    }

    @Test
    fun acceptedPersistenceFailureReportsErrorWithoutClearingOverlay() {
        val fixture = Fixture()
        fixture.stubStop(stoppedMessage = SENDING_MODEL.copy(status = MessageStatus.STOPPED))
        fixture.stubFinalization(
            outcome = ConversationGenerationState.StopFinalizationOutcome.FAILED,
            success = false,
        )

        fixture.stop()

        assertEquals(listOf("failed"), fixture.failures)
        verify(exactly = 0) { fixture.state.clearStoppedOverlay(any()) }
    }

    @Test
    fun stoppedRowsReachEveryClientShowingTheConversationAndFailureOnlyTheOrigin() {
        val fixture = Fixture()
        val otherViewer = FakeChatClient(open = "conversation")
        val elsewhere = FakeChatClient(open = "another")
        fixture.clients.attach(otherViewer)
        fixture.clients.attach(elsewhere)
        listOf(fixture.renderStore, otherViewer.renderStore, elsewhere.renderStore).forEach {
            it.replaceGraph(allMessages = listOf(USER, SENDING_MODEL), selectedChildren = emptyMap())
        }
        fixture.stubStop(stoppedMessage = null)
        fixture.stubFinalization(
            outcome = ConversationGenerationState.StopFinalizationOutcome.FAILED,
            success = false,
        )

        fixture.stop()

        assertEquals(
            MessageStatus.STOPPED,
            otherViewer.renderStore.allMessages.single { it.id == "sending" }.status,
        )
        assertEquals(
            MessageStatus.SENDING,
            elsewhere.renderStore.allMessages.single { it.id == "sending" }.status,
        )
        assertEquals(listOf("failed"), fixture.failures)
        assertTrue(otherViewer.snackbars.isEmpty())
    }

    @Test
    fun fallbackStopCannotMutateAnotherRunOrReplaceAnotherClientsTerminalOutput() {
        val fixture = Fixture()
        val other = FakeChatClient(open = "conversation")
        fixture.clients.attach(other)
        val stale = SENDING_MODEL.copy(id = "foreign", runId = "unrelated")
        val finished = SENDING_MODEL.copy(text = "completed", status = MessageStatus.SUCCESS)
        fixture.renderStore.replaceGraph(listOf(USER, SENDING_MODEL, stale), emptyMap())
        other.renderStore.replaceGraph(listOf(USER, finished, stale), emptyMap())
        fixture.stubStop(stoppedMessage = null)
        val captured = slot<List<ChatMessage>>()
        fixture.stubFinalization(ConversationGenerationState.StopFinalizationOutcome.SETTLED, true, captured)
        fixture.stop()
        assertEquals(listOf("sending"), captured.captured.map { it.id })
        assertEquals(stale, fixture.renderStore.allMessages.single { it.id == "foreign" })
        assertEquals(finished, other.renderStore.allMessages.single { it.id == "sending" })
    }

    @Test
    fun stopSkipsTheProtectedPreviousGraphEvenIfThatClientSelectedTheNewIdFirst() {
        val fixture = Fixture()
        val ready = FakeChatClient(open = "conversation")
        val old = SENDING_MODEL.copy(id = "previous", runId = "previous-run")
        fixture.renderStore.replaceConversation(listOf(old), emptyMap(), owner = ConversationRenderOwner("previous"))
        ready.renderStore.replaceConversation(listOf(USER, SENDING_MODEL), emptyMap(),
            owner = ConversationRenderOwner("conversation"))
        fixture.clients.attach(ready)
        fixture.stubStop(stoppedMessage = null)
        val captured = slot<List<ChatMessage>>()
        fixture.stubFinalization(ConversationGenerationState.StopFinalizationOutcome.SETTLED, true, captured)
        fixture.stop()
        assertEquals(listOf(SENDING_MODEL.copy(status = MessageStatus.STOPPED)), captured.captured)
        assertEquals(listOf(old), fixture.renderStore.allMessages)
        assertEquals(MessageStatus.STOPPED, ready.renderStore.allMessages.last().status)
    }

    @Test
    fun lateFinalizationCannotWriteIntoReopenedClearedOrDetachedClientGraphs() {
        val fixture = Fixture()
        val cleared = FakeChatClient(open = "conversation")
        val detached = FakeChatClient(open = "conversation")
        val retained = FakeChatClient(open = "conversation")
        val newlyAttached = FakeChatClient(open = "conversation")
        listOf(cleared, detached, retained).forEach(fixture.clients::attach)
        fixture.renderStore.replaceConversation(listOf(USER), emptyMap(), owner = ConversationRenderOwner("conversation"))
        val stopped = SENDING_MODEL.copy(status = MessageStatus.STOPPED)
        fixture.stubStop(stopped)
        fixture.stubFinalization(ConversationGenerationState.StopFinalizationOutcome.SETTLED, true) {
            fixture.renderStore.replaceConversation(listOf(SUCCESS_MODEL), emptyMap(),
                owner = ConversationRenderOwner("conversation"))
            cleared.renderStore.clear()
            fixture.clients.detach(detached)
            fixture.clients.attach(newlyAttached)
        }
        fixture.stop()
        assertEquals(listOf(SUCCESS_MODEL), fixture.renderStore.allMessages)
        assertEquals(emptyList<ChatMessage>(), cleared.renderStore.allMessages)
        assertEquals(emptyList<ChatMessage>(), detached.renderStore.allMessages)
        assertEquals(emptyList<ChatMessage>(), newlyAttached.renderStore.allMessages)
        assertEquals(listOf(stopped), retained.renderStore.allMessages)
    }

    @Test
    fun unboundEmptyClientDoesNotHideAnotherClientsCurrentRun() {
        val fixture = Fixture()
        val ready = FakeChatClient(open = "conversation")
        ready.renderStore.replaceConversation(listOf(USER, SENDING_MODEL), emptyMap(),
            owner = ConversationRenderOwner("conversation"))
        fixture.clients.attach(ready)
        fixture.stubStop(stoppedMessage = null)
        val captured = slot<List<ChatMessage>>()
        fixture.stubFinalization(ConversationGenerationState.StopFinalizationOutcome.SETTLED, true, captured)
        fixture.stop()
        assertEquals(listOf(SENDING_MODEL.copy(status = MessageStatus.STOPPED)), captured.captured)
        assertEquals(MessageStatus.STOPPED, ready.renderStore.allMessages.last().status)
    }

    private class Fixture(currentConversationId: String? = "conversation") {
        val client = FakeChatClient(open = currentConversationId)
        val clients = ChatClients().also { it.attach(client) }
        val registry = mockk<ConversationStateRegistry>()
        val state = mockk<ConversationGenerationState>()
        val renderStore: ConversationRenderStore get() = client.renderStore
        val finalizer = mockk<GenerationFinalizer>()
        val failures: List<String> get() = client.snackbars
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val adapter = GenerationStopAdapter(
            registry = registry,
            clients = clients,
            finalizer = finalizer,
            failureText = { "failed" },
        )

        fun stop() = adapter.stop(client.open, client)

        init {
            every { registry.get("conversation") } returns state
            every { state.scope } returns scope
            every { state.clearStoppedOverlay(any()) } just Runs
        }

        fun stubStop(stoppedMessage: ChatMessage?) {
            every { state.generationSnapshot } returns kotlinx.coroutines.flow.MutableStateFlow(
                ConversationGenerationSnapshot(stopTarget = GenerationStopTarget(IDENTITY.ownerToken)),
            )
            every { state.requestStop(IDENTITY.ownerToken, any()) } answers {
                secondArg<(ConversationGenerationState.StopResult) -> Unit>().invoke(
                    ConversationGenerationState.StopResult(
                        stoppedMessage = stoppedMessage,
                        conversationId = "conversation",
                        runId = "run",
                        finalizationEffect = RunEffect.FinalizeStop(IDENTITY),
                    ),
                )
                completedJob()
            }
        }

        fun stubFinalization(
            outcome: ConversationGenerationState.StopFinalizationOutcome,
            success: Boolean,
            capturedMessages: io.mockk.CapturingSlot<List<ChatMessage>>? = null,
            beforeCompletion: () -> Unit = {},
        ) {
            coEvery { state.finishStopFinalization(any()) } returns outcome
            every {
                finalizer.launchStopFinalization(
                    scope = scope,
                    identity = IDENTITY,
                    messages = if (capturedMessages != null) capture(capturedMessages) else any(),
                    onFinalized = any(),
                )
            } answers {
                val callback = arg<suspend (ConversationCommand.PersistenceSettled) -> Unit>(3)
                beforeCompletion()
                runBlocking {
                    callback(ConversationCommand.PersistenceSettled(IDENTITY, success))
                }
                completedJob()
            }
        }

        private fun completedJob(): CompletableJob = Job().also { it.complete() }
    }

    private companion object {
        val IDENTITY = RunEffectIdentity(
            conversationId = "conversation",
            ownerToken = 1L,
            runId = "run",
            pass = 0,
            effectId = "stop-1",
        )
        val USER = ChatMessage(
            id = "user",
            text = "input",
            participant = Participant.USER,
            status = MessageStatus.SUCCESS,
        )
        val SENDING_MODEL = ChatMessage(
            id = "sending",
            runId = "run",
            parentId = "user",
            text = "partial",
            participant = Participant.MODEL,
            status = MessageStatus.SENDING,
        )
        val SUCCESS_MODEL = ChatMessage(
            id = "success",
            parentId = "user",
            text = "done",
            participant = Participant.MODEL,
            status = MessageStatus.SUCCESS,
        )
    }
}

package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.verify
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import com.newoether.agora.diagnostics.DeveloperDiagnostics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.SerializationException
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteViewModelTest : RemoteViewModelFixture() {
    @Test fun staleReadCannotReplaceNewSession() = runTest(dispatcher) {
        val gate = CompletableDeferred<RemoteConversationPage>()
        coEvery { client.conversation("session", null) } coAnswers { withContext(NonCancellable) { gate.await() } }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true); runCurrent()
        vm.selectSession(session); runCurrent()
        vm.selectSession(session.copy(id = "other")); runCurrent()
        gate.complete(bodyPage(listOf(RemoteMessage("stale", "t", null, "user", "old", 0)), null, emptyList()))
        runCurrent()
        assertEquals("other", vm.state.value.session?.id)
        assertNull(vm.animatedScrollRequest.value)
        assertTrue(vm.state.value.nodes.isEmpty())
        vm.setVisible(false)
    }

    @Test fun switchingSessionsDoesNotExposePreviousLastKnownModel() = runTest(dispatcher) {
        every { client.events(any()) } answers {
            val id = firstArg<String>()
            flow {
                if (id == "session") emit(bodyPage(
                    emptyList(), null, emptyList(), RemoteRuntime("idle", model = "old-model")))
                awaitCancellation()
            }
        }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true); runCurrent()
        vm.selectSession(session); runCurrent()
        assertEquals("old-model", vm.state.value.selectedModel)
        vm.selectSession(session.copy(id = "other")); runCurrent()
        assertNull(vm.state.value.runtime)
        assertNull(vm.state.value.selectedModel)
        vm.setVisible(false)
    }
    @Test fun sendAcceptanceIsBoundToOriginAndDoesNotClearEditedDraft() = runTest(dispatcher) {
        val gate = CompletableDeferred<String>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt(gate.await(), thirdArg()) }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm)
        vm.selectSession(session); vm.setVisible(true); runCurrent()
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "first"); vm.send(); runCurrent()
        vm.editDraft(owner, "second"); vm.selectSession(session.copy(id = "other"))
        gate.complete("queued"); runCurrent()
        assertEquals("second", vm.state.value.drafts[owner])
        assertEquals(RemoteDelivery.ACCEPTED, vm.state.value.attempts[owner]?.delivery)
        assertEquals("other", vm.state.value.session?.id)
        coVerify(exactly = 1) { client.sendReceipt("session", "first", any()) }
        val acceptedId = vm.state.value.attempts[owner]!!.clientId
        coEvery { client.conversation(any(), any()) } returns bodyPage(
            emptyList(), null, listOf(RemoteQueuedMessage("queue", acceptedId, "first")))
        vm.selectSession(session); vm.editDraft(owner, "first")
        vm.setVisible(true); runCurrent()
        assertEquals("first", vm.state.value.drafts[owner])
        assertEquals(RemoteDelivery.ACCEPTED, vm.state.value.attempts[owner]?.delivery)
        vm.setVisible(false)
    }

    @Test fun uncertainSendKeepsDraftAndCannotAutomaticallyRetry() = runTest(dispatcher) {
        val retry = CompletableDeferred<String>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws IOException("Lost response")
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.selectSession(session)
        vm.setVisible(true)
        runCurrent()
        val owner = requireNotNull(vm.state.value.owner)
        vm.editDraft(owner, "hello")
        vm.send()
        runCurrent()
        val unknown = requireNotNull(vm.state.value.attempts[owner])
        assertEquals(RemoteDelivery.UNKNOWN, unknown.delivery)
        assertEquals("hello", vm.state.value.drafts[owner])
        assertFalse(vm.state.value.canChooseModel)
        assertFalse(vm.state.value.canEditSettings)
        assertNull(vm.animatedScrollRequest.value)
        vm.refresh()
        runCurrent()
        advanceTimeBy(6000)
        runCurrent()
        vm.setVisible(false)
        advanceTimeBy(6000)
        runCurrent()
        vm.setVisible(true)
        runCurrent()
        assertEquals(unknown, vm.state.value.attempts[owner])
        assertEquals("hello", vm.state.value.drafts[owner])
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt(retry.await(), thirdArg()) }
        vm.send()
        vm.send()
        runCurrent()
        val pending = requireNotNull(vm.state.value.attempts[owner])
        assertEquals(RemoteDelivery.SUBMITTING, pending.delivery)
        assertNotEquals(unknown.clientId, pending.clientId)
        coVerify(exactly = 2) { client.sendReceipt(any(), any(), any(), any()) }
        val oldInput = RemoteMessage("old-input", "old-turn", unknown.clientId, "user", "hello", 1)
        coEvery { client.conversation(session.id, null) } returns bodyPage(
            listOf(oldInput), null, emptyList(), RemoteRuntime("idle", model = "model"),
        ).copy(inputReceipts = listOf(RemoteInputReceipt(unknown.clientId, "old-turn", oldInput.id)))
        vm.refresh()
        runCurrent()
        assertEquals(listOf(oldInput.id), vm.state.value.nodes.map { it.id })
        assertEquals(pending, vm.state.value.attempts[owner])
        assertEquals("hello", vm.state.value.drafts[owner])
        assertNull(vm.animatedScrollRequest.value)
        vm.editDraft(owner, "edited while retrying")
        retry.complete("retry-turn")
        runCurrent()
        val accepted = pending.copy(delivery = RemoteDelivery.ACCEPTED, turnId = "retry-turn")
        assertEquals(accepted, vm.state.value.attempts[owner])
        vm.send()
        vm.refresh()
        runCurrent()
        assertEquals(accepted, vm.state.value.attempts[owner])
        assertEquals("edited while retrying", vm.state.value.drafts[owner])
        assertNull(vm.animatedScrollRequest.value)
        coVerify(exactly = 2) { client.sendReceipt(any(), any(), any(), any()) }
        coVerify(exactly = 1) { client.sendReceipt(session.id, "hello", unknown.clientId, emptyList()) }
        coVerify(exactly = 1) { client.sendReceipt(session.id, "hello", pending.clientId, emptyList()) }
        coVerify(exactly = 0) { client.create(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun lateSendResponseAfterNativeConfirmationCannotChangeANewerAttempt() = runTest(dispatcher) {
        for (fails in listOf(false, true)) {
            val originalResponse = CompletableDeferred<Result<String>>()
            val retryResponse = CompletableDeferred<String>()
            val events = MutableSharedFlow<RemoteConversationPage>()
            var originalResumed = false
            every { client.events(any()) } returns events
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                val result = originalResponse.await()
                originalResumed = true
                RemoteSendReceipt(result.getOrThrow(), thirdArg())
            }
            val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
            val notices = mutableListOf<RemoteNotice>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.notices.collect { notices += it } }
            runCurrent()
            saveAndSelect(vm)
            vm.selectSession(session)
            vm.setVisible(true)
            runCurrent()
            assertTrue("Startup must not emit notices", notices.isEmpty())
            val owner = requireNotNull(vm.state.value.owner)
            vm.editDraft(owner, "original")
            vm.send()
            runCurrent()
            val original = requireNotNull(vm.state.value.attempts[owner])
            events.emit(bodyPage(listOf(RemoteMessage(
                "original-input", "original-turn", original.clientId, "user", "original", 1,
            )), null, emptyList(), RemoteRuntime("idle", model = "model")))
            runCurrent()
            assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
            vm.completeAnimatedScroll(requireNotNull(vm.animatedScrollRequest.value).id)
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt(retryResponse.await(), thirdArg()) }
            vm.editDraft(owner, "next input")
            vm.send()
            runCurrent()
            val pending = requireNotNull(vm.state.value.attempts[owner])
            assertEquals(RemoteDelivery.SUBMITTING, pending.delivery)
            assertNotEquals(original.clientId, pending.clientId)
            vm.editDraft(owner, "newer unsent draft")
            originalResponse.complete(if (fails) Result.failure(IOException("Late lost response"))
                else Result.success("original-turn"))
            runCurrent()
            assertTrue("The older response must actually resume", originalResumed)
            assertTrue("The older completed attempt must not emit a notice", notices.isEmpty())
            assertEquals(pending, vm.state.value.attempts[owner])
            assertEquals("newer unsent draft", vm.state.value.drafts[owner])
            assertNull(vm.animatedScrollRequest.value)
            retryResponse.complete("next-turn")
            runCurrent()
            assertEquals(pending.copy(delivery = RemoteDelivery.ACCEPTED, turnId = "next-turn"),
                vm.state.value.attempts[owner])
            assertEquals("newer unsent draft", vm.state.value.drafts[owner])
            coVerify(exactly = 1) { client.sendReceipt(session.id, "original", original.clientId, emptyList()) }
            coVerify(exactly = 1) { client.sendReceipt(session.id, "next input", pending.clientId, emptyList()) }
            vm.setVisible(false)
        }
        coVerify(exactly = 4) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun unavailableRuntimeAllowsExplicitSendAndShowsNativeRejectionWithoutReplay() = runTest(dispatcher) {
        val detail = "Original desktop owner is unavailable; refresh before continuing"
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws FiloHttpException(409, detail = detail)
        for (status in listOf("notLoaded", "systemError")) {
            coEvery { client.conversation(any(), any()) } returns bodyPage(emptyList(), null, emptyList())
                .copy(runtime = RemoteRuntime(status, model = "model"))
            val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
            saveAndSelect(vm)
            vm.selectSession(session); vm.setVisible(true); runCurrent()
            val owner = vm.state.value.owner!!
            assertEquals(status, vm.state.value.runtime?.status)
            vm.editDraft(owner, "hello")
            repeat(2) {
                vm.send(); runCurrent()
                val notice = vm.notices.first()
                assertEquals("send_failed", notice.stage)
                assertEquals(detail, notice.detail)
                assertFalse(notice.canRetryRead)
                assertEquals(RemoteDelivery.REJECTED, vm.state.value.attempts[owner]?.delivery)
                assertEquals("hello", vm.state.value.drafts[owner])
            }
            vm.setVisible(false)
        }
        coVerify(exactly = 4) { client.sendReceipt(any(), "hello", any()) }
    }

    @Test fun acceptedSendRequestsOneOwnedScrollAndNavigationClearsIt() = runTest(dispatcher) {
        val gate = CompletableDeferred<String>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt(gate.await(), thirdArg()) }
        coEvery { client.conversation(any(), any()) } returns bodyPage(
            listOf(
                RemoteMessage("tail", "turn", null, "assistant", "Previous answer", 1),
                RemoteMessage("tool", "turn", null, "assistant", "", 1,
                    RemoteActivity("tool", toolName = "exec", state = "succeeded")),
            ), null, emptyList())
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm)
        vm.selectSession(session); vm.setVisible(true); runCurrent()
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "hello"); vm.send(); runCurrent()
        assertEquals(RemoteDelivery.SUBMITTING, vm.state.value.attempts[owner]?.delivery)
        assertNull(vm.animatedScrollRequest.value)
        gate.complete("turn"); runCurrent()
        assertEquals(RemoteDelivery.ACCEPTED, vm.state.value.attempts[owner]?.delivery)
        assertEquals("hello", vm.state.value.drafts[owner])
        assertNull(vm.animatedScrollRequest.value)
        val clientId = vm.state.value.attempts[owner]!!.clientId
        coEvery { client.conversation(any(), any()) } returns bodyPage(
            listOf(RemoteMessage("sent", "turn", clientId, "user", "hello", 2)), null, emptyList())
        vm.refresh(); vm.state.first { it.attempts[owner]?.delivery == RemoteDelivery.DELIVERED }
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        assertNull(vm.state.value.drafts[owner])
        val request = vm.animatedScrollRequest.value!!
        assertEquals(owner, request.conversationId)
        assertEquals("sent", request.targetMessageId)
        assertEquals(com.newoether.agora.viewmodel.AnimatedScrollDestination.ABSOLUTE_BOTTOM, request.destination)
        vm.completeAnimatedScroll(request.id + 1)
        assertEquals(request, vm.animatedScrollRequest.value)
        vm.completeAnimatedScroll(request.id)
        assertNull(vm.animatedScrollRequest.value)
        vm.refresh(); runCurrent()
        assertNull(vm.animatedScrollRequest.value)
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt("second-turn", thirdArg()) }
        vm.editDraft(owner, "next"); vm.send(); runCurrent()
        assertNull(vm.animatedScrollRequest.value)
        val nextId = vm.state.value.attempts[owner]!!.clientId
        coEvery { client.conversation(any(), any()) } returns bodyPage(
            listOf(RemoteMessage("next", "second-turn", nextId, "user", "next", 3)), null, emptyList())
        vm.refresh(); runCurrent()
        assertNotNull(vm.animatedScrollRequest.value)
        vm.selectSession(session.copy(id = "other"))
        assertNull(vm.animatedScrollRequest.value)
        vm.setVisible(false)
    }

    @Test fun malformedAcceptedResponseIsUnknownRatherThanRejected() = runTest(dispatcher) {
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws SerializationException("Invalid response")
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm)
        vm.selectSession(session); vm.setVisible(true); runCurrent()
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "hello"); vm.send(); runCurrent()
        assertEquals(RemoteDelivery.UNKNOWN, vm.state.value.attempts[owner]?.delivery)
        assertEquals("hello", vm.state.value.drafts[owner])
        vm.setVisible(false)
    }

    @Test fun nativeEventBeforeLostReceiptConfirmsOnceAndDisconnectInvalidatesRuntime() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        every { client.events(any()) } returns events
        val response = CompletableDeferred<String>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt(response.await(), thirdArg()) }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        val running = RemoteRuntime("active", "turn", "model", 1234, 256000)
        events.emit(bodyPage(emptyList(), null, emptyList(), running)); runCurrent()
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "hello"); vm.send(); runCurrent()
        val id = vm.state.value.attempts[owner]!!.clientId
        val message = RemoteMessage("sent", "turn", id, "user", "hello", 1)
        events.emit(bodyPage(listOf(message), null, emptyList(), running)); runCurrent()
        val scroll = vm.animatedScrollRequest.value
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        response.completeExceptionally(IOException("Lost receipt")); runCurrent()
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        assertEquals(scroll, vm.animatedScrollRequest.value)
        assertEquals(1234, vm.state.value.runtime?.contextTokens)
        vm.setVisible(false)
        assertNull(vm.state.value.runtime)
        vm.editDraft(owner, "offline"); vm.send(); runCurrent()
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun nativeGenerationChangesAreVisibleBeforeAnyMessageOrLocalSubmission() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        every { client.events(any()) } returns events
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "native-turn")))
        runCurrent()
        assertTrue(vm.state.value.runtime!!.isRunning)
        assertEquals("native-turn", vm.state.value.runtime?.activeTurnId)
        assertTrue(vm.state.value.nodes.isEmpty())
        assertTrue(vm.state.value.attempts.isEmpty())
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle")))
        runCurrent()
        assertFalse(vm.state.value.runtime!!.isRunning)
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        coVerify(exactly = 0) { client.stop(any(), any()) }
        vm.setVisible(false)
    }

    @Test fun stopReceiptFirstKeepsBusyUntilNativeTurnEndsAndBlocksDuplicateActions() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val receipt = CompletableDeferred<Unit>()
        every { client.events(any()) } returns events
        coEvery { client.stop(any(), any()) } coAnswers { receipt.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "turn")))
        runCurrent()
        vm.stop(); vm.stop(); runCurrent()
        assertTrue(vm.state.value.isStopping)
        assertTrue(vm.state.value.controlling)
        receipt.complete(Unit); runCurrent()
        assertTrue(vm.state.value.isStopping)
        assertFalse(vm.state.value.controlling)
        vm.editDraft(vm.state.value.owner!!, "cannot send while stopping")
        vm.send(); vm.stop(); vm.setModel("model"); runCurrent()
        coVerify(exactly = 1) { client.stop("session", "turn") }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        coVerify(exactly = 0) { client.setModel(any(), any()) }
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle")))
        runCurrent()
        assertFalse(vm.state.value.isStopping)
        assertNull(vm.state.value.stoppingTurnId)
        vm.setVisible(false)
    }

    @Test fun nativeTurnEndFirstKeepsBusyUntilStopReceiptArrives() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val receipt = CompletableDeferred<Unit>()
        every { client.events(any()) } returns events
        coEvery { client.stop(any(), any()) } coAnswers { receipt.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "turn")))
        runCurrent(); vm.stop(); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle")))
        runCurrent()
        assertTrue(vm.state.value.isStopping)
        receipt.complete(Unit); runCurrent()
        assertFalse(vm.state.value.isStopping)
        assertFalse(vm.state.value.controlling)
        vm.setVisible(false)
    }

    @Test fun failedStopEndsBusyWithoutInventingIdleOrAutomaticallyRetrying() = runTest(dispatcher) {
        coEvery { client.conversation(any(), any()) } returns bodyPage(
            emptyList(), null, emptyList(), RemoteRuntime("active", "turn"))
        coEvery { client.stop(any(), any()) } throws IOException("Lost Stop receipt")
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        vm.stop(); runCurrent()
        assertFalse(vm.state.value.isStopping)
        assertFalse(vm.state.value.controlling)
        assertEquals(RemoteFailure.NETWORK, vm.state.value.failure)
        assertTrue(vm.state.value.runtime!!.isRunning)
        coVerify(exactly = 1) { client.stop("session", "turn") }
        vm.setVisible(false)
    }

    @Test fun disconnectWhileAwaitingNativeStopKeepsBusyUntilExactTurnEvidenceReturns() = runTest(dispatcher) {
        val disconnect = CompletableDeferred<Unit>()
        every { client.events(any()) } returns flow {
            emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "turn")))
            disconnect.await()
            throw IOException("Stream disconnected")
        }
        coEvery { client.stop(any(), any()) } returns Unit
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        vm.stop(); runCurrent()
        assertTrue(vm.state.value.isStopping)
        disconnect.complete(Unit); runCurrent()
        assertTrue(vm.state.value.isStopping)
        assertEquals("turn", vm.state.value.stoppingTurnId)
        assertNull(vm.state.value.runtime)
        every { client.events(any()) } returns flow {
            emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle", completedTurnId = "turn")))
            awaitCancellation()
        }
        vm.refresh(); runCurrent()
        assertFalse(vm.state.value.isStopping)
        vm.stop(); vm.send(); runCurrent()
        coVerify(exactly = 1) { client.stop("session", "turn") }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun lateStopReceiptCannotChangeAnotherSessionsGeneration() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val receipt = CompletableDeferred<Unit>()
        every { client.events(any()) } returns events
        coEvery { client.stop(any(), any()) } coAnswers { receipt.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "old-turn")))
        runCurrent(); vm.stop(); runCurrent()
        vm.selectSession(session.copy(id = "other")); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "other-turn")))
        runCurrent()
        assertFalse(vm.state.value.isStopping)
        receipt.complete(Unit); runCurrent()
        assertFalse(vm.state.value.isStopping)
        assertEquals("other-turn", vm.state.value.runtime?.activeTurnId)
        assertTrue(vm.state.value.runtime!!.isRunning)
        coVerify(exactly = 1) { client.stop("session", "old-turn") }
        coVerify(exactly = 0) { client.stop("other", any()) }
        vm.setVisible(false)
    }

    @Test fun replacementTurnEndsOnlyTheOriginalPendingStop() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        every { client.events(any()) } returns events
        coEvery { client.stop(any(), any()) } returns Unit
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.selectSession(session); vm.setVisible(true); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "old-turn")))
        runCurrent(); vm.stop(); runCurrent()
        assertTrue(vm.state.value.isStopping)
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "new-turn")))
        runCurrent()
        assertFalse(vm.state.value.isStopping)
        assertEquals("new-turn", vm.state.value.runtime?.activeTurnId)
        assertTrue(vm.state.value.runtime!!.isRunning)
        coVerify(exactly = 1) { client.stop("session", "old-turn") }
        coVerify(exactly = 0) { client.stop("session", "new-turn") }
        vm.setVisible(false)
    }

    @Test fun newChatEntryAndRepeatedPlusStayLocalAndFocusWithoutRuntime() = runTest(dispatcher) {
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.setVisible(true); runCurrent()
        vm.newSession()
        val owner = vm.state.value.owner!!
        assertTrue(vm.state.value.isDraft)
        assertEquals(owner, vm.state.value.composerFocusOwner)
        assertNull(vm.state.value.runtime)
        assertFalse(vm.state.value.loading)
        assertFalse(vm.state.value.controlling)
        assertEquals("model", vm.state.value.selectedModel)
        vm.editDraft(owner, "keep this draft")
        vm.newSession(); vm.refresh(); vm.setVisible(false); vm.setVisible(true); runCurrent()
        assertEquals(owner, vm.state.value.owner)
        assertEquals("keep this draft", vm.state.value.drafts[owner])
        coVerify(exactly = 1) { client.connect() }
        coVerify(exactly = 1) { client.models() }
        coVerify(exactly = 1) { client.sessions(any()) }
        coVerify(exactly = 0) { client.create(any(), any(), any(), any()) }
        coVerify(exactly = 0) { client.conversation(any(), any()) }
        verify(exactly = 0) { client.events(any()) }
        vm.selectDevice(null); vm.setVisible(false)
        coVerify(exactly = 0) { client.create(any(), any(), any(), any()) }
    }

    @Test fun firstSendCreatesOnceAndPromotesWithoutReplacingComposerOrEditedDraft() = runTest(dispatcher) {
        val created = CompletableDeferred<RemoteSession>()
        val events = MutableSharedFlow<RemoteConversationPage>()
        coEvery { client.create(any(), any(), any(), any()) } coAnswers {
            assertEquals("hello", firstArg<String>())
            created.await()
        }
        coEvery { client.models() } returns listOf(
            RemoteModel("model", "Model", true), RemoteModel("chosen", "Chosen"))
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt("turn", thirdArg()) }
        every { client.events(any()) } returns events
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.setVisible(true); runCurrent()
        vm.newSession()
        val owner = vm.state.value.owner!!
        vm.completeComposerFocus(owner)
        vm.setModel("chosen"); runCurrent()
        assertEquals("chosen", vm.state.value.selectedModel)
        vm.editDraft(owner, "hello"); vm.send(); vm.send(); runCurrent()
        assertEquals(RemoteDelivery.SUBMITTING, vm.state.value.attempts[owner]?.delivery)
        coVerify(exactly = 1) { client.create(any(), any(), any(), any()) }
        vm.editDraft(owner, "edited while creating")
        created.complete(RemoteSession("native", "New", "/host/default", 1)); runCurrent()
        val attempt = vm.state.value.attempts[owner]!!
        assertEquals(owner, vm.state.value.owner)
        assertEquals("native", vm.state.value.session?.id)
        assertFalse(vm.state.value.isDraft)
        assertNull(vm.state.value.composerFocusOwner)
        assertEquals("edited while creating", vm.state.value.drafts[owner])
        assertEquals(RemoteDelivery.ACCEPTED, attempt.delivery)
        coVerify(exactly = 1) {
            client.create("hello", attempt.clientId, emptyList(), RemoteSettings(model = "chosen"))
        }
        coVerify(exactly = 0) { client.setModel(any(), any()) }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        events.emit(bodyPage(
            listOf(RemoteMessage("user", "turn", attempt.clientId, "user", "hello", 1)),
            null, emptyList(), RemoteRuntime("active", "turn", "chosen")))
        runCurrent()
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        assertEquals("edited while creating", vm.state.value.drafts[owner])
        assertEquals(owner, vm.animatedScrollRequest.value?.conversationId)
        val native = vm.state.value.session!!
        vm.selectSession(null); runCurrent()
        vm.selectSession(native); runCurrent()
        assertEquals(owner, vm.state.value.owner)
        assertEquals("edited while creating", vm.state.value.drafts[owner])
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        vm.setVisible(false)
    }

    @Test fun lateFirstSendCreationDoesNotNavigateOrSendAfterBack() = runTest(dispatcher) {
        val created = CompletableDeferred<RemoteSession>()
        coEvery { client.create(any(), any(), any(), any()) } coAnswers { created.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.setVisible(true); runCurrent()
        vm.newSession()
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "hello"); vm.send(); vm.send(); runCurrent()
        vm.selectDevice(null)
        created.complete(RemoteSession("new", "New", "/host/default", 1)); runCurrent()
        assertNull(vm.state.value.session)
        assertEquals(RemoteDelivery.ACCEPTED, vm.state.value.attempts[owner]?.delivery)
        assertTrue(vm.state.value.sessionOwners.any { (key, value) -> key.endsWith("/new") && value == owner })
        assertEquals("hello", vm.state.value.drafts[owner])
        coVerify(exactly = 1) { client.create(any(), any(), any(), any()) }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun unknownCreationKeepsDraftAndNeverAutomaticallyRetries() = runTest(dispatcher) {
        val created = CompletableDeferred<RemoteSession>()
        coEvery { client.create(any(), any(), any(), any()) } throws IOException("Lost creation receipt")
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true)
        runCurrent()
        vm.newSession()
        val owner = requireNotNull(vm.state.value.owner)
        vm.editDraft(owner, "hello")
        vm.send()
        runCurrent()
        val unknown = requireNotNull(vm.state.value.attempts[owner])
        assertEquals(RemoteDelivery.UNKNOWN, unknown.delivery)
        assertTrue(vm.state.value.isDraft)
        assertEquals("hello", vm.state.value.drafts[owner])
        vm.refresh()
        vm.setVisible(false)
        advanceTimeBy(6000)
        runCurrent()
        vm.setVisible(true)
        runCurrent()
        advanceTimeBy(6000)
        runCurrent()
        assertEquals(unknown, vm.state.value.attempts[owner])
        assertEquals("hello", vm.state.value.drafts[owner])
        coVerify(exactly = 1) { client.create(any(), any(), any(), any()) }
        coEvery { client.create(any(), any(), any(), any()) } coAnswers { created.await() }
        vm.send()
        vm.send()
        runCurrent()
        val pending = requireNotNull(vm.state.value.attempts[owner])
        assertEquals(RemoteDelivery.SUBMITTING, pending.delivery)
        assertNotEquals(unknown.clientId, pending.clientId)
        coVerify(exactly = 2) { client.create(any(), any(), any(), any()) }
        vm.editDraft(owner, "edited while creating again")
        created.complete(RemoteSession("retry-native", "New", "/host/default", 1, acceptedTurnId = "retry-turn"))
        runCurrent()
        assertEquals(owner, vm.state.value.owner)
        assertEquals("retry-native", vm.state.value.session?.id)
        assertFalse(vm.state.value.isDraft)
        assertEquals(pending.copy(delivery = RemoteDelivery.ACCEPTED, turnId = "retry-turn"),
            vm.state.value.attempts[owner])
        assertEquals("edited while creating again", vm.state.value.drafts[owner])
        vm.send()
        runCurrent()
        coVerify(exactly = 2) { client.create(any(), any(), any(), any()) }
        coVerify(exactly = 1) { client.create("hello", unknown.clientId, emptyList(), RemoteSettings(model = "model")) }
        coVerify(exactly = 1) { client.create("hello", pending.clientId, emptyList(), RemoteSettings(model = "model")) }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun pendingModelCatalogDoesNotBlockDraftAndCompletesWithoutNewRequest() = runTest(dispatcher) {
        val catalog = CompletableDeferred<List<RemoteModel>>()
        coEvery { client.models() } coAnswers { catalog.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.setVisible(true); runCurrent()
        assertTrue(vm.state.value.modelsLoading)
        vm.newSession()
        val owner = vm.state.value.owner
        assertEquals(owner, vm.state.value.composerFocusOwner)
        assertTrue(vm.state.value.isDraft)
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.selectedModel)
        catalog.complete(listOf(RemoteModel("model", "Model", true))); runCurrent()
        assertEquals(owner, vm.state.value.owner)
        assertFalse(vm.state.value.modelsLoading)
        assertEquals("model", vm.state.value.selectedModel)
        coVerify(exactly = 1) { client.models() }
        coVerify(exactly = 0) { client.create(any(), any(), any(), any()) }
        verify(exactly = 0) { client.events(any()) }
        vm.setVisible(false)
    }

    @Test fun failedModelCatalogRequiresExplicitRetryBeforeAnyCreation() = runTest(dispatcher) {
        val catalog = CompletableDeferred<List<RemoteModel>>()
        coEvery { client.models() } coAnswers { catalog.await() }
        coEvery { client.create(any(), any(), any(), any()) } returns RemoteSession("native", "New", "/host/default", 1)
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt("turn", thirdArg()) }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.setVisible(true); runCurrent()
        vm.newSession()
        catalog.completeExceptionally(IOException("Offline model catalog")); runCurrent()
        assertFalse(vm.state.value.modelsLoading)
        assertNull(vm.state.value.selectedModel)
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "hello"); vm.send(); runCurrent()
        coVerify(exactly = 0) { client.create(any(), any(), any(), any()) }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        assertTrue(vm.state.value.attempts.isEmpty())
        assertEquals("hello", vm.state.value.drafts[owner])
        coEvery { client.models() } returns listOf(RemoteModel("model", "Model", true))
        vm.refreshModels(); runCurrent()
        vm.send(); runCurrent()
        coVerify(exactly = 1) { client.create("hello", any(), emptyList(), RemoteSettings(model = "model")) }
        assertEquals(owner, vm.state.value.owner)
        vm.setVisible(false)
    }

    @Test fun diagnosticsCaptureCategoriesWithoutCredentialsOrExceptionContent() = runTest(dispatcher) {
        val events = mutableListOf<String>()
        mockkObject(DeveloperDiagnostics)
        every { DeveloperDiagnostics.recordHttpStage(any(), any(), any(), any()) } answers {
            events += "${firstArg<Any>()} ${secondArg<String>()} ${arg<String>(3)}"
        }
        try {
            coEvery { connections.load() } returns listOf(RemoteConnection("Computer", "http://computer/", "PRIVATE_TOKEN"))
            coEvery { client.sessions(any()) } throws IOException("PRIVATE_PAYLOAD http://private-host/")
            val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
            vm.setVisible(true); vm.selectDevice("http://computer/"); runCurrent()
            // Authenticated health succeeds: keep the raw network cause in diagnostics,
            // but report a failed session request instead of an unreachable device.
            assertEquals(RemoteFailure.SERVICE, vm.state.value.failure)
            coEvery { client.sessions(any()) } throws FiloHttpException(401)
            vm.refresh(); runCurrent()
            assertEquals(RemoteFailure.AUTHENTICATION, vm.state.value.failure)
            coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(session), null)
            vm.refresh(); runCurrent()
            assertNull(vm.state.value.failure)
            vm.setVisible(false)
            assertTrue(events.any { it.contains("restore_completed") })
            assertTrue(events.any { it.contains("read_failed.NETWORK.IOException") })
            assertTrue(events.any { it.contains("AUTHENTICATION") && it.contains("code=401") })
            assertFalse(events.any { it.contains("PRIVATE_") || it.contains("http://") })
        } finally { unmockkObject(DeveloperDiagnostics) }
    }
    @Test fun unloadedOriginalTaskStillLoadsModelsAndDispatchesExplicitSend() = runTest(dispatcher) {
        coEvery { client.conversation("history", any()) } returns bodyPage(
            emptyList(), null, emptyList(), RemoteRuntime("notLoaded"))
        coEvery { client.sendReceipt("history", any(), any()) } throws FiloHttpException(409, detail = "Original owner unavailable")
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        vm.setVisible(true); saveAndSelect(vm)
        vm.selectSession(session.copy(id = "history")); runCurrent()
        assertEquals("notLoaded", vm.state.value.runtime?.status)
        assertEquals("model", vm.state.value.models.single().id)
        verify(exactly = 1) { client.events("history") }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        vm.editDraft(vm.state.value.owner!!, "Explicit input")
        vm.send(); runCurrent()
        coVerify(exactly = 1) { client.sendReceipt("history", "Explicit input", any()) }
        assertEquals("Explicit input", vm.state.value.drafts[vm.state.value.owner])
        assertFalse(vm.state.value.controlling)
        vm.setVisible(false)
    }

    @Test fun olderPageLoadingEndsOnFailureAndDoesNotSurviveNavigation() = runTest(dispatcher) {
        val page = CompletableDeferred<RemoteConversationPage>()
        coEvery { client.conversation("history", null) } returns bodyPage(listOf(
            RemoteMessage("recent", "turn", null, "assistant", "Recent history", 2)), "older", emptyList(), RemoteRuntime("notLoaded"))
        coEvery { client.conversation("history", "older") } coAnswers { page.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        vm.setVisible(true); saveAndSelect(vm)
        vm.selectSession(session.copy(id = "history")); vm.state.first { it.historyCursor == "older" && it.nodes.isNotEmpty() }
        assertFalse(vm.state.value.loading)
        coVerify(exactly = 0) { client.conversation("history", "older") }
        vm.loadMore(); vm.state.first { it.loadingMore }
        assertTrue(vm.state.value.loadingMore)
        page.completeExceptionally(IOException("offline")); vm.state.first { it.failure == RemoteFailure.NETWORK }
        assertFalse(vm.state.value.loadingMore)
        assertEquals(RemoteFailure.NETWORK, vm.state.value.failure)
        vm.selectSession(null); runCurrent()
        assertFalse(vm.state.value.loadingMore)
        vm.setVisible(false)
    }

    @Test fun openingReadsOneBodyPageAndOlderAdmissionKeepsExistingItemsUnchanged() = runTest(dispatcher) {
        val historical = session.copy(id = "historical")
        val recent = RemoteMessage("recent", "turn", null, "assistant", "Recent history", 2)
        val older = RemoteMessage("older", "old-turn", null, "user", "Earlier history", 1)
        coEvery { client.conversation("historical", null) } returns
            bodyPage(listOf(recent), "older", emptyList(), RemoteRuntime("active", "turn", "model"))
        coEvery { client.conversation("historical", "older") } returns
            bodyPage(listOf(older), null, emptyList(), RemoteRuntime("notLoaded"))
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        vm.setVisible(true); saveAndSelect(vm)
        vm.selectSession(historical); vm.state.first { it.nodes.isNotEmpty() }
        assertEquals(listOf(recent.id), vm.state.value.nodes.map { it.id })
        assertFalse(vm.state.value.loading)
        coVerify(exactly = 0) { client.conversation("historical", "older") }
        val group = vm.state.value.messageGroups.single()
        assertEquals(recent.text, vm.cachedMessage(vm.state.value.owner!!, group.stub.id)!!.text)
        vm.loadMore(); runCurrent()
        assertEquals(listOf(older.id, recent.id), vm.state.value.nodes.map { it.id })
        assertEquals(group, vm.state.value.messageGroups.last())
        coVerify(exactly = 1) { client.conversation("historical", null) }
        coVerify(exactly = 1) { client.conversation("historical", "older") }
        verify(exactly = 1) { client.events("historical") }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        coVerify(exactly = 0) { client.stop(any(), any()) }
        coVerify(exactly = 0) { client.setModel(any(), any()) }
        vm.setVisible(false)
    }

    @Test fun sessionActionsWaitForNativeSuccessAndKeepFailuresInTheList() = runTest(dispatcher) {
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        vm.setVisible(true); saveAndSelect(vm)
        coEvery { client.rename(session.id, "Requested") } returns session.copy(title = "Native name")
        vm.renameSession(session.id, "Requested"); runCurrent()
        assertEquals("Native name", vm.state.value.sessions.single().title)
        coEvery { client.archiveSession(session.id) } throws FiloHttpException(502)
        vm.archiveSession(session.id); runCurrent()
        assertEquals(session.id, vm.state.value.sessions.single().id)
        assertEquals(RemoteFailure.SERVICE, vm.state.value.failure)
        coVerify(exactly = 1) { client.archiveSession(session.id) }
        coEvery { client.archiveSession(session.id) } returns Unit
        vm.archiveSession(session.id); runCurrent()
        assertTrue(vm.state.value.sessions.isEmpty())
        coVerify(exactly = 2) { client.archiveSession(session.id) }
        vm.setVisible(false)
    }

    @Test fun lateSessionArchiveCannotAlterAnotherDeviceOrSubmitTwice() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        coEvery { client.archiveSession(session.id) } coAnswers { withContext(NonCancellable) { gate.await() } }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        vm.setVisible(true); saveAndSelect(vm)
        vm.archiveSession(session.id); vm.archiveSession(session.id); runCurrent()
        assertEquals(listOf(session), vm.state.value.sessions)
        vm.selectDevice(null); runCurrent()
        gate.complete(Unit); runCurrent()
        assertNull(vm.state.value.deviceId)
        assertTrue(vm.state.value.sessions.isEmpty())
        coVerify(exactly = 1) { client.archiveSession(session.id) }
        vm.setVisible(false)
    }
}

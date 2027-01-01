package com.newoether.agora.remote

import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteControllerRecoveryTest : RemoteViewModelFixture() {
    private fun TestScope.open(events: MutableSharedFlow<RemoteConversationPage>? = null): RemoteViewModel {
        if (events != null) every { client.events(any()) } returns events
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        backgroundScope.launch(dispatcher, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { vm.setVisible(false) }
        }
        runCurrent(); saveAndSelect(vm); vm.setVisible(true); runCurrent()
        vm.selectSession(session); runCurrent()
        return vm
    }

    @Test fun offPageReceiptConfirmsExactInputOnceWithoutFetchingHistoryOrErasingEditedText() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt("turn", thirdArg()) }
        val vm = open(events)
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "sent"); vm.send(); runCurrent()
        val attempt = vm.state.value.attempts[owner]!!
        assertEquals(RemoteDelivery.ACCEPTED, attempt.delivery)
        assertEquals("turn", attempt.turnId)
        vm.editDraft(owner, "new draft")
        val tail = RemoteMessage("answer", "turn", null, "assistant", "long answer tail", 1)
        val page = bodyPage(listOf(tail), "older", emptyList(), RemoteRuntime("idle", completedTurnId = "turn"))
        events.emit(page.copy(inputReceipts = listOf(RemoteInputReceipt(attempt.clientId, "wrong-turn", "user"))))
        runCurrent()
        assertEquals(RemoteDelivery.ACCEPTED, vm.state.value.attempts[owner]?.delivery)
        val confirmed = page.copy(inputReceipts = listOf(RemoteInputReceipt(attempt.clientId, "turn", "user")))
        events.emit(confirmed); runCurrent()
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        assertEquals("new draft", vm.state.value.drafts[owner])
        val scroll = vm.animatedScrollRequest.value!!
        assertEquals("answer", scroll.targetMessageId)
        vm.completeAnimatedScroll(scroll.id)
        events.emit(confirmed); runCurrent()
        assertNull(vm.animatedScrollRequest.value)
        coVerify(exactly = 0) { client.conversation(any(), "older") }
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun newAskUserBubbleScrollsOnceEvenWithAnAssistantTail() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val vm = open(events)
        val old = RemoteMessage("prompt", "turn", null, "assistant", "question", 1)
        val reply = RemoteMessage("reply", "turn", null, "user", """<send_user_message_question_reply>[{"questionItemId":"[\"request_user_input_async\",\"call_a\",0]","question":"Release?","answer":"2.3.6"}]</send_user_message_question_reply>""", 2)
        val tail = old.copy(id = "tail", text = "continuing")
        events.emit(bodyPage(listOf(old), null, emptyList(), RemoteRuntime("idle")))
        runCurrent()
        assertNull(vm.animatedScrollRequest.value)
        val page = bodyPage(listOf(old, reply, tail), null, emptyList(), RemoteRuntime("idle"))
        events.emit(page)
        vm.state.first { it.nodes.lastOrNull()?.id == "tail" }
        runCurrent()
        val request = requireNotNull(vm.animatedScrollRequest.value)
        assertEquals("reply", request.targetMessageId)
        assertEquals(vm.state.value.owner, request.conversationId)
        assertFalse(request.attachedOnly)
        vm.completeAnimatedScroll(request.id)
        events.emit(page)
        runCurrent()
        assertNull(vm.animatedScrollRequest.value)
        vm.setVisible(false)
        vm.setVisible(true)
        runCurrent()
        events.emit(page)
        runCurrent()
        assertNull(vm.animatedScrollRequest.value)
        vm.setVisible(false)
    }

    @Test fun loadedUserProofMustMatchTheAcceptedTurn() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt("accepted-turn", thirdArg()) }
        val vm = open(events)
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "sent"); vm.send(); runCurrent()
        val id = vm.state.value.attempts[owner]!!.clientId
        val wrong = RemoteMessage("wrong-user", "another-turn", id, "user", "sent", 0)
        events.emit(bodyPage(listOf(wrong), null, emptyList(), RemoteRuntime("idle"))); runCurrent()
        assertEquals(RemoteDelivery.ACCEPTED, vm.state.value.attempts[owner]?.delivery)
        val right = wrong.copy(id = "right-user", turnId = "accepted-turn")
        events.emit(bodyPage(listOf(wrong, right), null, emptyList(), RemoteRuntime("idle"))); runCurrent()
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        vm.setVisible(false)
    }

    @Test fun offPageNativeInputCanConfirmBeforeALostHttpReceipt() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val receipt = CompletableDeferred<String>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt(receipt.await(), thirdArg()) }
        val vm = open(events)
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "sent"); vm.send(); runCurrent()
        val id = vm.state.value.attempts[owner]!!.clientId
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle"))
            .copy(inputReceipts = listOf(RemoteInputReceipt(id, "turn", "user"))))
        runCurrent()
        assertEquals(RemoteDelivery.ACCEPTED, vm.state.value.attempts[owner]?.delivery)
        assertEquals("sent", vm.state.value.drafts[owner])
        receipt.completeExceptionally(IOException("Lost receipt")); runCurrent()
        assertNull(vm.animatedScrollRequest.value)
        events.emit(bodyPage(listOf(RemoteMessage("user", "turn", null, "user", "sent", 1)),
            null, emptyList(), RemoteRuntime("idle")))
        runCurrent()
        assertNull(vm.state.value.drafts[owner])
        assertEquals("user", vm.animatedScrollRequest.value?.targetMessageId)
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun explicitOlderPageReconcilesLegacyOffPageClientConfirmation() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers { RemoteSendReceipt("turn", thirdArg()) }
        val vm = open(events)
        val owner = vm.state.value.owner!!
        vm.editDraft(owner, "sent"); vm.send(); runCurrent()
        val id = vm.state.value.attempts[owner]!!.clientId
        events.emit(bodyPage(listOf(RemoteMessage("answer", "turn", null, "assistant", "tail", 1)),
            "older", emptyList(), RemoteRuntime("idle")))
        vm.state.first { !it.loading }
        runCurrent()
        assertNull(vm.state.value.failure)
        assertEquals("older", vm.state.value.historyCursor)
        assertFalse(vm.state.value.loading)
        coEvery { client.conversation("session", "older") } returns bodyPage(
            listOf(RemoteMessage("user", "turn", id, "user", "sent", 0)), null, emptyList())
            .copy(pageCursor = "older")
        vm.loadMore(); runCurrent()
        assertNull(vm.state.value.failure)
        assertEquals(listOf("user", "answer"), vm.state.value.nodes.map { it.id })
        assertEquals(RemoteDelivery.DELIVERED, vm.state.value.attempts[owner]?.delivery)
        assertNull(vm.state.value.drafts[owner])
        coVerify(exactly = 1) { client.conversation("session", "older") }
        vm.setVisible(false)
    }

    @Test fun openConversationKeepsStopAcrossRepeatedPausesUntilTheNextPage() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        coEvery { client.stop(any(), any()) } returns Unit
        val vm = open(events)
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("running", "original")))
        runCurrent()
        val original = requireNotNull(vm.state.value.runningTurn)
        repeat(2) {
            vm.setVisible(false, pageOpen = true)
            runCurrent()
            assertEquals(0, events.subscriptionCount.value)
            assertFalse(vm.state.value.hydrationEnabled)
            vm.stop()
            vm.setVisible(true)
            runCurrent()
            assertEquals(1, events.subscriptionCount.value)
            val resumed = vm.state.value
            assertEquals(original, resumed.runningTurn)
            assertNull(resumed.runtime)
            assertFalse(resumed.canSend)
            val button = resumed.sendAvailability(true, null, null, false)
            assertTrue(button.showStop && button.actionable)
        }
        coVerify(exactly = 0) { client.stop(any(), any()) }
        vm.stop(original)
        runCurrent()
        coVerify(exactly = 1) { client.stop(session.id, "original") }
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle", completedTurnId = "original")))
        runCurrent()
        assertFalse(vm.state.value.isStopping)
        assertNull(vm.state.value.runningTurn)
        assertFalse(vm.state.value.sendAvailability(true, null, null, false).showStop)
    }

    @Test fun resumedDraftWaitsForMatchingTurnAndNeverFollowsAReplacement() = runTest(dispatcher) {
        for (sameTurn in listOf(true, false)) {
            val events = MutableSharedFlow<RemoteConversationPage>()
            val vm = open(events)
            suspend fun running(id: String) {
                events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("running", id)))
                runCurrent()
            }
            running("original")
            val owner = requireNotNull(vm.state.value.owner)
            vm.editDraft(owner, "draft")
            vm.setVisible(false, pageOpen = true)
            vm.setVisible(true)
            runCurrent()
            val send = vm.state.value.sendAvailability(true, null, null, true)
            assertTrue(send.actionable && !send.showStop)
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                RemoteSendReceipt("original", thirdArg())
            }
            vm.send()
            vm.send()
            runCurrent()
            coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
            running(if (sameTurn) "original" else "replacement")
            coVerify(exactly = if (sameTurn) 1 else 0) { client.sendReceipt(session.id, "draft", any(), any()) }
            if (!sameTurn) {
                assertEquals("draft", vm.state.value.drafts[owner])
                assertNull(vm.state.value.attempts[owner])
            }
            vm.setVisible(false)
            clearMocks(client, answers = false)
        }
    }

    @Test fun failedResubscriptionDropsTheRetainedTurnEvenIfHistoryIsAvailable() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val vm = open(events)
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("running", "original")))
        runCurrent()
        vm.setVisible(false, pageOpen = true)
        assertTrue(vm.state.value.canStop)
        every { client.events(session.id) } returns flow { throw IOException("Disconnected") }
        coEvery { client.conversation(session.id) } returns bodyPage(emptyList(), null, emptyList(),
            RemoteRuntime("running", "original"))
        vm.setVisible(true)
        runCurrent()
        assertNull(vm.state.value.runningTurn)
        assertFalse(vm.state.value.canStop)
        vm.stop()
        runCurrent()
        coVerify(exactly = 0) { client.stop(any(), any()) }
    }

    @Test fun replacementTurnOrLeavingConversationDropsTheOldStopTarget() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val vm = open(events)
        suspend fun running(id: String) {
            events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", id)))
            runCurrent()
        }
        running("first")
        vm.setVisible(false, pageOpen = true)
        vm.setVisible(true)
        runCurrent()
        val displayed = requireNotNull(vm.state.value.runningTurn)
        running("next")
        vm.stop(displayed)
        runCurrent()
        assertEquals("next", vm.state.value.runningTurn?.id)
        vm.setVisible(false, pageOpen = true)
        vm.setVisible(false)
        vm.setVisible(true)
        runCurrent()
        assertNull(vm.state.value.runningTurn)
        running("last")
        vm.setVisible(false, pageOpen = true)
        vm.selectSession(session.copy(id = "other"))
        vm.setVisible(true)
        runCurrent()
        assertFalse(vm.state.value.canStop)
        assertNull(vm.state.value.runningTurn)
        coVerify(exactly = 0) { client.stop(any(), any()) }
    }

    @Test fun unknownStatusCannotEndStopButExactTerminalEvidenceCan() = runTest(dispatcher) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        coEvery { client.stop(any(), any()) } returns Unit
        val vm = open(events)
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "turn"))); runCurrent()
        vm.stop(); runCurrent()
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("notLoaded"))); runCurrent()
        assertTrue(vm.state.value.isStopping)
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("notLoaded", completedTurnId = "turn")))
        runCurrent()
        assertFalse(vm.state.value.isStopping)
        vm.setVisible(false)
    }

    @Test fun stopNativeBarrierSurvivesDisconnectBeforeTheHttpBarrier() = runTest(dispatcher) {
        val disconnect = CompletableDeferred<Unit>()
        val terminal = CompletableDeferred<Unit>()
        val receipt = CompletableDeferred<Unit>()
        every { client.events(any()) } returns flow {
            emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "turn")))
            terminal.await()
            emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle", completedTurnId = "turn")))
            disconnect.await()
            throw IOException("Disconnected after native completion")
        }
        coEvery { client.conversation(any(), any()) } throws IOException("No fallback snapshot")
        coEvery { client.stop(any(), any()) } coAnswers { receipt.await() }
        val vm = open()
        vm.stop(); runCurrent()
        terminal.complete(Unit); runCurrent()
        assertEquals("turn", vm.state.value.runtime?.completedTurnId)
        assertTrue(vm.state.value.isStopping)
        disconnect.complete(Unit); runCurrent()
        assertNull(vm.state.value.runtime)
        assertTrue(vm.state.value.isStopping)
        receipt.complete(Unit); runCurrent()
        assertFalse(vm.state.value.isStopping)
        coVerify(exactly = 1) { client.stop("session", "turn") }
        vm.setVisible(false)
    }

    @Test fun oldStopCompletionCannotClearANewStopForTheSameTurnAfterNavigation() = runTest(dispatcher) {
        verifyReopenedStop(oldFails = false)
    }

    @Test fun oldStopFailureCannotClearANewStopForTheSameTurnAfterNavigation() = runTest(dispatcher) {
        verifyReopenedStop(oldFails = true)
    }

    private suspend fun TestScope.verifyReopenedStop(oldFails: Boolean) {
        val events = MutableSharedFlow<RemoteConversationPage>()
        val oldReceipt = CompletableDeferred<Unit>()
        val newReceipt = CompletableDeferred<Unit>()
        var stopCalls = 0
        coEvery { client.stop(any(), any()) } coAnswers {
            if (stopCalls++ == 0) oldReceipt.await() else newReceipt.await()
        }
        val vm = open(events)
        val active = bodyPage(emptyList(), null, emptyList(), RemoteRuntime("active", "turn"))
        events.emit(active); runCurrent()
        vm.stop(); runCurrent()
        vm.selectSession(null); runCurrent()
        vm.selectSession(session); runCurrent()
        events.emit(active); runCurrent()
        vm.stop(); runCurrent()
        assertEquals(2, stopCalls)
        assertTrue(vm.state.value.controlling)
        assertTrue(vm.state.value.isStopping)
        if (oldFails) oldReceipt.completeExceptionally(IOException("Old Stop failed")) else oldReceipt.complete(Unit)
        runCurrent()
        assertTrue(vm.state.value.controlling)
        assertTrue(vm.state.value.isStopping)
        assertNull(vm.state.value.failure)
        newReceipt.complete(Unit); runCurrent()
        assertFalse(vm.state.value.controlling)
        assertTrue(vm.state.value.isStopping)
        events.emit(bodyPage(emptyList(), null, emptyList(), RemoteRuntime("idle", completedTurnId = "turn")))
        runCurrent()
        assertFalse(vm.state.value.isStopping)
        coVerify(exactly = 2) { client.stop("session", "turn") }
        vm.setVisible(false)
    }

    @Test fun unknownListedStatePreservesActivityUntilTheSameTurnIsConfirmedComplete() {
        val old = RemoteSessionStatus("session", "active", "turn")
        assertEquals(old, reconcileRemoteSessionStatus(old, RemoteSessionStatus("session")))
        assertEquals(old, reconcileRemoteSessionStatus(old, RemoteSessionStatus("session", completedTurnId = "older")))
        val settled = reconcileRemoteSessionStatus(old, RemoteSessionStatus("session", completedTurnId = "turn"))
        assertEquals("idle", settled.status)
        assertNull(settled.activeTurnId)
        assertEquals("turn", settled.completedTurnId)
        assertTrue(settled.hasUnreadTurn)
    }
}

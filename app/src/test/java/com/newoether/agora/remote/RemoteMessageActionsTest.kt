package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteMessageActionsTest : RemoteViewModelFixture() {
    private val caps = RemoteCapabilities(history = true, live = true, idleSend = true,
        controls = RemoteControls(messageActions = true))
    private val source = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val chat = session.copy(access = RemoteSessionAccess("scope", "canonical", "binding", caps))
    private val grant = RemoteMessageActions("model", "revision", regenerate = true, fork = true,
        delete = true, branchCount = 2)
    private val row = RemoteMessage("model", "turn", null, "assistant", "answer", 2L,
        nativeId = "model", actions = grant, modelName = "Original model")
    private fun page(rows: List<RemoteMessage> = listOf(row), cursor: String? = null) =
        bodyPage(rows, cursor, emptyList(), RemoteRuntime("idle", model = "current")).copy(access = chat.access)

    private suspend fun TestScope.open(rows: List<RemoteMessage> = listOf(row)): RemoteViewModel {
        every { client.adapters } returns listOf(source)
        every { client.scoped(any()) } returns client
        coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(chat), null)
        coEvery { client.conversation(any(), any()) } returns page(rows)
        every { client.events(any()) } returns kotlinx.coroutines.flow.flow {
            emit(page(rows))
            kotlinx.coroutines.awaitCancellation()
        }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true)
        runCurrent()
        vm.selectSession(chat)
        runCurrent()
        // The public Markdown parser may finish on its own dispatcher.
        for (attempt in 1..200) {
            if (!vm.state.value.loading || vm.state.value.messageGroups.isNotEmpty()) break
            withContext(Dispatchers.Default) { delay(10) }
            runCurrent()
        }
        if (vm.state.value.messageGroups.isEmpty()) {
            val snapshot = vm.state.value
            vm.setVisible(false)
            error("Unavailable groups, loading=${snapshot.loading}, error=${snapshot.failure}, access=${snapshot.verifiedSessionAccess}")
        }
        return vm
    }

    private val userGrant = RemoteMessageActions("user", "rev", edit = true)
    private val user = RemoteMessage("user", "turn", null, "user", "question", 1L, actions = userGrant)

    @Test fun editAndRegenerateFadeBeforeDispatchAndCommitOnlyTheAcceptedTurn() = runTest(dispatcher) {
        for (edit in listOf(false, true)) {
            val vm = open(listOf(user, row))
            val current = vm.state.value
            val transition = vm.regenerationTransitions
            val action = if (edit) "edit" else "regenerate"
            val target = if (edit) userGrant else grant
            val text = if (edit) "updated" else null
            val result = CompletableDeferred<RemoteMessageActionReceipt>()
            coEvery { client.messageAction(chat.id, target, action, text) } coAnswers { result.await() }
            val next = if (edit) user.copy(id = "edited", turnId = "new", text = "updated") else user
            val answer = row.copy(id = "replacement", nativeId = "replacement", turnId = "new", actions = null)
            assertTrue(vm.messageAction(current.accessOwner!!, target.messageId, target, action, text))
            runCurrent()
            val request = requireNotNull(transition.request.value)
            assertEquals("model", request.oldMessageId)
            assertEquals(if (edit) null else "user", request.targetUserMessageId)
            assertEquals(if (edit) "user" else null, request.sourceUserMessageId)
            coVerify(exactly = 0) { client.messageAction(chat.id, target, action, text) }
            transition.acknowledgeFade(request.id)
            runCurrent()
            coVerify(exactly = 1) { client.messageAction(chat.id, target, action, text) }
            val incoming = CompletableDeferred<RemoteConversationPage>()
            every { client.events(any()) } returns kotlinx.coroutines.flow.flow {
                emit(page(listOf(user, row)))
                emit(incoming.await())
                kotlinx.coroutines.awaitCancellation()
            }
            try {
                result.complete(RemoteMessageActionReceipt(true, turnId = "new"))
                runCurrent()
                assertTrue(transition.isAnimating(request.id))
                incoming.complete(page(listOf(next, answer)))
                runCurrent()
                // Keep the VM's virtual timeout clock fixed while the Markdown worker finishes.
                for (i in 0..100) {
                    if (!transition.isAnimating(request.id)) break
                    kotlinx.coroutines.runBlocking(Dispatchers.Default) { delay(10) }
                    runCurrent()
                }
                val committed = requireNotNull(transition.request.value)
                assertEquals(com.newoether.agora.viewmodel.BranchReplacementTransitionStage.COMMITTED, committed.stage)
                assertEquals(next.id, committed.targetUserMessageId)
                assertEquals(listOf(next.id, "replacement"), vm.state.value.messageGroups.map { it.stub.id })
            } finally {
                vm.setVisible(false)
            }
            assertNull(transition.request.value)
        }
    }

    @Test fun leavingDuringFadeNeverDispatchesAndRejectionRestoresTheAnswer() = runTest(dispatcher) {
        for (navigate in listOf(true, false)) {
            val vm = open(listOf(user, row))
            val transition = vm.regenerationTransitions
            coEvery { client.messageAction(any(), any(), any(), any()) } throws FiloHttpException(409)
            var accepted: Boolean? = null
            assertTrue(vm.messageAction(vm.state.value.accessOwner!!, "model", grant, "regenerate") { accepted = it })
            val request = requireNotNull(transition.request.value)
            runCurrent()
            if (navigate) vm.selectSession(null)
            transition.acknowledgeFade(request.id)
            runCurrent()
            coVerify(exactly = if (navigate) 0 else 1) { client.messageAction(chat.id, grant, "regenerate", null) }
            assertEquals(false, accepted)
            assertNull(transition.request.value)
            if (!navigate) assertEquals("model", vm.state.value.messageGroups.last().stub.id)
            vm.setVisible(false)
        }
    }

    @Test fun exactOwnerAndGrantOnlyAndNoDoubleActivation() = runTest(dispatcher) {
        val vm = open()
        val current = vm.state.value
        val owner = requireNotNull(current.accessOwner)
        val group = current.messageGroups.single()
        assertEquals("Original model", group.stub.modelName)
        assertEquals(grant, group.actionGrant())
        assertFalse(vm.messageAction(owner + "replaced", group.stub.id, grant, "fork"))
        assertFalse(vm.messageAction(owner, group.stub.id, grant.copy(revision = "old"), "fork"))
        assertFalse(vm.messageAction(owner, group.stub.id, grant, "edit", "edit"))
        assertFalse(vm.messageAction(owner, group.stub.id, grant, "previous"))
        val complete = CompletableDeferred<Unit>()
        coEvery { client.messageAction(chat.id, grant, "next", null) } coAnswers {
            complete.await()
            RemoteMessageActionReceipt(true)
        }
        var result: Boolean? = null
        assertTrue(vm.messageAction(owner, group.stub.id, grant, "next") { result = it })
        runCurrent()
        assertFalse(vm.messageAction(owner, group.stub.id, grant, "next"))
        assertNull(result)
        complete.complete(Unit)
        runCurrent()
        assertEquals(true, result)
        coVerify(exactly = 1) { client.messageAction(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun forkDoesNotNavigateAfterTheOwnerHasChanged() = runTest(dispatcher) {
        val vm = open()
        val snapshot = vm.state.value
        val complete = CompletableDeferred<Unit>()
        coEvery { client.messageAction(chat.id, grant, "fork", null) } coAnswers {
            complete.await()
            RemoteMessageActionReceipt(true, sessionId = "forked")
        }
        assertTrue(vm.messageAction(snapshot.accessOwner!!, snapshot.messageGroups.single().stub.id, grant, "fork"))
        runCurrent()
        vm.selectSession(null)
        complete.complete(Unit)
        runCurrent()
        assertNull(vm.state.value.session)
        vm.setVisible(false)
    }

    @Test fun changingTheRootEvictsTheUnrelatedBranchButPreservesAnAppendOnlyHistory() = runTest {
        val prior = page().nodes
        val fresh = page(listOf(row.copy(id = "new", turnId = "other", nativeId = "new", actions = null)))
        val edited = liveHistoryWindow(prior, fresh, true) { error("unexpected request") }
        assertEquals(listOf("new"), edited.applyTo(prior).map { it.id })
        val continued = liveHistoryWindow(prior, fresh, false) { error("unexpected request") }
        assertEquals(listOf("model", "new"), continued.applyTo(prior).map { it.id })
        assertTrue(liveHistoryWindow(prior, page(emptyList()), true) { error("unexpected request") }.applyTo(prior).isEmpty())
    }

    @Test fun hiddenBranchesRequireNativeIndicesAndAValidTerminalAnchor() {
        val forged = row.copy(actions = grant.copy(messageId = "different"))
        assertNull(projectRemoteTopology(page(listOf(forged)).nodes, null).single().actionGrant())
        assertFalse(grant.allows("next", "text"))
        assertFalse(grant.allows("previous"))
        assertTrue(grant.allows("next"))
        assertFalse(caps.intersect(caps.copy(controls = RemoteControls())).controls!!.messageActions)
    }
}

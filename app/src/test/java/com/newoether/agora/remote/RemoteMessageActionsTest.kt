package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteMessageActionsTest : RemoteViewModelFixture() {
    private val caps = RemoteCapabilities(history = true, live = true, idleSend = true, rename = true,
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

    // Parsing can post back from a real worker. Suspending this test on that worker lets
    // runTest fast-forward the branch timeout and spin the VM's periodic refresh instead.
    private fun TestScope.pumpProjection(ready: () -> Boolean) {
        repeat(200) {
            runCurrent()
            if (ready()) return
            runBlocking(Dispatchers.Default) { delay(10) }
        }
        runCurrent()
    }

    private fun TestScope.open(rows: List<RemoteMessage> = listOf(row), initial: RemoteConversationPage = page(rows)): RemoteViewModel {
        every { client.adapters } returns listOf(source)
        every { client.scoped(any()) } returns client
        coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(chat), null)
        coEvery { client.conversation(any(), any()) } returns initial
        every { client.events(any()) } returns kotlinx.coroutines.flow.flow {
            emit(initial)
            kotlinx.coroutines.awaitCancellation()
        }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true)
        runCurrent()
        vm.selectSession(chat)
        pumpProjection { vm.state.value.messageGroups.isNotEmpty() || vm.state.value.error }
        if (vm.state.value.messageGroups.isEmpty()) {
            val snapshot = vm.state.value
            vm.setVisible(false)
            error("Unavailable groups, loading=${snapshot.loading}, error=${snapshot.failure}, access=${snapshot.verifiedSessionAccess}")
        }
        return vm
    }

    private val userGrant = RemoteMessageActions("user", "rev", edit = true)
    private val user = RemoteMessage("user", "turn", null, "user", "question", 1L, actions = userGrant)

    @Test fun renameRequiresTheLiveOwnerAndPreservesTheSelectedChatGrantAndTimeline() = runTest(dispatcher) {
        val vm = open()
        try {
            val current = vm.state.value
            val owner = current.accessOwner!!
            val reply = CompletableDeferred<Unit>()
            coEvery { client.rename(chat.id, "Revised") } coAnswers {
                reply.await()
                chat.copy(title = "Revised", access = null)
            }
            assertFalse(vm.renameCurrent(owner + "expired", "Revised"))
            assertFalse(vm.renameCurrent(owner, "   "))
            assertTrue(vm.renameCurrent(owner, "Revised"))
            runCurrent()
            assertFalse(vm.renameCurrent(owner, "Again"))
            reply.complete(Unit)
            runCurrent()
            val after = vm.state.value
            assertEquals("Revised", after.session?.title)
            assertEquals("Revised", after.sessions.single().title)
            assertEquals("Revised", after.runtime?.title)
            assertEquals(current.session?.access, after.session?.access)
            assertEquals(current.messageGroups, after.messageGroups)
            coVerify(exactly = 1) { client.rename(chat.id, any()) }
        } finally { vm.setVisible(false) }
    }

    @Test fun shareKeepsTheDisplayedOrderAndRejectsReplacedMessagesOrBindings() = runTest(dispatcher) {
        val vm = open(listOf(user, row))
        try {
            val state = vm.state.value
            val items = state.messageGroups
            val target = RemoteShareSelection(state, items.reversed().mapTo(linkedSetOf()) { it.stub.id })
            assertTrue(target.matches(state))
            assertFalse(target.matches(state.copy(messageGroups = items.reversed())))
            assertFalse(target.matches(state.copy(session = chat.copy(access = chat.access!!.copy(binding = "new")))))
            val last = items.last()
            val changed = last.copy(timeline = last.timeline.map { it.copy(revision = "different") })
            assertFalse(target.matches(state.copy(messageGroups = items.dropLast(1) + changed)))
            val text = target.text(vm)
            assertTrue(text.endsWith("## User\n\nquestion\n\n## Assistant\n\nanswer"))
            val partial = RemoteShareSelection(state, setOf(last.stub.id)).text(vm)
            assertFalse(partial.contains("question"))
            assertTrue(partial.endsWith("## Assistant\n\nanswer"))
            vm.selectSession(null)
            assertFalse(target.matches(vm.state.value))
        } finally { vm.setVisible(false) }
    }

    @Test fun sharingVisibleAnswersSkipsInternalThinkingAndToolPayloads() = runTest(dispatcher) {
        val thought = row.copy(id = "thought", text = "private thought", nativeId = "thought",
            actions = null, activity = RemoteActivity("thought"))
        val tool = row.copy(id = "tool", text = "", nativeId = "tool", actions = null,
            activity = RemoteActivity("tool", "shell", arguments = "private command", result = "private output"))
        val vm = open(listOf(user, thought, tool, row))
        try {
            val state = vm.state.value
            val text = RemoteShareSelection(state, state.messageGroups.mapTo(linkedSetOf()) { it.stub.id }).text(vm)
            assertTrue(text.endsWith("## User\n\nquestion\n\n## Assistant\n\nanswer"))
            assertFalse(text.contains("private"))
        } finally { vm.setVisible(false) }
    }

    @Test fun wholePathForkOnlyUsesFreshTailGrantAndNavigatesToTheNewOwner() = runTest(dispatcher) {
        val tail = grant.copy(forkConversation = true)
        val vm = open(listOf(row.copy(actions = tail)))
        try {
            val current = vm.state.value
            val owner = current.accessOwner!!
            val anchor = current.messageGroups.last().stub.id
            val other = chat.copy(id = "new-chat", access = chat.access!!.copy(canonicalSessionRef = "new", binding = "next"))
            coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(other, chat), null)
            coEvery { client.messageAction(chat.id, tail, "forkConversation", null) } returns
                RemoteMessageActionReceipt(true, sessionId = other.id)
            assertFalse(vm.messageAction(owner, anchor, grant, "forkConversation"))
            assertTrue(vm.messageAction(owner, anchor, tail, "forkConversation"))
            runCurrent()
            assertEquals(other.id, vm.state.value.session?.id)
            coVerify(exactly = 1) { client.messageAction(chat.id, tail, "forkConversation", null) }
        } finally { vm.setVisible(false) }
    }

    @Test fun recompactDispatchesOnceWithoutWaitingForTheMarkerToDisappear() = runTest(dispatcher) {
        val actions = RemoteMessageActions("compact_c", "version", regenerate = true, delete = true)
        val marker = row.copy(id = actions.messageId, nativeId = actions.messageId, text = "", actions = actions)
        val page = page(listOf(marker))
        val vm = open(initial = page.copy(nodes = listOf(page.nodes.single().copy(compaction = "stopped"))))
        try {
            val current = vm.state.value
            val id = current.messageGroups.single().stub.id
            val result = CompletableDeferred<RemoteMessageActionReceipt>()
            coEvery { client.messageAction(chat.id, actions, "regenerate", null) } coAnswers { result.await() }
            val owner = requireNotNull(current.accessOwner)
            assertTrue(vm.messageAction(owner, id, actions, "regenerate"))
            runCurrent()
            assertNull(vm.regenerationTransitions.request.value)
            assertFalse(vm.messageAction(owner, id, actions, "delete"))
            coVerify(exactly = 1) { client.messageAction(chat.id, actions, "regenerate", null) }
            result.complete(RemoteMessageActionReceipt(true, turnId = "replacement"))
            runCurrent()
            assertNull(vm.regenerationTransitions.request.value)
            assertFalse(vm.state.value.controlling)
        } finally { vm.setVisible(false) }
    }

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
                pumpProjection { !transition.isAnimating(request.id) }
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
        val branch = requireNotNull(vm.branchSwitches.request.value)
        coVerify(exactly = 0) { client.messageAction(any(), any(), any(), any()) }
        vm.branchSwitches.acknowledgeCover(branch.id)
        runCurrent()
        complete.complete(Unit)
        runCurrent()
        assertEquals(true, result)
        coVerify(exactly = 1) { client.messageAction(any(), any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun branchCoverWaitsForTheSelectedNativeAnchorAndTheUiSettlement() = runTest(dispatcher) {
        val vm = open(listOf(user, row))
        try {
            val feed = kotlinx.coroutines.flow.MutableSharedFlow<RemoteConversationPage>(replay = 1)
            feed.emit(page(listOf(user, row)))
            every { client.events(any()) } returns feed
            val branches = vm.branchSwitches
            coEvery { client.messageAction(chat.id, grant, "next", null) } returns
                RemoteMessageActionReceipt(true, targetMessageId = "sibling")
            assertTrue(vm.messageAction(vm.state.value.accessOwner!!, "model", grant, "next"))
            val request = requireNotNull(branches.request.value)
            runCurrent()
            branches.acknowledgeCover(request.id + 1)
            runCurrent()
            coVerify(exactly = 0) { client.messageAction(any(), any(), any(), any()) }
            branches.acknowledgeCover(request.id)
            runCurrent()
            coVerify(exactly = 1) { client.messageAction(chat.id, grant, "next", null) }
            assertEquals(false, branches.request.value?.readyForUi)
            val noise = row.copy(id = "other", nativeId = "other", actions = null)
            feed.emit(page(listOf(user, noise)))
            runCurrent()
            assertEquals(false, branches.request.value?.readyForUi)
            val sibling = noise.copy(id = "sibling-segment", nativeId = "sibling")
            feed.emit(page(listOf(user, sibling)))
            pumpProjection { branches.request.value?.readyForUi == true }
            assertEquals("sibling-segment", branches.request.value?.targetMessageId)
            branches.finish(request.id - 1, true)
            assertEquals(request.id, branches.request.value?.id)
            branches.finish(request.id, true)
            assertNull(branches.request.value)
        } finally {
            vm.setVisible(false)
        }
    }

    @Test fun deleteWaitsForTheNewPathAndOnlyNormalDeletionRepositions() = runTest(dispatcher) {
        for (compact in listOf(false, true)) {
            val target = if (compact) grant.copy(messageId = "compact_marker") else grant
            val end = row.copy(id = target.messageId, nativeId = target.messageId, actions = target)
            val initial = page(listOf(user, end))
            val vm = open(initial = if (!compact) initial else initial.copy(nodes = listOf(
                initial.nodes.first(), initial.nodes.last().copy(compaction = "completed"),
            )))
            try {
                val snapshot = vm.state.value
                val id = snapshot.messageGroups.last().stub.id
                val feed = kotlinx.coroutines.flow.MutableSharedFlow<RemoteConversationPage>(replay = 1)
                every { client.events(any()) } returns feed
                coEvery { client.messageAction(chat.id, target, "delete", null) } returns RemoteMessageActionReceipt(true)
                assertTrue(vm.messageAction(snapshot.accessOwner!!, id, target, "delete"))
                val request = requireNotNull(vm.branchSwitches.request.value)
                vm.branchSwitches.acknowledgeCover(request.id)
                runCurrent()
                assertEquals(false, vm.branchSwitches.request.value?.readyForUi)
                feed.emit(page(listOf(user)))
                pumpProjection { vm.branchSwitches.request.value?.readyForUi == true }
                val ready = requireNotNull(vm.branchSwitches.request.value)
                assertTrue(ready.readyForUi)
                assertEquals(if (compact) null else user.id, ready.targetMessageId)
                coVerify(exactly = 1) { client.messageAction(chat.id, target, "delete", null) }
                vm.branchSwitches.finish(request.id, true)
            } finally { vm.setVisible(false) }
        }
    }

    @Test fun navigationDuringBranchFadeAndRejectedActionsReleaseOnlyTheirOwnCover() = runTest(dispatcher) {
        for (leave in listOf(true, false)) {
            val vm = open()
            coEvery { client.messageAction(any(), any(), any(), any()) } throws FiloHttpException(409)
            assertTrue(vm.messageAction(vm.state.value.accessOwner!!, "model", grant, "next"))
            val active = requireNotNull(vm.branchSwitches.request.value)
            runCurrent()
            if (leave) vm.selectSession(null)
            vm.branchSwitches.acknowledgeCover(active.id)
            runCurrent()
            coVerify(exactly = if (leave) 0 else 1) { client.messageAction(any(), any(), any(), any()) }
            assertNull(vm.branchSwitches.request.value)
            vm.setVisible(false)
        }
    }

    @Test fun renewingActionsAfterAnAppendKeepsTheLoadedStartAcrossShiftedPackets() = runTest {
        fun part(i: Int, fresh: Boolean) = row.copy(
            id = "part$i", nativeId = "part$i",
            actions = if (fresh) grant.copy(messageId = "part$i", revision = "idle") else null,
        )
        val old = admitRemotePage(emptyList(), page((0..1023).map { part(it, false) }, "loaded"))
        val packets = mutableListOf<String>()
        val window = liveHistoryWindow(old, page((513..1024).map { part(it, true) }, "middle"), true) {
            packets += it
            when (it) {
                "middle" -> page((1..512).map { part(it, true) }, "start")
                "start" -> page((-511..0).map { part(it, true) }, "unloaded")
                else -> error("scanned history beyond the loaded window")
            }
        }
        val live = window.applyTo(old)
        assertEquals(listOf("middle", "start"), packets)
        assertEquals((0..1024).map { "part$it" }, live.map { it.id })
        assertEquals(old.map { it.displayGroupId }, live.dropLast(1).map { it.displayGroupId })
        assertEquals(listOf(512, 513), projectRemoteTopology(live, null).map { it.nodes.size })
        assertTrue(live.all { it.actions?.revision == "idle" })
    }

    @Test fun aLongSiblingLoadsBackToItsOwnAnchorBeyondThePreviousWindow() = runTest {
        val previous = page().nodes
        fun part(id: String) = row.copy(id = id, nativeId = id, actions = null)
        val window = liveHistoryWindow(previous, page(listOf(part("last")), "ahead"), true, "sibling") {
            assertEquals("ahead", it)
            page(listOf(part("sibling")), "earlier")
        }
        assertEquals(listOf("sibling", "last"), window.applyTo(previous).map { it.id })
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

    @Test fun busyPositionsArePresentationOnlyAndOldControlsCannotDispatchDuringCompaction() = runTest(dispatcher) {
        val position = RemoteMessageActions("model", "", branchCount = 2)
        fun group(value: RemoteMessageActions) =
            projectRemoteTopology(page(listOf(row.copy(actions = value))).nodes, null).single()
        assertEquals(position, group(position).actionDescription())
        assertNull(group(position).actionGrant())
        assertFalse(position.allows("next"))
        assertNull(group(position.copy(regenerate = true)).actionDescription())
        assertNull(group(position.copy(branchIndex = 2)).actionDescription())
        val vm = open()
        try {
            val current = vm.state.value
            val owner = requireNotNull(current.accessOwner)
            val id = current.messageGroups.single().stub.id
            fun admits(state: RemoteState) = state.admitsMessageAction(owner, id, grant)
            assertTrue(admits(current))
            assertFalse(admits(current.copy(runtime = RemoteRuntime("idle", compacting = true))))
            assertFalse(admits(current.copy(runtime = RemoteRuntime("idle", activeTurnId = "new"))))
            assertFalse(admits(current.copy(runtime = RemoteRuntime("active", "new"))))
            assertFalse(admits(current.copy(runtime = null)))
            assertFalse(admits(current.copy(devices = current.devices.map { it.copy(status = RemoteDeviceStatus.ERROR) })))
            assertFalse(admits(current.copy(messageGroups = listOf(group(position)))))
            assertFalse(admits(current.copy(messageGroups = listOf(group(grant.copy(revision = "next"))))))
            assertFalse(admits(current.copy(stoppingOwner = current.owner, stoppingAccessKey = current.attemptAccessKey)))
        } finally { vm.setVisible(false) }
    }

    @Test fun bindingKeepsPositionWithoutAuthorityAndRechecksAConfirmedFork() = runTest(dispatcher) {
        val vm = open()
        try {
            val state = vm.state.value
            val id = state.messageGroups.single().stub.id
            fun bind(snapshot: RemoteState) = RemoteMessageActionBinding(
                snapshot, snapshot.messageGroups.actionDescriptions(), vm::messageAction,
            )
            val active = bind(state)
            val confirmed = requireNotNull(active.forkGrant(id))
            assertEquals(grant, confirmed)
            assertTrue(active.permissions(id).regenerate)
            val busy = bind(state.copy(controlling = true))
            assertTrue(busy.permissions(id).pending)
            assertFalse(busy.regenerate(id))
            val offline = bind(state.copy(devices = state.devices.map { it.copy(status = RemoteDeviceStatus.ERROR) }))
            val permission = offline.permissions(id)
            assertTrue(permission.pending && permission.showFork && permission.showDelete)
            assertFalse(permission.fork || permission.delete)
            assertEquals(2, permission.branchCount)
            assertNull(permission.revision)
            assertFalse(offline.switch(id, 1))
            val fresh = row.copy(actions = grant.copy(revision = "renewed"))
            val renewed = bind(state.copy(messageGroups = projectRemoteTopology(page(listOf(fresh)).nodes, null)))
            assertFalse(renewed.fork(id, confirmed) {})
            assertFalse(active.switch(id, -1))
            assertFalse(active.edit(id, "forged") {})
            coEvery { client.messageAction(chat.id, grant, "delete", null) } returns RemoteMessageActionReceipt(true)
            assertTrue(active.delete(id) {})
            assertFalse(active.delete(id) {})
            runCurrent()
            coVerify(exactly = 0) { client.messageAction(any(), any(), any(), any()) }
            vm.branchSwitches.acknowledgeCover(requireNotNull(vm.branchSwitches.request.value).id)
            runCurrent()
            coVerify(exactly = 1) { client.messageAction(any(), any(), any(), any()) }
            coVerify(exactly = 1) { client.messageAction(chat.id, grant, "delete", null) }
            vm.selectSession(null)
            assertFalse(active.delete(id) {})
        } finally { vm.setVisible(false) }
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

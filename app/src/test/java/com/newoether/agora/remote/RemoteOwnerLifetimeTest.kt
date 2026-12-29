package com.newoether.agora.remote

import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteOwnerLifetimeTest : RemoteViewModelFixture() {
    private val id = "http://computer/"
    private val adapter = RemoteAdapter("codex-desktop", "codex", "desktop", "connected",
        nativeScopeId = "account-a", capabilities = RemoteCapabilities.legacy)
    private val grant = RemoteSessionAccess("account-a", "canonical", "binding", adapter.capabilities)
    private val device = RemoteDevice(id, "Computer", id, RemoteDeviceStatus.CONNECTED,
        multiAdapter = true, adapters = listOf(adapter))
    private val original = session.copy(access = grant)
    private val file = SelectedAttachment(localId = "first", uri = "local", type = "file", localPath = "private")

    private fun state(draft: Boolean = false): RemoteState {
        val snapshot = RemoteState(devices = listOf(device), deviceId = id, restoring = false,
            session = if (draft) session else original, draftSessionId = session.id.takeIf { draft },
            runtime = RemoteRuntime("idle"), models = listOf(RemoteModel("model", "Model", true)))
        return snapshot.copy(drafts = mapOf(snapshot.owner!! to "input"))
    }

    private fun TestScope.submission(
        state: MutableStateFlow<RemoteState>,
        same: () -> Boolean = { true },
        selection: () -> Long = { 1L },
        refresh: () -> Unit = {},
    ) = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> same() }, selection,
        { true }, refresh, null, ScrollRequestCoordinator(), { _, _, _ -> RemoteFailure.NETWORK }, {}, { false })

    @Test fun catalogReusesOnlyTheAdmittedDeviceAdapterAndNativeScope() {
        val cache = SessionCatalogCaches()
        cache.put(id, adapter, listOf(original), "next")
        assertEquals(listOf(original), cache.get(id, adapter, listOf(device))?.sessions)
        val replacement = adapter.copy(nativeScopeId = "account-b")
        assertNull(cache.get(id, replacement, listOf(device.copy(adapters = listOf(replacement)))))
        cache.forgetDevice(id)
        assertNull(cache.get(id, adapter, listOf(device)))
    }

    @Test fun promotedDraftFollowsVerifiedIdentityAcrossBindingRotationAndNeverARecycledId() = runTest(dispatcher) {
        val mutable = MutableStateFlow(state(draft = true))
        val owner = mutable.value.owner!!
        coEvery { client.create(any(), any(), any(), any()) } returns original.copy(id = "created")
        submission(mutable).send()
        runCurrent()
        val current = mutable.value
        assertEquals("created", current.session?.id)
        assertEquals(owner, current.owner)
        assertEquals(setOf(current.canonicalOwner(current.session!!)), current.sessionOwners.keys)
        assertEquals(owner, current.draftOwner(original.copy(id = "rotated", access = grant.copy(binding = "new"))))
        assertNotEquals(owner, current.draftOwner(original.copy(id = "created", access = grant.copy(canonicalSessionRef = "other"))))
        assertNotEquals(owner, current.draftOwner(original.copy(id = "created", access = null)))
    }

    @Test fun missingCreationBindingNeverPromotesOrClearsTheDraft() = runTest(dispatcher) {
        val mutable = MutableStateFlow(state(draft = true))
        val owner = mutable.value.owner!!
        coEvery { client.create(any(), any(), any(), any()) } returns original.copy(access = grant.copy(binding = ""))
        submission(mutable).send()
        runCurrent()
        assertTrue(mutable.value.sessionOwners.isEmpty())
        assertTrue(mutable.value.isDraft)
        assertEquals("input", mutable.value.drafts[owner])
        assertEquals(RemoteDelivery.UNKNOWN, mutable.value.attempts[owner]?.delivery)
    }

    @Test fun sourceLossDuringUploadDoesNotTransmitAnyFurtherAttachmentsOrThePrompt() = runTest(dispatcher) {
        val old = state()
        val mutable = MutableStateFlow(old.copy(attachments = mapOf(old.owner!! to listOf(file, file.copy(localId = "next")))))
        val uploading = CompletableDeferred<RemoteUpload>()
        var same = true
        coEvery { client.upload(any()) } coAnswers { uploading.await() }
        submission(mutable, same = { same }).send()
        runCurrent()
        same = false
        uploading.complete(RemoteUpload("one", "name", "text/plain", 1, "digest"))
        runCurrent()
        coVerify(exactly = 1) { client.upload(file) }
        coVerify(exactly = 1) { client.upload(any()) }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        assertEquals("input", mutable.value.drafts[old.owner])
    }

    @Test fun lateReceiptRecoveryAfterReselectionDoesNotRefreshOrReplay() = runTest(dispatcher) {
        val mutable = MutableStateFlow(state())
        var selection = 1L
        val page = CompletableDeferred<RemoteConversationPage>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws IOException("lost")
        coEvery { client.conversation(any(), any()) } coAnswers { page.await() }
        submission(mutable, selection = { selection }, refresh = { fail("Recovered on a past selection") }).send()
        runCurrent()
        val owner = mutable.value.owner!!
        val attempt = mutable.value.attempts.getValue(owner)
        selection++
        page.complete(RemoteConversationPage(emptyList(), null, emptyList(), access = grant.copy(binding = "new"),
            inputReceipts = listOf(RemoteInputReceipt(attempt.clientId, "turn", "message"))))
        runCurrent()
        assertEquals(RemoteDelivery.ACCEPTED, mutable.value.attempts[owner]?.delivery)
        assertEquals("input", mutable.value.drafts[owner])
        coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun receiptWithAnotherNativeScopeCannotAcknowledgeTheAttempt() = runTest(dispatcher) {
        val mutable = MutableStateFlow(state())
        val owner = mutable.value.owner!!
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws IOException("lost")
        coEvery { client.conversation(any(), any()) } coAnswers {
            val attempt = mutable.value.attempts.getValue(owner)
            RemoteConversationPage(emptyList(), null, emptyList(), access = grant.copy(nativeScopeId = "another"),
                inputReceipts = listOf(RemoteInputReceipt(attempt.clientId, "turn", "message")))
        }
        submission(mutable).send()
        runCurrent()
        assertEquals(RemoteDelivery.UNKNOWN, mutable.value.attempts[owner]?.delivery)
        assertEquals("input", mutable.value.drafts[owner])
    }

    private fun TestScope.directory(state: MutableStateFlow<RemoteState>, discarded: MutableList<SelectedAttachment>) =
        RemoteDeviceDirectory(connections, backgroundScope, state, Semaphore(1), { _, _ -> client }, { 1 },
            {}, {}, { key, transform ->
                state.value = state.value.copy(devices = state.value.devices.map { if (it.id == key) transform(it) else it })
            }, { _, _, _ -> }, { _, _ -> null }, discardAttachments = { discarded.addAll(it) })

    @Test fun committedRemovalCleansOnlyOneDeviceAndFencesLateEditors() = runTest(dispatcher) {
        val mutable = MutableStateFlow(RemoteState())
        val discarded = mutableListOf<SelectedAttachment>()
        val directory = directory(mutable, discarded)
        coEvery { connections.load() } returns listOf(RemoteConnection("Computer", id, "token"))
        directory.restoreConnections()
        runCurrent()
        val old = state()
        val owner = old.owner!!
        val other = "http://another//session"
        val otherFile = file.copy(localId = "another", localPath = "other-private")
        mutable.value = old.copy(attachments = mapOf(owner to listOf(file), other to listOf(otherFile)),
            drafts = old.drafts + (other to "retained"), viewedTurns = mapOf(owner to "viewed"),
            pendingControls = mapOf(owner to "path"), optimisticSettings = mapOf(owner to RemoteSettings("model")))
        val gate = CompletableDeferred<Unit>()
        coEvery { connections.remove(id) } coAnswers { gate.await() }
        directory.removeDevice(id)
        runCurrent()
        assertTrue(discarded.isEmpty())
        assertEquals(listOf(file), mutable.value.attachments[owner])
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(file), discarded)
        assertEquals(mapOf(other to listOf(otherFile)), mutable.value.attachments)
        assertEquals(mapOf(other to "retained"), mutable.value.drafts)
        assertTrue(mutable.value.viewedTurns.isEmpty())
        assertTrue(mutable.value.optimisticSettings.isEmpty())
        assertTrue(mutable.value.pendingControls.isEmpty())
        val retired = mutable.value
        RemoteAttachmentDrafts(null, backgroundScope, mutable) { _, _ -> fail() }.remove(owner, "first")
        assertEquals(retired, mutable.value)
    }

    @Test fun aReplacedClientCannotLeaveSendPermanentlySubmitting() = runTest(dispatcher) {
        val mutable = MutableStateFlow(RemoteState())
        val discarded = mutableListOf<SelectedAttachment>()
        val directory = directory(mutable, discarded)
        coEvery { connections.load() } returns listOf(RemoteConnection("Computer", id, "token"))
        directory.restoreConnections()
        runCurrent()
        val old = state()
        val owner = old.owner!!
        mutable.value = old.copy(editedDeviceId = id, attachments = mapOf(owner to listOf(file)),
            attempts = mapOf(owner to RemoteAttempt("once", "input", RemoteDelivery.SUBMITTING)))
        directory.saveDevice(id, "replacement")
        runCurrent()
        assertEquals(RemoteDelivery.UNKNOWN, mutable.value.attempts[owner]?.delivery)
        assertEquals("input", mutable.value.drafts[owner])
        assertEquals(listOf(file), mutable.value.attachments[owner])
        assertTrue(discarded.isEmpty())
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
    }

    @Test fun lostAndRestoredScopeReleasesBusyAndCannotResumeTheOldUpload() = runTest(dispatcher) {
        val snapshot = state()
        val owner = snapshot.owner!!
        val mutable = MutableStateFlow(snapshot.copy(attachments = mapOf(owner to listOf(file, file.copy(localId = "next")))))
        val directory = directory(mutable, mutableListOf())
        val upload = CompletableDeferred<RemoteUpload>()
        coEvery { client.upload(any()) } coAnswers { upload.await() }
        submission(mutable).send()
        runCurrent()
        val attempt = mutable.value.attempts.getValue(owner)
        assertEquals(RemoteDelivery.SUBMITTING, attempt.delivery)
        every { client.adapters } returns listOf(adapter.copy(nativeScopeId = "another"))
        directory.admitted(id, client, RemoteDeviceStatus.CONNECTED)
        every { client.adapters } returns listOf(adapter)
        directory.admitted(id, client, RemoteDeviceStatus.CONNECTED)
        assertEquals(attempt.copy(delivery = RemoteDelivery.UNKNOWN, scrollSelection = null), mutable.value.attempts[owner])
        upload.complete(RemoteUpload("first", "name", "text/plain", 1, "digest"))
        runCurrent()
        coVerify(exactly = 1) { client.upload(any()) }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        assertEquals("input", mutable.value.drafts[owner])
        assertEquals(2, mutable.value.attachments.getValue(owner).size)
    }

    @Test fun oldControlOrStopCannotEraseTheReplacementStopBarrierEvenAtTheSameSelection() = runTest(dispatcher) {
        for (firstTurn in listOf(null, "first")) {
            val mutable = MutableStateFlow(state().copy(runtime = RemoteRuntime("active", "first")))
            val controls = RemoteControl(backgroundScope, mutable, { client }, { _, _ -> true }, { false }, { 1 }, { null })
            val old = CompletableDeferred<Unit>()
            val current = CompletableDeferred<Unit>()
            assertTrue(controls.run(stoppingTurnId = firstTurn) { old.await() })
            runCurrent()
            controls.forgetDevice(id)
            mutable.value = state().copy(runtime = RemoteRuntime("active", "second"))
            controls.settle()
            assertFalse(mutable.value.isStopping)
            assertTrue(controls.run(stoppingTurnId = "second") { current.await() })
            runCurrent()
            val admitted = mutable.value
            old.complete(Unit)
            runCurrent()
            assertEquals(admitted, mutable.value)
            assertTrue(mutable.value.isStopping)
            assertTrue(mutable.value.controlPending)
            controls.settle(RemoteRuntime("idle", completedTurnId = "second"))
            assertTrue(mutable.value.isStopping)
            current.complete(Unit)
            runCurrent()
            assertFalse(mutable.value.isStopping)
            assertFalse(mutable.value.controlPending)
        }
    }

    @Test fun sameAddressAndRevisionCannotResurrectAnEvictedPayloadOrDelayedRead() = runTest(dispatcher) {
        val node = RemoteMessageNode("input", "turn", null, "user", 1, "revision", 3)
        val groups = projectRemoteTopology(listOf(node), RemoteRuntime("idle"))
        val mutable = MutableStateFlow(state().copy(hydrationEnabled = true, messageGroups = groups))
        val owner = mutable.value.payloadOwner!!
        val group = groups.single()
        val old = CompletableDeferred<RemoteConversationPage>()
        val hydration = RemoteMessageHydration(mutable, { _, _ -> old.await() }, { throw it },
            projectionDispatcher = dispatcher)
        fun page(text: String) = RemoteConversationPage(listOf(RemoteMessage("input", "turn", null, "user", text, 1)),
            null, emptyList(), nodes = listOf(node))
        hydration.accept(owner, page("old"), groups, live = false)
        hydration.forgetDevice("unrelated")
        assertEquals("old", hydration.cachedMessage(owner, group)?.text)
        hydration.forgetDevice(id)
        assertEquals(0L, hydration.retainedRecordBytes)
        assertEquals(0L, hydration.retainedPayloadBytes)
        assertNull(hydration.cachedMessage(owner, group))
        val read = async { runCatching { hydration.loadMessages(owner, listOf(group.stub.id)) }.exceptionOrNull() }
        runCurrent()
        hydration.forgetDevice(id)
        hydration.accept(owner, page("new"), groups, live = false)
        old.complete(page("old"))
        assertTrue(read.await() is CancellationException)
        assertEquals("new", hydration.cachedMessage(owner, group)?.text)
    }

    @Test fun reloadingConnectionsRetiresOutstandingAttemptsAndReclaimsOnlyRemovedDrafts() = runTest(dispatcher) {
        val mutable = MutableStateFlow(RemoteState())
        val discarded = mutableListOf<SelectedAttachment>()
        val directory = directory(mutable, discarded)
        coEvery { connections.load() } returns listOf(RemoteConnection("Computer", id, "token"))
        directory.restoreConnections()
        runCurrent()
        val snapshot = state()
        val owner = snapshot.owner!!
        mutable.value = snapshot.copy(attachments = mapOf(owner to listOf(file)),
            attempts = mapOf(owner to RemoteAttempt("once", "input", RemoteDelivery.SUBMITTING)))
        directory.restoreConnections()
        runCurrent()
        assertEquals(RemoteDelivery.UNKNOWN, mutable.value.attempts[owner]?.delivery)
        assertEquals("input", mutable.value.drafts[owner])
        assertTrue(discarded.isEmpty())
        coEvery { connections.load() } returns emptyList()
        directory.restoreConnections()
        runCurrent()
        assertTrue(mutable.value.attempts.isEmpty())
        assertTrue(mutable.value.drafts.isEmpty())
        assertEquals(listOf(file), discarded)
    }

    @Test fun reopeningTheSameAddressDuringSaveMustRevalidateBeforeShowingCachedHistory() = runTest(dispatcher) {
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        vm.setVisible(true)
        saveAndSelect(vm)
        vm.editDevice(id)
        val storage = CompletableDeferred<Unit>()
        coEvery { connections.save(any(), any()) } coAnswers { storage.await() }
        vm.saveDevice(id, "new")
        runCurrent()
        vm.selectDevice(id)
        runCurrent()
        assertEquals(listOf(session), vm.state.value.sessions)
        val admission = CompletableDeferred<RemoteDeviceStatus>()
        coEvery { client.connect() } coAnswers { admission.await() }
        coEvery { client.sessions(any()) } returns RemoteSessionPage(emptyList(), null)
        storage.complete(Unit)
        runCurrent()
        assertEquals(id, vm.state.value.deviceId)
        assertTrue(vm.state.value.sessions.isEmpty())
        assertTrue(vm.state.value.loading)
        admission.complete(RemoteDeviceStatus.CONNECTED)
        runCurrent()
        assertFalse(vm.state.value.loading)
        assertTrue(vm.state.value.sessions.isEmpty())
        vm.setVisible(false)
    }

    @Test fun fileAndImageTransfersUseANewScopeEvenWhenTheSameTokenReturns() = runTest(dispatcher) {
        val access = RemoteFileAccess(backgroundScope, MutableStateFlow(state())) { client }
        every { client.attachmentScope } returns "credential"
        assertEquals("credential", access.attachmentScope(client))
        val restarted = RemoteFileAccess(backgroundScope, MutableStateFlow(state())) { client }
        restarted.registerDevice(id, "new-connection")
        assertNotEquals(access.attachmentScope(client), restarted.attachmentScope(client))
        access.forgetDevice("another")
        assertEquals("credential", access.attachmentScope(client))
        access.forgetDevice(id)
        val second = access.attachmentScope(client)
        assertNotEquals("credential", second)
        assertEquals(second, access.attachmentScope(client))
        access.forgetDevice(id)
        assertNotEquals(second, access.attachmentScope(client))
    }

    @Test fun diskRestoreAndPreviouslyAdmittedSaveCannotUndoCacheEviction() = runTest(dispatcher) {
        val store = mockk<RemoteModelCatalogStore>()
        val key = remoteModelCatalogKey(id, adapter)
        val old = listOf(RemoteModel("old", "Old", true))
        val restoring = CompletableDeferred<Map<String, RemoteModelCatalogEntry>>()
        val writing = CompletableDeferred<Unit>()
        val effects = mutableListOf<String>()
        coEvery { store.load() } coAnswers { restoring.await() }
        coEvery { store.save(any(), any(), any()) } coAnswers { writing.await(); effects.add("save"); Unit }
        coEvery { store.removeDevice(id) } coAnswers { effects.add("remove"); Unit }
        val cache = RemoteModelCatalogCache(store, backgroundScope)
        runCurrent()
        cache.record(key, old)
        cache.forgetDevice(id)
        restoring.complete(mapOf(key to RemoteModelCatalogEntry(old, 1)))
        runCurrent()
        assertNull(cache.cached(key))
        writing.complete(Unit)
        runCurrent()
        assertEquals(listOf("save", "remove"), effects)
    }
}

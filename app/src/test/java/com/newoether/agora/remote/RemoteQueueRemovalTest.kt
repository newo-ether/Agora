package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteQueueRemovalTest : RemoteViewModelFixture() {
    private val source = RemoteSource.AGORA
    private val caps = RemoteCapabilities(live = true, activeSend = "native-steer", idleSend = true)
    private val access = RemoteSessionAccess("scope", "canonical", "binding", caps)
    private val adapter = RemoteAdapter(source.id, source.family, source.origin, "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val device = RemoteDevice("device", "Computer", "http://computer/", RemoteDeviceStatus.CONNECTED,
        multiAdapter = true, adapters = listOf(adapter))
    private val first = RemoteQueuedMessage("first", "one", "same", removable = true)
    private val second = RemoteQueuedMessage("second", "two", "same", 2, true)
    private val ready = RemoteState(devices = listOf(device), deviceId = device.id, restoring = false,
        hydrationEnabled = true, session = session.copy(access = access),
        queued = listOf(first, second), runtime = RemoteRuntime("active", "turn"))
    private val owner = checkNotNull(ready.accessOwner)

    @Test fun onlyTheCurrentUniqueExplicitlyRemovableManualRowCanBeWithdrawn() {
        assertTrue(ready.canRemoveQueued(owner, first.id))
        assertTrue(ready.copy(runtime = RemoteRuntime("idle")).canRemoveQueued(owner, first.id))
        assertFalse(ready.canRemoveQueued(owner, "missing"))
        assertFalse(ready.canRemoveQueued("other", first.id))
        assertFalse(ready.copy(hydrationEnabled = false).canRemoveQueued(owner, first.id))
        assertFalse(ready.copy(queued = listOf(first, first)).canRemoveQueued(owner, first.id))
        assertFalse(ready.copy(queued = listOf(first.copy(removable = false))).canRemoveQueued(owner, first.id))
        assertFalse(ready.copy(session = session.copy(access = access.copy(capabilities = RemoteCapabilities())))
            .canRemoveQueued(owner, first.id))
        assertFalse(ready.copy(devices = listOf(device.copy(adapters = listOf(adapter.copy(family = "other")))))
            .canRemoveQueued(owner, first.id))
    }

    @Test fun animatedColumnAndAdmissionAgreeOnDuplicateMissingAndRetiredQueueIds() {
        val rows = listOf(first, second, first.copy(removable = false), first,
            first.copy(id = "bad/id"), first.copy(id = ""), second.copy(id = "pending", removable = false))
        val ids = rows.removableQueueIds()
        assertEquals(setOf(second.id), ids)
        val snapshot = ready.copy(queued = rows)
        rows.forEach { assertEquals(it.id in ids, snapshot.canRemoveQueued(owner, it.id)) }
    }

    @Test fun removesOnlyAfterReceiptAndKeepsCurrentRunAndNewDraft() = runTest(dispatcher) {
        val drafts = mapOf(checkNotNull(ready.owner) to "new text")
        val state = MutableStateFlow(ready.copy(drafts = drafts))
        val receipt = CompletableDeferred<Unit>()
        var refreshes = 0
        coEvery { client.removeQueued(session.id, first.id) } coAnswers { receipt.await() }
        val controls = RemoteControl(backgroundScope, state, { client }, { _, _ -> true }, { false }, { 1 }, { null })
        repeat(2) { controls.removeQueued(owner, first.id) { refreshes++ } }
        runCurrent()
        assertEquals(ready.queued, state.value.queued)
        assertFalse(state.value.isStopping)
        receipt.complete(Unit)
        runCurrent()
        assertEquals(listOf(second), state.value.queued)
        assertEquals(ready.runtime, state.value.runtime)
        assertEquals(drafts, state.value.drafts)
        assertEquals(1, refreshes)
        coVerify(exactly = 1) { client.removeQueued(session.id, first.id) }
        coVerify(exactly = 0) { client.stop(any(), any()) }
    }

    @Test fun aFailureOrReplacedBindingCannotDropInputOrRefreshTheReplacement() = runTest(dispatcher) {
        val state = MutableStateFlow(ready)
        val controls = RemoteControl(backgroundScope, state, { client }, { _, _ -> true }, { false }, { 1 }, { null })
        var refreshes = 0
        coEvery { client.removeQueued(any(), any()) } throws IOException("lost reply")
        controls.removeQueued(owner, first.id) { refreshes++ }
        runCurrent()
        assertEquals(ready.queued, state.value.queued)
        val receipt = CompletableDeferred<Unit>()
        coEvery { client.removeQueued(any(), any()) } coAnswers { receipt.await() }
        controls.removeQueued(owner, first.id) { refreshes++ }
        runCurrent()
        state.value = state.value.copy(session = session.copy(access = access.copy(binding = "replacement")))
        receipt.complete(Unit)
        runCurrent()
        controls.removeQueued(owner, first.id) { refreshes++ }
        runCurrent()
        assertEquals(ready.queued, state.value.queued)
        assertEquals(0, refreshes)
        coVerify(exactly = 2) { client.removeQueued(any(), any()) }
    }
}

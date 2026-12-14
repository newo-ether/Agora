package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

/**
 * The per-tab catalog cache: returning to a tab repaints its last catalog immediately while a
 * gated background refresh is still blocked, and the refresh then replaces the cache silently.
 * A removed source must never be redrawn from the cache.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteSessionCacheTest : RemoteViewModelFixture() {
    private val desktop = RemoteAdapter("codex-desktop", "codex", "desktop", "connected",
        nativeScopeId = "account-a", capabilities = RemoteCapabilities.legacy)
    private val cli = desktop.copy(id = "codex-cli", origin = "cli")
    private var advertised = listOf(desktop, cli)
    private val sourceClients = mutableMapOf<String, FiloClient>()

    private fun scoped(source: RemoteAdapter): FiloClient = sourceClients.getOrPut(source.id) {
        mockk<FiloClient>().also { scoped ->
            coEvery { scoped.models() } returns listOf(RemoteModel(source.id, source.id, true))
            coEvery { scoped.sessions(any()) } returns RemoteSessionPage(listOf(row(source)), null)
            coEvery { scoped.conversation(any(), any()) } returns bodyPage(emptyList(), null, emptyList(),
                RemoteRuntime("idle", model = source.id)).copy(access = row(source).access)
            every { scoped.events(any()) } answers { flow {
                emit(scoped.conversation("session"))
                awaitCancellation()
            } }
        }
    }
    private fun row(source: RemoteAdapter, scope: String = source.nativeScopeId) = session.copy(
        access = RemoteSessionAccess(scope, "shared-canonical", "${source.id}-binding", source.capabilities))

    private fun TestScope.open(): RemoteViewModel {
        every { client.adapters } answers { advertised }
        every { client.scoped(any()) } answers { scoped(advertised.first { it.id == firstArg<RemoteAccessPath>().adapterId }) }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true)
        runCurrent()
        return vm
    }

    @Test fun returningToACachedTabPaintsImmediatelyAndRefreshesSilently() = runTest(dispatcher) {
        val vm = open()
        assertEquals(listOf("session"), vm.state.value.sessions.map { it.id })
        val gate = CompletableDeferred<RemoteSessionPage>()
        coEvery { scoped(desktop).sessions(any()) } coAnswers { withContext(NonCancellable) { gate.await() } }
        vm.selectAdapter(cli.id)
        runCurrent()
        assertEquals("codex-cli-binding", vm.state.value.sessions.single().access?.binding)
        // Back on desktop: the cached catalog paints at once even though the refresh is gated.
        vm.selectAdapter(desktop.id)
        runCurrent()
        assertEquals("codex-desktop-binding", vm.state.value.sessions.single().access?.binding)
        assertTrue(vm.state.value.loading)
        gate.complete(RemoteSessionPage(listOf(session.copy(id = "fresh", title = "Fresh")), null))
        runCurrent()
        assertEquals(listOf("fresh"), vm.state.value.sessions.map { it.id })
        assertFalse(vm.state.value.loading)
        vm.setVisible(false)
    }

    @Test fun removedSourceNeverRedrawsFromCache() = runTest(dispatcher) {
        val vm = open()
        vm.selectAdapter(cli.id)
        runCurrent()
        assertEquals("codex-cli-binding", vm.state.value.sessions.single().access?.binding)
        advertised = listOf(desktop)
        advanceTimeBy(3000)
        runCurrent()
        assertEquals("unavailable", vm.state.value.selectedAdapter.state)
        assertTrue(vm.state.value.sessions.isEmpty())
        vm.setVisible(false)
    }
}
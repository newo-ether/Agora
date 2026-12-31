package com.newoether.agora.remote

import com.newoether.agora.mcp.McpConnectionStatus
import com.newoether.agora.ui.remote.remoteConnectionStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/**
 * A user-triggered refresh (pull-to-refresh, retry) re-reads /v1/info once, so every adapter
 * entry shows its current state; a failed re-read keeps the last known state.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteAdapterStatusRefreshTest : RemoteViewModelFixture() {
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
    private fun row(source: RemoteAdapter) = session.copy(
        access = RemoteSessionAccess(source.nativeScopeId, "shared-canonical", "${source.id}-binding", source.capabilities))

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

    @Test fun pullRefreshReReadsInfoSoEveryAdapterEntryShowsItsCurrentState() = runTest(dispatcher) {
        val vm = open()
        vm.selectAdapter("codex-cli")
        runCurrent()
        assertEquals(RemoteDeviceStatus.CONNECTED, vm.state.value.selectedAdapter.status)
        assertEquals(McpConnectionStatus.CONNECTED, vm.state.value.remoteConnectionStatus())
        // The TUI exits while the page stays open: /v1/info now reports the CLI adapter disconnected.
        advertised = listOf(desktop, cli.copy(state = "disconnected"))
        vm.refreshNow()
        runCurrent()
        assertEquals(listOf(RemoteDeviceStatus.CONNECTED, RemoteDeviceStatus.IDLE),
            vm.state.value.devices.single().adapters.map { it.status })
        assertEquals("codex-cli", vm.state.value.selectedAdapter.id)
        assertEquals(McpConnectionStatus.IDLE, vm.state.value.remoteConnectionStatus())
        coVerify(exactly = 2) { client.connect() }
        vm.setVisible(false)
    }

    @Test fun aFastCatalogCannotEndThePullWhileHarnessDiscoveryIsPending() = runTest(dispatcher) {
        val app = RemoteAdapter("deepseek-desktop", "deepseek", "desktop", "disconnected")
        val service = RemoteAdapter("deepseek-service", "deepseek", "service", "connected")
        advertised = listOf(desktop, app, service)
        val vm = open()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { client.connect() } coAnswers {
            gate.await()
            advertised = listOf(desktop, app.copy(state = "connected"), service.copy(state = "disconnected"))
            RemoteDeviceStatus.CONNECTED
        }
        try {
            vm.refreshNow()
            runCurrent()
            assertTrue(vm.state.value.loading)
            gate.complete(Unit)
            runCurrent()
            assertFalse(vm.state.value.loading)
            assertEquals(advertised, vm.state.value.devices.single().adapters)
            assertEquals(desktop.id, vm.state.value.selectedAdapter.id)
            coVerify(exactly = 2) { client.connect() }
        } finally {
            gate.complete(Unit)
            vm.setVisible(false)
        }
    }

    @Test fun pullThatRemovesTheSelectedSourceDoesNotBindAnUnavailableReader() = runTest(dispatcher) {
        val vm = open()
        vm.selectAdapter(cli.id)
        runCurrent()
        advertised = listOf(desktop)
        vm.refreshNow()
        runCurrent()
        assertEquals(cli.id, vm.state.value.selectedAdapter.id)
        assertEquals("unavailable", vm.state.value.selectedAdapter.state)
        assertTrue(vm.state.value.sessions.isEmpty())
        assertFalse(vm.state.value.loading)
        vm.setVisible(false)
    }

    @Test fun failedInfoRefreshKeepsTheLastKnownAdapterState() = runTest(dispatcher) {
        val vm = open()
        advertised = listOf(desktop, cli.copy(state = "disconnected"))
        coEvery { client.connect() } throws java.io.IOException("offline")
        vm.refreshNow()
        runCurrent()
        val device = vm.state.value.devices.single()
        assertEquals(RemoteDeviceStatus.CONNECTED, device.status)
        assertEquals(listOf(desktop, cli), device.adapters)
        assertEquals(McpConnectionStatus.CONNECTED, vm.state.value.remoteConnectionStatus())
        coEvery { client.connect() } returns RemoteDeviceStatus.CONNECTED
        vm.setVisible(false)
    }

    @Test fun plainRefreshKeepsItsExistingReadsAndNeverForcesInfo() = runTest(dispatcher) {
        val vm = open()
        coVerify(exactly = 1) { client.connect() }
        vm.refresh()
        runCurrent()
        coVerify(exactly = 1) { client.connect() }
        vm.setVisible(false)
    }

    @Test fun retryOnAConnectedDeviceAlsoReReadsInfo() = runTest(dispatcher) {
        val vm = open()
        coVerify(exactly = 1) { client.connect() }
        vm.retryConnection()
        runCurrent()
        coVerify(exactly = 2) { client.connect() }
        vm.setVisible(false)
    }
}
package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteDraftCatalogTest : RemoteViewModelFixture() {
    @Test fun permissionsStayWithinFamilyAndBothCurrentGrants() {
        val ds = RemotePermissionCatalog(listOf("read-only", "ask", "full", "auto"), "ask")
        val native = ds.intersect(RemotePermissionCatalog(listOf("ask", "full", "guardian"), "full"))
        assertNull(native.default)
        assertEquals(listOf(RemotePermission.WORKSPACE_WRITE, RemotePermission.FULL_ACCESS),
            RemotePermission.choices("deepseek", native))
        assertEquals(listOf("ask", "full"), RemotePermission.choices("deepseek", null).map { it.wire })
        assertEquals(listOf("ask", "guardian", "full"), RemotePermission.choices("codex", null).map { it.wire })
        assertEquals(listOf("ask", "full"), RemotePermission.choices("codex", ds).map { it.wire })
        assertTrue(RemotePermission.choices("deepseek", RemotePermissionCatalog()).isEmpty())
        for (family in listOf("agora", "claude", "opencode", "antigravity", "unknown")) {
            assertTrue(RemotePermission.choices(family, ds).isEmpty())
        }
    }

    @Test fun creationNeedsConnectedConfigurableSourceAndALiveCatalog() {
        val caps = RemoteCapabilities.legacy.copy(controls = RemoteControls(permission = true),
            permissionCatalog = RemotePermissionCatalog(listOf("ask", "read-only"), "ask"))
        val source = RemoteAdapter("deepseek-service", "deepseek", "service", "connected",
            nativeScopeId = "service", capabilities = caps)
        val one = RemoteModel("one", "One")
        val two = RemoteModel("two", "Two")
        fun draft(adapter: RemoteAdapter = source) = RemoteState(
            deviceId = "d", devices = listOf(RemoteDevice("d", "d", "", RemoteDeviceStatus.CONNECTED,
                adapters = listOf(adapter), multiAdapter = true)),
            session = session, draftSessionId = session.id, models = listOf(one, two))
        val state = draft()
        assertTrue(state.canCreate)
        assertTrue(state.canChooseModel)
        assertFalse(state.canSend)
        assertNull(state.selectedModel)
        assertEquals("ask", state.selectedPermission)
        assertNull(state.chosenDraftPermission)
        assertFalse(draft(source.copy(state = "unavailable")).canCreate)
        assertFalse(draft(source.copy(capabilities = caps.copy(models = false))).canCreate)
        assertFalse(draft(source.copy(capabilities = caps.copy(settings = listOf("effort")))).canCreate)
        assertFalse(draft(source.copy(capabilities = caps.copy(create = false))).canCreate)
        assertFalse(state.copy(cachedModelsOnly = true).canCreate)
        assertFalse(state.copy(models = emptyList()).canCreate)
        assertTrue(state.copy(models = listOf(two)).canSend)
        val chosen = state.copy(draftSettings = RemoteSettings(model = "two"))
        assertTrue(chosen.canSend)
        assertFalse(chosen.copy(draftPermission = chosen.owner!! to "auto").canSend)
        assertFalse(chosen.copy(models = listOf(one.copy(isDefault = true))).canSend)
        assertEquals("one", state.copy(models = listOf(one.copy(isDefault = true), two)).selectedModel)
        assertNull(state.copy(models = listOf(one.copy(isDefault = true), two.copy(isDefault = true))).selectedModel)
    }

    @Test fun newChatWaitsForAUsableModelCatalogAndReusesTheCompletedRead() = runTest(dispatcher) {
        val catalog = CompletableDeferred<List<RemoteModel>>()
        coEvery { client.models() } coAnswers { catalog.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }; runCurrent()
        saveAndSelect(vm); vm.setVisible(true); runCurrent()
        assertTrue(vm.state.value.modelsLoading)
        assertFalse(vm.state.value.canCreate)
        vm.newSession()
        assertNull(vm.state.value.owner)
        catalog.complete(listOf(RemoteModel("model", "Model", true))); runCurrent()
        assertTrue(vm.state.value.canCreate)
        vm.newSession()
        val owner = requireNotNull(vm.state.value.owner)
        assertTrue(vm.state.value.isDraft)
        assertEquals(owner, vm.state.value.composerFocusOwner)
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
        catalog.completeExceptionally(IOException("Offline model catalog")); runCurrent()
        assertFalse(vm.state.value.modelsLoading)
        assertFalse(vm.state.value.canCreate)
        vm.newSession()
        assertFalse(vm.state.value.isDraft)
        assertNull(vm.state.value.selectedModel)
        vm.send(); runCurrent()
        coVerify(exactly = 0) { client.create(any(), any(), any(), any()) }
        coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        assertTrue(vm.state.value.attempts.isEmpty())
        coEvery { client.models() } returns listOf(RemoteModel("model", "Model", true))
        vm.refreshModels(); runCurrent()
        vm.newSession()
        val owner = requireNotNull(vm.state.value.owner)
        vm.editDraft(owner, "hello"); vm.send(); runCurrent()
        coVerify(exactly = 1) { client.create("hello", any(), emptyList(), RemoteSettings(model = "model")) }
        assertEquals(owner, vm.state.value.owner)
        vm.setVisible(false)
    }
}

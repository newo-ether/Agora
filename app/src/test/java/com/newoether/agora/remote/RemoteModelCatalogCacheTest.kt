package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteModelCatalogCacheTest : RemoteViewModelFixture() {
    @get:Rule val temporary = TemporaryFolder()

    private val device = "http://computer/"
    private val adapter = RemoteAdapter.legacy(RemoteDeviceStatus.CONNECTED)
    private val catalogKey = remoteModelCatalogKey(device, adapter)
    private val cached = listOf(RemoteModel("cached", "Cached", true))

    private fun diskStore() = RemoteModelCatalogStore(File(temporary.root, "catalogs.json"))

    @Test fun catalogRoundTripsThroughDiskAndDropsWithItsDevice() = runBlocking {
        diskStore().save(catalogKey, cached, 1L)
        diskStore().save(remoteModelCatalogKey("http://other/", adapter), listOf(RemoteModel("other", "Other")), 2L)
        assertEquals(cached, diskStore().load()[catalogKey]?.models)
        diskStore().removeDevice(device)
        val afterRemoval = diskStore().load()
        assertFalse(afterRemoval.containsKey(catalogKey))
        assertEquals(listOf(RemoteModel("other", "Other")), afterRemoval.values.single().models)
    }

    @Test fun corruptCatalogFileRestoresColdAndStillAcceptsWrites() = runBlocking {
        val file = File(temporary.root, "catalogs.json")
        file.writeText("{ not json")
        val store = RemoteModelCatalogStore(file)
        assertTrue(store.load().isEmpty())
        store.save(catalogKey, cached, 1L)
        assertEquals(cached, store.load()[catalogKey]?.models)
    }

    @Test fun pruningKeepsTheNewestCatalogs() = runBlocking {
        val store = RemoteModelCatalogStore(File(temporary.root, "catalogs.json"))
        repeat(33) { index ->
            store.save(remoteModelCatalogKey("http://device$index/", adapter), listOf(RemoteModel("m", "M")), index.toLong())
        }
        val entries = store.load()
        assertEquals(32, entries.size)
        assertFalse(entries.containsKey(remoteModelCatalogKey("http://device0/", adapter)))
    }

    @Test fun cachedCatalogOpensModelListAtOnceWhileRevalidating() = runTest(dispatcher) {
        val store = mockk<RemoteModelCatalogStore>()
        coEvery { store.load() } returns mapOf(catalogKey to RemoteModelCatalogEntry(cached, 1L))
        val fresh = listOf(RemoteModel("fresh", "Fresh", true))
        val gate = CompletableDeferred<List<RemoteModel>>()
        coEvery { client.models() } coAnswers { gate.await() }
        coEvery { store.save(any(), any(), any()) } returns Unit
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher, modelCatalogStore = store) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true); runCurrent()
        // The cached list is published synchronously while the network read is still pending.
        assertEquals(cached, vm.state.value.models)
        assertFalse(vm.state.value.modelsLoading)
        gate.complete(fresh)
        runCurrent()
        assertEquals(fresh, vm.state.value.models)
        coVerify(exactly = 1) { client.models() }
        coVerify(exactly = 1) { store.save(catalogKey, fresh, any()) }
        vm.setVisible(false)
    }

    @Test fun coldCatalogStillBlocksUntilTheFirstFetchCompletes() = runTest(dispatcher) {
        val store = mockk<RemoteModelCatalogStore>()
        coEvery { store.load() } returns emptyMap()
        coEvery { store.save(any(), any(), any()) } returns Unit
        val gate = CompletableDeferred<List<RemoteModel>>()
        coEvery { client.models() } coAnswers { gate.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher, modelCatalogStore = store) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true); runCurrent()
        assertTrue(vm.state.value.modelsLoading)
        assertTrue(vm.state.value.models.isEmpty())
        val first = listOf(RemoteModel("first", "First"))
        gate.complete(first)
        runCurrent()
        assertEquals(first, vm.state.value.models)
        assertFalse(vm.state.value.modelsLoading)
        coVerify(exactly = 1) { client.models() }
        vm.setVisible(false)
    }

    @Test fun failedRevalidationKeepsTheCachedCatalog() = runTest(dispatcher) {
        val store = mockk<RemoteModelCatalogStore>()
        coEvery { store.load() } returns mapOf(catalogKey to RemoteModelCatalogEntry(cached, 1L))
        coEvery { client.models() } coAnswers { throw IOException("offline") }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher, modelCatalogStore = store) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true); runCurrent()
        assertEquals(cached, vm.state.value.models)
        assertFalse(vm.state.value.modelsLoading)
        coVerify(exactly = 0) { store.save(any(), any(), any()) }
        vm.setVisible(false)
    }

    @Test fun repeatedMenuClicksDoNotStackModelRequests() = runTest(dispatcher) {
        val store = mockk<RemoteModelCatalogStore>()
        coEvery { store.load() } returns emptyMap()
        coEvery { store.save(any(), any(), any()) } returns Unit
        val gate = CompletableDeferred<List<RemoteModel>>()
        coEvery { client.models() } coAnswers { gate.await() }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher, modelCatalogStore = store) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true); runCurrent()
        vm.refreshModels(); vm.refreshModels(); runCurrent()
        coVerify(exactly = 1) { client.models() }
        gate.complete(cached)
        runCurrent()
        vm.setVisible(false)
    }
}

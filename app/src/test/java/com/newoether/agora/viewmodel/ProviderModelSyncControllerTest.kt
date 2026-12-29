package com.newoether.agora.viewmodel

import com.newoether.agora.data.ProviderCatalogStore
import com.newoether.agora.api.ModelFetchTimeoutException
import com.newoether.agora.data.ModelDiscoveryPlan
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProviderModelSyncControllerTest {
    @Test
    fun `full sync counts unconfigured providers as skipped then saves one successful fingerprint`() =
        runTest {
            val providers = registry()
            val catalog = catalog()
            val admitted = plan.copy(names = listOf("Cloud", "Missing"))
            coEvery { catalog.plan() } returns admitted
            coEvery { providers.fetchModelsForProvider("Missing") } returns emptyList()
            coEvery { providers.fetchModelsForProvider("Cloud") } returns listOf("Cloud:model")
            val completed = CompletableDeferred<ProviderModelSyncOutcome>()
            val controller = ProviderModelSyncController(providers, catalog, this)

            controller.start(request()) { completed.complete(it) }
            val outcome = completed.await()

            assertEquals(1, outcome.successfulProviderCount)
            assertEquals(1, outcome.skippedProviderCount)
            assertEquals(emptyList<ProviderModelSyncFailure>(), outcome.failures)
            assertFalse(controller.isSyncing.value)
            coVerify(exactly = 1) { providers.fetchModelsForProvider("Missing") }
            coVerify(exactly = 1) { catalog.reconcileEnabled() }
            coVerify(exactly = 1) {
                catalog.recordAttempt(admitted)
            }
            coVerify(exactly = 1) { catalog.plan() }
        }

    @Test
    fun `provider failure is typed and records the attempted fingerprint`() = runTest {
        val providers = registry()
        val catalog = catalog()
        coEvery { providers.fetchModelsForProvider("Cloud") } throws ModelFetchTimeoutException()
        val completed = CompletableDeferred<ProviderModelSyncOutcome>()
        val controller = ProviderModelSyncController(providers, catalog, this)

        controller.start(request()) { completed.complete(it) }
        val outcome = completed.await()

        assertEquals(0, outcome.successfulProviderCount)
        assertEquals(0, outcome.skippedProviderCount)
        assertEquals(
            listOf(ProviderModelSyncFailure("Cloud", "timeout")),
            outcome.failures,
        )
        assertFalse(controller.isSyncing.value)
        coVerify(exactly = 1) {
            catalog.recordAttempt(plan)
        }
    }

    @Test
    fun `global failure records the attempted fingerprint`() = runTest {
        val providers = registry()
        val catalog = catalog()
        coEvery { providers.awaitInitialSync() } throws IllegalStateException("broken")
        val completed = CompletableDeferred<ProviderModelSyncOutcome>()
        val controller = ProviderModelSyncController(providers, catalog, this)

        controller.start(request()) { completed.complete(it) }
        val outcome = completed.await()

        assertEquals(
            listOf(ProviderModelSyncFailure("Models", "broken")),
            outcome.failures,
        )
        assertFalse(controller.isSyncing.value)
        coVerify(exactly = 1) {
            catalog.recordAttempt(plan)
        }
        coVerify(exactly = 1) { catalog.plan() }
    }

    @Test
    fun `second request while active is rejected without duplicate provider work`() = runTest {
        val providers = registry()
        val catalog = catalog()
        val releaseProvider = CompletableDeferred<Unit>()
        coEvery { providers.fetchModelsForProvider("Cloud") } coAnswers {
            releaseProvider.await()
            listOf("Cloud:model")
        }
        val outcomes = mutableListOf<ProviderModelSyncOutcome>()
        val controller = ProviderModelSyncController(providers, catalog, this)

        controller.start(request()) { outcomes += it }
        runCurrent()
        assertTrue(controller.isSyncing.value)
        controller.start(request()) { outcomes += it }
        runCurrent()
        releaseProvider.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, outcomes.size)
        assertFalse(controller.isSyncing.value)
        coVerify(exactly = 1) { providers.fetchModelsForProvider("Cloud") }
    }

    @Test
    fun `scope cancellation clears admission and emits no completion`() = runTest {
        val providers = registry()
        val catalog = catalog()
        coEvery { providers.fetchModelsForProvider("Cloud") } coAnswers { awaitCancellation() }
        val owner = SupervisorJob()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + owner)
        var completionCount = 0
        val controller = ProviderModelSyncController(providers, catalog, scope)

        controller.start(request()) { completionCount++ }
        runCurrent()
        assertTrue(controller.isSyncing.value)
        owner.cancel()
        advanceUntilIdle()

        assertFalse(controller.isSyncing.value)
        assertEquals(0, completionCount)
        coVerify(exactly = 0) { catalog.recordAttempt(any()) }
    }

    @Test
    fun noListedProvidersLeavesHiddenCatalogUntouched() = runTest {
        val providers = registry()
        val catalog = catalog()
        coEvery { catalog.plan() } returns plan.copy(names = emptyList())
        val completed = CompletableDeferred<ProviderModelSyncOutcome>()
        ProviderModelSyncController(providers, catalog, this).start(request()) { completed.complete(it) }
        assertEquals(ProviderModelSyncOutcome(emptyList(), 0, 0), completed.await())
        coVerify(exactly = 0) { providers.fetchModelsForProvider(any()) }
    }

    @Test
    fun automaticSyncSkipsUnchangedConfigurationAndManualSyncStillRuns() = runTest {
        val providers = registry()
        val catalog = catalog()
        coEvery { catalog.plan() } returns plan.copy(changed = false)
        coEvery { providers.fetchModelsForProvider("Cloud") } returns listOf("Cloud:model")
        val controller = ProviderModelSyncController(providers, catalog, this)
        val outcomes = mutableListOf<ProviderModelSyncOutcome>()
        controller.start(request().copy(onlyIfChanged = true)) { outcomes += it }
        advanceUntilIdle()
        assertFalse(controller.isSyncing.value)
        assertTrue(outcomes.isEmpty())
        coVerify(exactly = 0) { providers.fetchModelsForProvider(any()) }
        coVerify(exactly = 0) { catalog.recordAttempt(any()) }
        controller.start(request()) { outcomes += it }
        advanceUntilIdle()
        assertEquals(1, outcomes.single().successfulProviderCount)
    }

    @Test
    fun unreadableMetadataReleasesAdmissionBeforeReportingAndNeverSavesAFakeFingerprint() = runTest {
        val catalog = catalog()
        coEvery { catalog.plan() } throws IllegalStateException("broken")
        val controller = ProviderModelSyncController(registry(), catalog, this)
        val completed = CompletableDeferred<ProviderModelSyncOutcome>()
        controller.start(request()) {
            assertFalse(controller.isSyncing.value)
            completed.complete(it)
        }
        assertEquals("Models", completed.await().failures.single().providerName)
        coVerify(exactly = 0) { catalog.recordAttempt(any()) }
    }

    private val plan = ModelDiscoveryPlan(listOf("Cloud"), "admitted", true)

    private fun registry() = mockk<ProviderRegistry>().also { providers ->
        coEvery { providers.awaitInitialSync() } returns Unit
    }

    private fun catalog() = mockk<ProviderCatalogStore>().also { catalog ->
        coEvery { catalog.plan() } returns plan
        coEvery { catalog.reconcileEnabled() } returns Unit
        coEvery { catalog.recordAttempt(any()) } returns Unit
    }

    private fun request() = ProviderModelSyncRequest(
        failureLabels = ModelSyncFailureLabels(
            noModels = "empty",
            timeout = "timeout",
            invalidResponse = "invalid",
            unknown = "unknown",
        ),
        globalProviderName = "Models",
    )
}

package com.newoether.agora.viewmodel

import com.newoether.agora.data.ProviderConnections
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.newoether.agora.data.EmbeddingCatalog
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
import com.newoether.agora.data.local.EmbeddingCacheCounts
import com.newoether.agora.data.local.SemanticIndexLedgerEntity
import com.newoether.agora.data.local.SemanticLedgerStateRow
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.service.EmbeddingCacheGate
import com.newoether.agora.service.EmbeddingCacheWorker
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Scheduling-gap coverage: mutations that only dirty the ledger (deletions, eligibility
 * edits, leftovers from a killed run) must still wake the cache worker while Auto Cache is
 * on, and a chain that ended in failure must stay left to the explicit retry affordance.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RagManagerCacheSchedulingTest {
    private val model = EmbeddingModelConfig(id = "model", name = "Model", type = EmbeddingModelType.REMOTE)
    private val catalog = MutableStateFlow(EmbeddingCatalog(listOf(model), model.id))
    private val work = MutableStateFlow<List<WorkInfo>>(emptyList())
    private val repository = mockk<ConversationRepository>()
    private val settings = mockk<SettingsRepository>(relaxed = true)
    private val workManager = mockk<WorkManager>(relaxed = true)
    private val ownerJob = SupervisorJob()
    private val scope = CoroutineScope(ownerJob + Dispatchers.Default)
    private lateinit var manager: RagManager

    @Before
    fun setUp() {
        mockkObject(WorkManager.Companion)
        every { WorkManager.getInstance(any()) } returns workManager
        every { workManager.getWorkInfosForUniqueWorkFlow(any()) } returns work
        every { settings.search.embeddingCatalog } returns catalog
        coEvery { settings.search.modelEdits.current() } coAnswers { catalog.value }
        every { settings.providers.connections } returns MutableStateFlow(ProviderConnections.Unavailable)
        coEvery { settings.awaitInitialLoad() } returns Unit
        every { repository.database } returns null
        coEvery { repository.getEmbeddingCacheCounts(any()) } answers {
            EmbeddingCacheCounts(10, firstArg<List<String>>().associateWith { 4 })
        }
        coEvery { repository.getSemanticLedgers(any()) } returns listOf(
            SemanticIndexLedgerEntity(model.id, state = SemanticIndexLedgerEntity.STATE_CURRENT, updatedAt = 0),
        )
        every { repository.observeSemanticLedgerStates() } returns flowOf(emptyList())
        manager = RagManager(repository, settings, ApplicationProvider.getApplicationContext(), scope) { }
    }

    @Test
    fun stopPersistsAcrossAutomaticWakeupsUntilThatModelIsResumed() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val id = UUID.randomUUID().toString()
        val operation = mockk<androidx.work.Operation>()
        val future = com.google.common.util.concurrent.SettableFuture.create<androidx.work.Operation.State.SUCCESS>()
        future.set(androidx.work.Operation.SUCCESS)
        every { operation.result } returns future
        every { workManager.cancelUniqueWork(EmbeddingCacheWorker.workNameFor(id)) } returns operation

        EmbeddingCacheGate.stop(context, id, workManager)
        var scheduled = 0
        EmbeddingCacheGate.admit(context, id) { scheduled++ }
        org.junit.Assert.assertEquals(0, scheduled)
        EmbeddingCacheGate.admit(context, "other") { scheduled++ }
        org.junit.Assert.assertEquals(1, scheduled)
        EmbeddingCacheGate.admit(context, id, manual = true) { scheduled++ }
        EmbeddingCacheGate.admit(context, id) { scheduled++ }
        org.junit.Assert.assertEquals(3, scheduled)
    }

    @After
    fun tearDown() = runBlocking {
        ownerJob.cancelAndJoin()
        unmockkAll()
    }

    @Test
    fun dirtyLedgerWithoutDurableWorkReschedulesWhenAutoCacheIsOn() = runBlocking {
        mockkObject(EmbeddingCacheWorker.Companion)
        coEvery { EmbeddingCacheWorker.repairLegacyChain(any(), any()) } returns Unit
        val scheduled = CompletableDeferred<Unit>()
        coEvery { EmbeddingCacheWorker.schedule(any(), any(), any()) } coAnswers { scheduled.complete(Unit) }
        coEvery { settings.application.getAutoCacheEnabled() } returns true
        coEvery { repository.getOrAdmitSemanticLedgerState(model.id) } returns
            SemanticIndexLedgerEntity.STATE_CURRENT
        coEvery { repository.getSemanticLedgers(any()) } returns listOf(
            SemanticIndexLedgerEntity(model.id, state = SemanticIndexLedgerEntity.STATE_PENDING, updatedAt = 0),
        )
        every { repository.observeSemanticLedgerStates() } returns MutableStateFlow(
            listOf(SemanticLedgerStateRow(model.id, SemanticIndexLedgerEntity.STATE_PENDING)),
        )
        manager.startPostList()
        withTimeout(5_000) { scheduled.await() }
    }

    @Test
    fun mutationLandingMidRunReschedulesAtTheIdleEdge() = runBlocking {
        mockkObject(EmbeddingCacheWorker.Companion)
        coEvery { EmbeddingCacheWorker.repairLegacyChain(any(), any()) } returns Unit
        val scheduled = CompletableDeferred<Unit>()
        coEvery { EmbeddingCacheWorker.schedule(any(), any(), any()) } coAnswers { scheduled.complete(Unit) }
        coEvery { settings.application.getAutoCacheEnabled() } returns true
        coEvery { repository.getSemanticLedgers(any()) } returns listOf(
            SemanticIndexLedgerEntity(model.id, state = SemanticIndexLedgerEntity.STATE_PENDING, updatedAt = 0),
        )
        val observed = recordWorkObservations()
        openPage()
        awaitRow { it.cached == 4 }
        publishWork(listOf(info(WorkInfo.State.RUNNING)), observed)
        awaitRow { it.workActive }
        publishWork(listOf(info(WorkInfo.State.SUCCEEDED)), observed)
        withTimeout(5_000) { scheduled.await() }
    }

    @Test
    fun failedChainLeavesTheDirtyLedgerToTheExplicitRetry() = runBlocking {
        mockkObject(EmbeddingCacheWorker.Companion)
        coEvery { EmbeddingCacheWorker.repairLegacyChain(any(), any()) } returns Unit
        coEvery { EmbeddingCacheWorker.schedule(any(), any(), any()) } returns Unit
        coEvery { settings.application.getAutoCacheEnabled() } returns true
        coEvery { repository.getSemanticLedgers(any()) } returns listOf(
            SemanticIndexLedgerEntity(model.id, state = SemanticIndexLedgerEntity.STATE_PENDING, updatedAt = 0),
        )
        val observed = recordWorkObservations()
        openPage()
        awaitRow { it.cached == 4 }
        publishWork(listOf(info(WorkInfo.State.RUNNING)), observed)
        awaitRow { it.workActive }
        publishWork(listOf(info(WorkInfo.State.FAILED)), observed)
        awaitRow { !it.workActive }
        coVerify(exactly = 0) { EmbeddingCacheWorker.schedule(any(), any(), any()) }
    }

    private fun openPage(): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        manager.observeCachePresentation()
    }

    private fun recordWorkObservations(): Channel<List<WorkInfo>> {
        val observed = Channel<List<WorkInfo>>(Channel.UNLIMITED)
        every { workManager.getWorkInfosForUniqueWorkFlow(any()) } returns flow {
            work.collect { infos ->
                emit(infos)
                observed.send(infos)
            }
        }
        return observed
    }

    private suspend fun publishWork(infos: List<WorkInfo>, observed: Channel<List<WorkInfo>>) {
        work.value = infos
        withTimeout(5_000) {
            while (observed.receive() != infos) {
                // Wait for this transition's collector to finish.
            }
        }
    }

    private suspend fun awaitRow(predicate: (EmbeddingCacheRowSnapshot) -> Boolean) =
        withTimeout(5_000) {
            manager.cacheRows.first { rows -> rows[model.id]?.let(predicate) == true }.getValue(model.id)
        }

    private fun info(state: WorkInfo.State) =
        WorkInfo(UUID.randomUUID(), state, emptySet(), progress = Data.EMPTY)
}

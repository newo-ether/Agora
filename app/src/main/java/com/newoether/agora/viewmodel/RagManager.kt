package com.newoether.agora.viewmodel

import android.content.Context
import androidx.work.WorkManager
import com.newoether.agora.R
import com.newoether.agora.data.ProviderEndpoint
import com.newoether.agora.data.embeddingEndpoint
import com.newoether.agora.data.resolveEmbeddingConnection
import com.newoether.agora.data.EmbeddingCacheLocks
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingChange
import com.newoether.agora.data.local.SemanticIndexLedgerEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.data.repository.awaitSemanticMetadataReady
import com.newoether.agora.data.repository.ensureSemanticMetadataState
import com.newoether.agora.service.EmbeddingCacheGate
import com.newoether.agora.service.EmbeddingCacheWorker
import com.newoether.agora.service.SemanticMetadataWorker
import com.newoether.agora.util.Constants
import com.newoether.agora.util.DebugLog
import com.newoether.agora.util.SnackbarEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal fun isEmbeddingMessageIdEligible(messageId: String): Boolean =
    !messageId.startsWith(Constants.COMPACT_MSG_PREFIX) &&
        !messageId.startsWith(Constants.TOOL_MSG_PREFIX) &&
        !messageId.startsWith(Constants.RESULT_MSG_PREFIX)

/**
 * Owns embedding-model settings, semantic-ledger admission, durable worker scheduling,
 * and the retained aggregate presentation used by Conversation Search settings.
 * Embedding generation belongs only to [EmbeddingCacheWorker] and the read-only RAG query path.
 */
class RagManager(
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val emitSnackbar: suspend (SnackbarEvent) -> Unit,
) {
    val activeEmbeddingModel: StateFlow<EmbeddingModelConfig?> =
        combine(settings.search.embeddingCatalog, settings.providers.connections) { catalog, connections ->
            catalog.active?.resolveEmbeddingConnection { connections }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    private val workManager = WorkManager.getInstance(appContext)
    private val _cacheRows =
        MutableStateFlow<Map<String, EmbeddingCacheRowSnapshot>>(emptyMap())
    internal val cacheRows: StateFlow<Map<String, EmbeddingCacheRowSnapshot>> =
        _cacheRows.asStateFlow()
    private val scheduledCacheWorkIds =
        java.util.concurrent.ConcurrentHashMap<String, java.util.UUID>()

    @Volatile private var cacheCountRefreshJob: Job? = null
    @Volatile private var pendingRefreshModels: List<EmbeddingModelConfig>? = null
    private var refreshingModelIds: Set<String> = emptySet()
    private var pendingRetryFailed = false
    @Volatile private var cacheWorkObservationJob: Job? = null
    @Volatile private var observedModelIds: Set<String> = emptySet()
    private val cachePresentationSubscribers = mutableSetOf<Any>()
    private var cacheCountsDirty = false
    @Volatile private var postListStarted = false

    @Synchronized
    fun startPostList() {
        if (postListStarted) return
        postListStarted = true
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            schedulePendingMetadata()
            if (settings.application.getAutoCacheEnabled()) repairDelayedCacheWork()
            settings.search.modelEdits.current().active?.id?.let { activeId ->
                admitActiveModel(activeId)
            }
        }
        // Semantic search needs an embedding model. Watch deletions after the on-disk load
        // barrier, so the empty default of the hot flow can never settle a stored selection.
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            settings.search.embeddingCatalog
                .map { it.models.isEmpty() }
                .distinctUntilChanged()
                .collect { empty -> if (empty) settleSearchMethods() }
        }
        // Ledger state transitions that no mutation path schedules work for (conversation
        // deletion, eligibility edits, leftovers from a killed run) must still wake the cache
        // worker while Auto Cache is on. The state-only projection keeps mid-run revision
        // writes silent; the work-idle transition inside observeCacheWork covers those.
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            conversations.observeSemanticLedgerStates()
                .distinctUntilChanged()
                .collect { schedulePendingCacheModels() }
        }
    }

    private suspend fun settleSearchMethods() {
        try {
            settings.search.settleSearchMethodsWithoutEmbeddingModel()
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            DebugLog.e("RagManager", "Failed to settle conversation search methods", error)
        }
    }

    /** Keeps aggregate work alive only while a settings page needs its presentation. */
    suspend fun observeCachePresentation(): Nothing {
        val subscriber = Any()
        synchronized(this) { cachePresentationSubscribers.add(subscriber) }
        try {
            settings.awaitInitialLoad()
            loadCacheCounts()
            awaitCancellation()
        } finally {
            synchronized(this) {
                cachePresentationSubscribers.remove(subscriber)
                if (cachePresentationSubscribers.isEmpty()) {
                    pendingRefreshModels = null
                    pendingRetryFailed = false
                    cacheCountsDirty = false
                    cacheCountRefreshJob?.cancel()
                    cacheWorkObservationJob?.cancel()
                    cacheWorkObservationJob = null
                    observedModelIds = emptySet()
                }
            }
        }
    }

    fun loadCacheCounts() {
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            synchronized(this@RagManager) {
                if (cachePresentationSubscribers.isEmpty()) return@launch
                val models = settings.search.embeddingCatalog.value.models
                observeCacheWork(models.mapTo(linkedSetOf(), EmbeddingModelConfig::id))
                requestCacheCountRefresh(models = models, dataChanged = false, retryFailed = true)
            }
            repairDelayedCacheWork()
        }
    }

    private suspend fun repairDelayedCacheWork() {
        settings.search.embeddingCatalog.value.models.forEach { model ->
            runCatching {
                EmbeddingCacheGate.admit(appContext, model.id) {
                    EmbeddingCacheWorker.repairLegacyChain(model.id, workManager)
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                DebugLog.e(
                    "RagManager",
                    "Failed to repair legacy cache work for ${model.id}",
                    error,
                )
            }
        }
    }

    @Synchronized
    private fun requestCacheCountRefresh(
        models: List<EmbeddingModelConfig> = settings.search.embeddingCatalog.value.models,
        dataChanged: Boolean = true,
        retryFailed: Boolean = false,
    ) {
        if (cachePresentationSubscribers.isEmpty()) return
        val configuredIds = settings.search.embeddingCatalog.value.models.mapTo(linkedSetOf(), EmbeddingModelConfig::id)
        pruneRemovedModels(configuredIds)
        if (configuredIds.isEmpty()) {
            pendingRefreshModels = null
            pendingRetryFailed = false
            cacheCountsDirty = false
            return
        }
        // A delayed model must not prevent another model's final count from refreshing.
        val busy = _cacheRows.value.filterValues { it.workActive && !it.retryWaiting && it.cached != null }.keys
        if (configuredIds.any { it in busy }) {
            cacheCountsDirty = true
            pendingRetryFailed = pendingRetryFailed || retryFailed
        }
        val retry = retryFailed || pendingRetryFailed
        val eligibleModels = models.filter { model ->
            val row = _cacheRows.value[model.id]
            model.id in configuredIds && model.id !in busy && (retry || row?.countFailed != true || row.cached != null)
        }
        if (eligibleModels.isEmpty()) return
        val modelIds = eligibleModels.mapTo(linkedSetOf(), EmbeddingModelConfig::id)
        if (cacheCountRefreshJob != null) {
            if (cacheCountRefreshJob?.isActive != true || dataChanged || modelIds != refreshingModelIds ||
                retry && modelIds.any { _cacheRows.value[it]?.countFailed == true }) {
                pendingRefreshModels = models
                pendingRetryFailed = pendingRetryFailed || retry
            }
            return
        }
        cacheCountsDirty = false
        pendingRetryFailed = false
        refreshingModelIds = modelIds
        lateinit var refreshJob: Job
        refreshJob = scope.launch(
            context = Dispatchers.IO,
            start = CoroutineStart.LAZY,
        ) {
            _cacheRows.update { rows ->
                modelIds.fold(rows) { current, modelId ->
                    current + (modelId to EmbeddingCacheRowReducer.refreshRequested(current[modelId]))
                }
            }
            try {
                repeat(2) { attempt ->
                    try {
                        refreshCachePresentation(eligibleModels)
                        return@launch
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        val unknown = modelIds.any { _cacheRows.value[it]?.cached == null }
                        if (attempt == 1 || !unknown) {
                            markCacheCountFailure(modelIds)
                            DebugLog.e("RagManager", "Failed to refresh semantic cache presentation", error)
                            return@launch
                        }
                    }
                }
            } finally {
                _cacheRows.update { rows -> rows.mapValues { (id, row) ->
                    if (id in modelIds) row.copy(countLoading = false) else row
                } }
                synchronized(this@RagManager) {
                    val retryPending = pendingRetryFailed
                    val pending = takePendingRefresh(refreshJob)
                    pendingRetryFailed = false
                    if (pending != null && scope.isActive && cachePresentationSubscribers.isNotEmpty()) {
                        requestCacheCountRefresh(models = pending, retryFailed = retryPending)
                    }
                }
            }
        }
        cacheCountRefreshJob = refreshJob
        refreshJob.start()
    }

    private suspend fun refreshCachePresentation(models: List<EmbeddingModelConfig>) {
        val requestedModelIds = models.map(EmbeddingModelConfig::id).toSet()
        val configuredIds = settings.search.embeddingCatalog.value.models
            .mapTo(linkedSetOf(), EmbeddingModelConfig::id)
            .intersect(requestedModelIds)
        if (configuredIds.isEmpty()) {
            _cacheRows.update { it - requestedModelIds }
            return
        }
        var snapshot = conversations.getEmbeddingCacheCounts(configuredIds.toList())
        if (!snapshot.complete) {
            SemanticMetadataWorker.schedule(workManager)
            conversations.awaitSemanticMetadataReady()
            snapshot = conversations.getEmbeddingCacheCounts(configuredIds.toList())
            check(snapshot.complete) { "Semantic metadata is not ready after bootstrap completion" }
        }
        val total = snapshot.total
        val stillConfigured = settings.search.embeddingCatalog.value.models
            .mapTo(linkedSetOf(), EmbeddingModelConfig::id)
            .intersect(configuredIds)
        val counts = stillConfigured.associateWith { modelId ->
            snapshot.cachedByModel.getValue(modelId) to total
        }
        check(total >= 0 && counts.values.all { it.first in 0..total })
        _cacheRows.update { current ->
            stillConfigured.fold(current - requestedModelIds) { rows, modelId ->
                val count = checkNotNull(counts[modelId])
                rows + (
                    modelId to EmbeddingCacheRowReducer.refreshed(
                        previous = current[modelId],
                        cached = count.first,
                        total = count.second,
                    )
                )
            }
        }
    }

    private fun markCacheCountFailure(modelIds: Set<String>) {
        val configuredIds = settings.search.embeddingCatalog.value.models
            .mapTo(linkedSetOf(), EmbeddingModelConfig::id)
        _cacheRows.update { current ->
            (modelIds intersect configuredIds).fold(current) { rows, modelId ->
                rows + (modelId to EmbeddingCacheRowReducer.refreshFailed(rows[modelId]))
            }
        }
    }

    @Synchronized
    private fun takePendingRefresh(completedJob: Job): List<EmbeddingModelConfig>? {
        if (cacheCountRefreshJob !== completedJob) return null
        cacheCountRefreshJob = null
        refreshingModelIds = emptySet()
        return pendingRefreshModels.also { pendingRefreshModels = null }
    }

    private fun pruneRemovedModels(modelIds: Set<String>) {
        _cacheRows.update { rows -> rows.filterKeys { it in modelIds } }
        scheduledCacheWorkIds.keys.retainAll(modelIds)
    }

    @Synchronized
    private fun observeCacheWork(modelIds: Set<String>) {
        if (cachePresentationSubscribers.isEmpty()) return
        if (cacheWorkObservationJob?.isActive == true && observedModelIds == modelIds) return
        cacheWorkObservationJob?.cancel()
        observedModelIds = modelIds
        if (modelIds.isEmpty()) {
            cacheWorkObservationJob = null
            return
        }
        cacheWorkObservationJob = scope.launch(Dispatchers.IO) {
            coroutineScope {
                modelIds.forEach { modelId ->
                    launch {
                        var previousActiveIds = emptySet<java.util.UUID>()
                        var lastWorker: java.util.UUID? = null
                        workManager.getWorkInfosForUniqueWorkFlow(
                            EmbeddingCacheWorker.workNameFor(modelId),
                        ).collect { infos ->
                            val active = currentCoroutineContext().isActive
                            var wasActive = false
                            var chainIdle = false
                            synchronized(this@RagManager) {
                                if (cachePresentationSubscribers.isEmpty() || !active ||
                                    settings.search.embeddingCatalog.value.models.none { it.id == modelId }) {
                                    return@collect
                                }
                                val unfinished = infos.filter { !it.state.isFinished }
                                val activeIds = unfinished.mapTo(linkedSetOf()) { it.id }
                                val running = unfinished.firstOrNull {
                                    it.state == androidx.work.WorkInfo.State.RUNNING
                                }
                                val workerChanged = running != null && lastWorker != null && lastWorker != running.id
                                if (running != null || unfinished.isEmpty()) lastWorker = running?.id
                                wasActive = _cacheRows.value[modelId]?.workActive == true
                                _cacheRows.update { rows ->
                                    rows + (modelId to EmbeddingCacheRowReducer.workChanged(
                                        rows[modelId], unfinished.isNotEmpty(), running?.cacheProgressOrNull(),
                                        workerChanged = workerChanged,
                                        retryWaiting = running == null && unfinished.any {
                                            it.state == androidx.work.WorkInfo.State.ENQUEUED && it.runAttemptCount > 0
                                        },
                                    ))
                                }
                                val scheduledId = scheduledCacheWorkIds[modelId]
                                val scheduledFinished = scheduledId != null && infos.any {
                                    it.id == scheduledId && it.state.isFinished
                                }
                                if (scheduledFinished) scheduledCacheWorkIds.remove(modelId, scheduledId)
                                if (wasActive || scheduledFinished || previousActiveIds.any { it !in activeIds }) {
                                    cacheCountsDirty = true
                                }
                                previousActiveIds = activeIds
                                chainIdle = unfinished.isEmpty()
                                // A predecessor finishing does not make its unfinished follower idle.
                                if (cacheCountsDirty && running == null) {
                                    requestCacheCountRefresh()
                                }
                            }
                            if (
                                wasActive && chainIdle &&
                                infos.none { it.state == androidx.work.WorkInfo.State.FAILED }
                            ) {
                                // A mutation that landed mid-run can leave the ledger dirty with
                                // no durable work left; this idle edge is the last chance to notice
                                // before the row goes quiet. A failed chain is left alone: the
                                // row's own retry affordance owns recovery there.
                                schedulePendingCacheModels()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun androidx.work.WorkInfo.cacheProgressOrNull(): EmbeddingCacheWorkSnapshot? {
        val data = progress
        return embeddingCacheWorkSnapshotOrNull(
            generationRevision = data.getLong(EmbeddingCacheWorker.KEY_GENERATION_REVISION, -1L),
            kind = data.getString(EmbeddingCacheWorker.KEY_GENERATION_KIND),
            processed = data.getInt(EmbeddingCacheWorker.KEY_PROCESSED, -1),
            total = data.getInt(EmbeddingCacheWorker.KEY_WORK_TOTAL, -1),
            remaining = data.getInt(EmbeddingCacheWorker.KEY_REMAINING, -1),
            progressPermille = data.getInt(EmbeddingCacheWorker.KEY_PROGRESS_PERMILLE, -1),
        )
    }

    private suspend fun emitUncachedReminder(modelId: String, ledgerState: String?) {
        val target = EmbeddingCacheLocks.forModel(modelId).withLock {
            settings.search.modelEdits.current().active?.takeIf {
                it.id == modelId && ledgerState != null && ledgerState != SemanticIndexLedgerEntity.STATE_CURRENT &&
                    !settings.application.getAutoCacheEnabled() && settings.application.getShowUncachedNotification()
            }
        }
        if (target != null) {
            emitSnackbar(SnackbarEvent(
                appContext.getString(R.string.not_cached), appContext.getString(R.string.cache_now),
            ) { cacheMessagesForModel(target) })
        }
    }

    // -- Embedding-model CRUD ---------------------------------------------------------------

    private val modelWrites = Mutex()

    /** Queue taps before dispatch. Neither cache scheduling nor waiting for a worker holds these locks. */
    private fun editModel(
        id: String,
        commit: suspend () -> EmbeddingChange?,
        afterCommit: suspend (EmbeddingChange) -> Unit = {},
    ) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!isActive) return@launch
            try {
                val change = modelWrites.withLock {
                    withContext(Dispatchers.IO + NonCancellable) {
                        EmbeddingCacheLocks.forModel(id).withLock { commit() }
                    }
                } ?: return@launch
                withContext(Dispatchers.IO) { afterCommit(change) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Persistence diagnostics may contain serialized connection data.
                DebugLog.e("RagManager", "Could not complete embedding model edit")
            }
        }
    }

    fun addEmbeddingModel(config: EmbeddingModelConfig) {
        editModel(config.id, commit = {
            settings.search.modelEdits.add(config)?.also { conversations.invalidateSemanticModel(config.id) }
        }) { change ->
            if (change.after.activeId == config.id) admitActiveModel(config.id)
            refreshModels()
        }
    }

    fun deleteEmbeddingModel(expected: EmbeddingModelConfig) {
        val id = expected.id
        val workName = EmbeddingCacheWorker.workNameFor(id)
        editModel(id, commit = {
            settings.search.modelEdits.remove(expected)?.also {
                conversations.deleteSemanticModel(id)
                workManager.cancelUniqueWork(workName)
                scheduledCacheWorkIds.remove(id)
            }
        }) { change ->
            val finished = withTimeoutOrNull(10_000) {
                workManager.getWorkInfosForUniqueWorkFlow(workName)
                    .first { infos -> infos.all { it.state.isFinished } }
            }
            if (finished != null) change.retireRemovedFile()
            EmbeddingCacheGate.forget(appContext, id)
            if (change.before.activeId == id) change.after.active?.let { admitActiveModel(it.id) }
            refreshModels()
        }
    }

    private suspend fun refreshModels() {
        val models = settings.search.modelEdits.current().models
        observeCacheWork(models.mapTo(linkedSetOf(), EmbeddingModelConfig::id))
        requestCacheCountRefresh(models = models)
    }

    fun updateEmbeddingModel(
        original: EmbeddingModelConfig,
        newName: String,
        batchSize: Int? = null,
        remoteApiKey: String? = null,
    ) {
        editModel(original.id, commit = {
            settings.search.modelEdits.update(original, newName, batchSize, remoteApiKey)
        })
    }

    fun setActiveEmbeddingModel(expected: EmbeddingModelConfig) {
        val id = expected.id
        editModel(id, commit = { settings.search.modelEdits.select(expected) }) {
            admitActiveModel(id)
        }
    }

    fun setAutoCacheEnabled(enabled: Boolean) {
        settings.application.autoCacheEnabled.set(enabled)
        if (!enabled) return
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            settings.search.modelEdits.current().active?.id?.let { activeId ->
                admitActiveModel(activeId, autoCacheOverride = true)
            }
        }
    }

    fun stopCache(expected: EmbeddingModelConfig) {
        val modelId = expected.id
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            if (settings.search.modelEdits.current().models.singleOrNull { it.id == modelId } != expected) return@launch
            try {
                EmbeddingCacheGate.stop(appContext, modelId, workManager)
                scheduledCacheWorkIds.remove(modelId)
                requestCacheCountRefresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DebugLog.e("RagManager", "Cannot stop embedding cache", error)
            }
        }
    }

    // -- Semantic ledger and durable cache work --------------------------------------------

    /**
     * Schedules the cache work for one model. No snackbar: the row's own CACHING state is the
     * feedback, and a message repeating it can only drift from what the row shows.
     */
    fun cacheMessagesForModel(expected: EmbeddingModelConfig, recache: Boolean = false) {
        val modelId = expected.id
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            val needsWork = EmbeddingCacheLocks.forModel(modelId).withLock {
                if (settings.search.modelEdits.current().models.singleOrNull { it.id == modelId } != expected) return@launch
                if (recache) conversations.invalidateSemanticModel(modelId)
                val state = conversations.getOrAdmitSemanticLedgerState(modelId)
                recache || state != SemanticIndexLedgerEntity.STATE_CURRENT
            }
            if (!needsWork) {
                EmbeddingCacheGate.forget(appContext, modelId)
                return@launch
            }
            if (!scheduleCacheWork(modelId, manual = true)) return@launch
            val models = settings.search.embeddingCatalog.value.models
            observeCacheWork(models.mapTo(linkedSetOf(), EmbeddingModelConfig::id))
            requestCacheCountRefresh(models = models)
        }
    }

    private suspend fun admitActiveModel(
        modelId: String,
        autoCacheOverride: Boolean? = null,
    ) {
        var reminderState: String? = null
        val shouldSchedule = EmbeddingCacheLocks.forModel(modelId).withLock {
            if (settings.search.modelEdits.current().active?.id != modelId) return@withLock false
            val state = conversations.getOrAdmitSemanticLedgerState(modelId)
            if (state == SemanticIndexLedgerEntity.STATE_CURRENT) return@withLock false
            if (autoCacheOverride ?: settings.application.getAutoCacheEnabled()) {
                true
            } else {
                reminderState = state
                false
            }
        }
        if (shouldSchedule) scheduleCacheWork(modelId)
        else reminderState?.let { emitUncachedReminder(modelId, it) }
    }

    /**
     * Wakes the durable cache worker for configured models whose ledger is dirty while no
     * unfinished work exists. Scheduling paths own the message-driven wake-ups; this funnel
     * covers the mutations that only dirty the ledger (deletions, eligibility edits, process
     * death mid-run) plus the app-launch leftover state.
     */
    private suspend fun schedulePendingCacheModels() {
        runCatching {
            if (!settings.application.getAutoCacheEnabled()) return
            val configured = settings.search.modelEdits.current().models
                .mapTo(linkedSetOf(), EmbeddingModelConfig::id)
            if (configured.isEmpty()) return
            val ledgers = conversations.getSemanticLedgers(configured.toList())
            configured.forEach { modelId ->
                val state = ledgers.firstOrNull { it.modelId == modelId }?.state ?: return@forEach
                if (state == SemanticIndexLedgerEntity.STATE_CURRENT) return@forEach
                val unfinished = workManager.getWorkInfosForUniqueWorkFlow(
                    EmbeddingCacheWorker.workNameFor(modelId),
                ).first().any { !it.state.isFinished }
                if (!unfinished) scheduleCacheWork(modelId)
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            DebugLog.e("RagManager", "Failed to reconcile pending cache scheduling", error)
        }
    }

    private suspend fun schedulePendingMetadata() {
        try {
            if (!conversations.ensureSemanticMetadataState().complete) {
                SemanticMetadataWorker.schedule(workManager)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.e("RagManager", "Failed to schedule semantic metadata bootstrap", error)
        }
    }

    private suspend fun scheduleCacheWork(modelId: String, manual: Boolean = false): Boolean {
        return runCatching {
            if (settings.search.modelEdits.current().models.none { it.id == modelId }) return false
            if (conversations.getSemanticLedgers(listOf(modelId)).none { it.modelId == modelId }) return false
            schedulePendingMetadata()
            if (settings.search.modelEdits.current().models.none { it.id == modelId }) return false
            val admitted = EmbeddingCacheGate.admit(appContext, modelId, manual) {
                EmbeddingCacheWorker.schedule(modelId, workManager) {
                    scheduledCacheWorkIds[modelId] = it
                }
            }
            if (!admitted) return false
            if (settings.search.modelEdits.current().models.none { it.id == modelId }) {
                scheduledCacheWorkIds.remove(modelId)
                return false
            }
            true
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            scheduledCacheWorkIds.remove(modelId)
            DebugLog.e("RagManager", "Failed to schedule semantic cache work for $modelId", error)
            false
        }
    }
    /**
     * Searchable message persistence already enqueues exact ledger work transactionally.
     * This callback only wakes the one durable consumer when Auto Cache is enabled.
     */
    fun indexMessageForRag(messageId: String, @Suppress("UNUSED_PARAMETER") text: String) {
        if (!isEmbeddingMessageIdEligible(messageId) || !settings.application.autoCacheEnabled.state.value) return
        activeEmbeddingModel.value?.id?.let { modelId ->
            scope.launch(Dispatchers.IO) {
                if (
                    settings.application.autoCacheEnabled.state.value &&
                    settings.search.embeddingCatalog.value.models.any { it.id == modelId }
                ) {
                    // Enqueueing is a wake-up, not a cache mutation, and must never wait behind
                    // remote/JNI embedding work.
                    scheduleCacheWork(modelId)
                }
            }
        }
    }

    internal fun resolveEmbeddingKeyForProviderExact(targetProvider: String): ProviderEndpoint? =
        settings.providers.connections.value.embeddingEndpoint(targetProvider)
}

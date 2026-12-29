package com.newoether.agora.viewmodel

import android.content.Context
import androidx.work.WorkManager
import com.newoether.agora.R
import com.newoether.agora.api.ProviderDefaults
import com.newoether.agora.data.EmbeddingCacheLocks
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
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
import kotlinx.coroutines.sync.withLock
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
        combine(settings.search.embeddingModels, settings.search.activeEmbeddingModelId, settings.providerBaseUrls) { models, id, urls ->
            val model = models.find { it.id == id } ?: return@combine null
            if (model.type == EmbeddingModelType.REMOTE && model.remoteBaseUrl.isBlank()) {
                model.copy(remoteBaseUrl = ProviderDefaults.openAiCompatibleBaseUrl(urls))
            } else model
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
            val activeId = settings.search.activeEmbeddingModelId.value
            if (settings.search.embeddingModels.value.any { it.id == activeId }) {
                admitActiveModel(activeId)
            }
        }
        // Semantic search needs an embedding model. Watch deletions after the on-disk load
        // barrier, so the empty default of the hot flow can never settle a stored selection.
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            settings.search.embeddingModels
                .map { it.isEmpty() }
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
                val models = settings.search.embeddingModels.value
                observeCacheWork(models.mapTo(linkedSetOf(), EmbeddingModelConfig::id))
                requestCacheCountRefresh(models = models, dataChanged = false, retryFailed = true)
            }
            repairDelayedCacheWork()
        }
    }

    private suspend fun repairDelayedCacheWork() {
        settings.search.embeddingModels.value.forEach { model ->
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
        models: List<EmbeddingModelConfig> = settings.search.embeddingModels.value,
        dataChanged: Boolean = true,
        retryFailed: Boolean = false,
    ) {
        if (cachePresentationSubscribers.isEmpty()) return
        val configuredIds = settings.search.embeddingModels.value.mapTo(linkedSetOf(), EmbeddingModelConfig::id)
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
        val configuredIds = settings.search.embeddingModels.value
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
        val stillConfigured = settings.search.embeddingModels.value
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
        val configuredIds = settings.search.embeddingModels.value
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
                                    settings.search.embeddingModels.value.none { it.id == modelId }) {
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
        val shouldNotify = EmbeddingCacheLocks.forModel(modelId).withLock {
            settings.search.embeddingModels.value.any { it.id == modelId } &&
                ledgerState != null && ledgerState != SemanticIndexLedgerEntity.STATE_CURRENT &&
                settings.search.activeEmbeddingModelId.value == modelId &&
                !settings.application.getAutoCacheEnabled() && settings.application.getShowUncachedNotification()
        }
        if (shouldNotify) {
            emitSnackbar(SnackbarEvent(
                appContext.getString(R.string.not_cached), appContext.getString(R.string.cache_now),
            ) { cacheMessagesForModel(modelId) })
        }
    }

    // -- Embedding-model CRUD ---------------------------------------------------------------

    fun addEmbeddingModel(config: EmbeddingModelConfig) {
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            val wasEmpty = settings.search.embeddingModels.value.isEmpty() &&
                com.newoether.agora.data.recommendedEmbedding(config.localFilePath) == null
            val models = settings.search.embeddingModels.value + config
            settings.search.saveEmbeddingModels(models)
            var added = false
            EmbeddingCacheLocks.forModel(config.id).withLock {
                if (settings.search.embeddingModels.value.any { it.id == config.id }) {
                    conversations.invalidateSemanticModel(config.id)
                    if (wasEmpty) settings.search.setActiveEmbeddingModelId(config.id)
                    added = true
                }
            }
            if (!added) return@launch
            if (wasEmpty) admitActiveModel(config.id)
            val currentModels = settings.search.embeddingModels.value
            observeCacheWork(currentModels.mapTo(linkedSetOf(), EmbeddingModelConfig::id))
            requestCacheCountRefresh(models = currentModels)
        }
    }

    fun deleteEmbeddingModel(id: String) {
        val workName = EmbeddingCacheWorker.workNameFor(id)
        workManager.cancelUniqueWork(workName)
        scope.launch(Dispatchers.IO) {
            withTimeoutOrNull(10_000) {
                workManager.getWorkInfosForUniqueWorkFlow(workName)
                    .first { infos -> infos.all { it.state.isFinished } }
            }
            var nextActiveModelId: String? = null
            val remainingModels = EmbeddingCacheLocks.forModel(id).withLock {
                val model = settings.search.embeddingModels.value.find { it.id == id }
                if (model?.type == EmbeddingModelType.LOCAL && model.localFilePath.isNotBlank()) {
                    java.io.File(model.localFilePath).delete()
                }
                conversations.deleteSemanticModel(id)
                val models = settings.search.embeddingModels.value.filter { it.id != id }
                settings.search.saveEmbeddingModels(models)
                if (settings.search.activeEmbeddingModelId.value == id && models.isNotEmpty()) {
                    nextActiveModelId = models.first().id
                    settings.search.setActiveEmbeddingModelId(models.first().id)
                }
                models
            }
            EmbeddingCacheGate.forget(appContext, id)
            nextActiveModelId?.let { admitActiveModel(it) }
            observeCacheWork(remainingModels.mapTo(linkedSetOf(), EmbeddingModelConfig::id))
            requestCacheCountRefresh(models = remainingModels)
        }
    }

    /**
     * Updates the user-editable fields of an embedding model. The model id, endpoint and
     * local file stay fixed because cached vectors belong to that exact model.
     */
    fun updateEmbeddingModel(id: String, newName: String, batchSize: Int? = null, remoteApiKey: String? = null) {
        scope.launch(Dispatchers.IO) {
            EmbeddingCacheLocks.forModel(id).withLock {
                val models = settings.search.embeddingModels.value.map {
                    if (it.id == id) {
                        it.copy(
                            name = newName,
                            batchSize = batchSize ?: it.batchSize,
                            remoteApiKey = remoteApiKey ?: it.remoteApiKey,
                        )
                    } else {
                        it
                    }
                }
                settings.search.saveEmbeddingModels(models)
            }
        }
    }

    fun setActiveEmbeddingModel(id: String) {
        if (id == settings.search.activeEmbeddingModelId.value) return
        scope.launch(Dispatchers.IO) {
            EmbeddingCacheLocks.forModel(id).withLock {
                if (settings.search.embeddingModels.value.none { it.id == id }) return@withLock
                settings.search.setActiveEmbeddingModelId(id)
            }
            admitActiveModel(id)
        }
    }

    fun setAutoCacheEnabled(enabled: Boolean) {
        settings.application.autoCacheEnabled.set(enabled)
        if (!enabled) return
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            val activeId = settings.search.activeEmbeddingModelId.value
            if (settings.search.embeddingModels.value.any { it.id == activeId }) {
                admitActiveModel(activeId, autoCacheOverride = true)
            }
        }
    }

    fun stopCache(modelId: String) {
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            if (settings.search.embeddingModels.value.none { it.id == modelId }) return@launch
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
    fun cacheMessagesForModel(modelId: String, recache: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            settings.awaitInitialLoad()
            val needsWork = EmbeddingCacheLocks.forModel(modelId).withLock {
                if (settings.search.embeddingModels.value.none { it.id == modelId }) return@withLock false
                if (recache) conversations.invalidateSemanticModel(modelId)
                val state = conversations.getOrAdmitSemanticLedgerState(modelId)
                recache || state != SemanticIndexLedgerEntity.STATE_CURRENT
            }
            if (!needsWork) {
                EmbeddingCacheGate.forget(appContext, modelId)
                return@launch
            }
            if (!scheduleCacheWork(modelId, manual = true)) return@launch
            val models = settings.search.embeddingModels.value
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
            if (settings.search.embeddingModels.value.none { it.id == modelId }) return@withLock false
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
            val configured = settings.search.embeddingModels.value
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
            if (settings.search.embeddingModels.value.none { it.id == modelId }) return false
            if (conversations.getSemanticLedgers(listOf(modelId)).none { it.modelId == modelId }) return false
            schedulePendingMetadata()
            if (settings.search.embeddingModels.value.none { it.id == modelId }) return false
            val admitted = EmbeddingCacheGate.admit(appContext, modelId, manual) {
                EmbeddingCacheWorker.schedule(modelId, workManager) {
                    if (settings.search.embeddingModels.value.any { model -> model.id == modelId }) {
                        scheduledCacheWorkIds[modelId] = it
                    }
                }
            }
            if (!admitted) return false
            if (settings.search.embeddingModels.value.none { it.id == modelId }) {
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
                    settings.search.embeddingModels.value.any { it.id == modelId }
                ) {
                    // Enqueueing is a wake-up, not a cache mutation, and must never wait behind
                    // remote/JNI embedding work.
                    scheduleCacheWork(modelId)
                }
            }
        }
    }

    // -- Embedding key / base-URL resolution ------------------------------------------------

    fun resolveEmbeddingApiKey(): String? {
        val keys = settings.credentials.value.keys
        for (entry in keys) {
            if (ProviderDefaults.isOpenAiCompatibleEmbedding(entry.provider)) return entry.key
        }
        return keys.firstOrNull()?.key
    }

    fun resolveEmbeddingBaseUrl(): String =
        ProviderDefaults.openAiCompatibleBaseUrl(settings.providerBaseUrls.value)

    data class EmbeddingKeyInfo(val provider: String, val key: String, val baseUrl: String)

    /** Exact match only -- for UI display in the embedding dialog. No fallback. */
    fun resolveEmbeddingKeyForProviderExact(targetProvider: String): EmbeddingKeyInfo? {
        val match = settings.credentials.value.keys.find {
            it.provider.equals(targetProvider, ignoreCase = true)
        } ?: return null
        val baseUrl = settings.providerBaseUrls.value[match.provider]
            ?: ProviderDefaults.embeddingBaseUrl(match.provider)
        return EmbeddingKeyInfo(match.provider, match.key, baseUrl)
    }
}

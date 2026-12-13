package com.newoether.agora.viewmodel

internal enum class EmbeddingCacheRowPhase {
    LOADING, CACHING, CACHE, RECACHE,
}
internal data class EmbeddingCacheWorkSnapshot(
    val generationRevision: Long,
    val kind: String,
    val processed: Int,
    val total: Int,
    val remaining: Int,
    val progressPermille: Int,
) {
    init {
        require(
            generationRevision >= 0L && kind.isNotBlank() && total > 0 &&
                processed in 0..total && remaining == total - processed &&
                progressPermille == ((processed.toLong() * 1000L) / total).toInt(),
        )
    }

    val fraction: Float get() = progressPermille / 1000f
}
internal fun embeddingCacheWorkSnapshotOrNull(
    generationRevision: Long,
    kind: String?,
    processed: Int,
    total: Int,
    remaining: Int,
    progressPermille: Int,
): EmbeddingCacheWorkSnapshot? = runCatching {
    EmbeddingCacheWorkSnapshot(
        generationRevision, kind.orEmpty(), processed, total, remaining, progressPermille,
    )
}.getOrNull()
internal data class EmbeddingCacheRowSnapshot(
    val progress: EmbeddingCacheWorkSnapshot? = null,
    val cached: Int? = null,
    val indexableTotal: Int? = null,
    val countLoading: Boolean = false,
    val workActive: Boolean = false,
    val countFailed: Boolean = false,
) {
    init {
        require((cached == null) == (indexableTotal == null))
        require(cached == null || indexableTotal != null && cached in 0..indexableTotal)
    }

    val phase: EmbeddingCacheRowPhase?
        get() = when {
            workActive -> EmbeddingCacheRowPhase.CACHING
            cached != null && indexableTotal != null ->
                if (cached < indexableTotal) EmbeddingCacheRowPhase.CACHE
                else EmbeddingCacheRowPhase.RECACHE
            countLoading -> EmbeddingCacheRowPhase.LOADING
            else -> null
        }

    /**
     * Cached messages to show while the worker runs, or null when no count snapshot exists.
     *
     * The aggregate snapshot is taken when the run starts and is not re-queried while it runs, so
     * the run's own embedded count advances the displayed number. Both work kinds publish that
     * count on one monotonic counter: reconciliation embeds vectors for a fresh model just like
     * exact work does, so its progress must move the number too.
     */
    val cachingCached: Int?
        get() {
            val known = cached ?: return null
            val total = indexableTotal ?: return null
            val embedded = progress?.processed ?: 0
            return (known + embedded).coerceAtMost(total)
        }

    /**
     * Fraction the CACHING indicator draws. It shares [cachingCached] and [indexableTotal] with the
     * numeric status, so the ring and the number can never describe different denominators.
     */
    val cachingFraction: Float?
        get() {
            val total = indexableTotal?.takeIf { it > 0 } ?: return null
            val shown = cachingCached ?: return null
            return (shown.toFloat() / total).coerceIn(0f, 1f)
        }
}
/**
 * A model whose counts have not been resolved yet is still loading them, so an absent snapshot
 * reads as [EmbeddingCacheRowPhase.LOADING] instead of leaving the row without any status. Only a
 * failed refresh drops the phase, because the page reports that failure separately.
 */
internal fun EmbeddingCacheRowSnapshot?.rowPhase(): EmbeddingCacheRowPhase? =
    this?.phase ?: EmbeddingCacheRowPhase.LOADING.takeUnless { this?.countFailed == true }

internal object EmbeddingCacheRowReducer {
    fun refreshRequested(previous: EmbeddingCacheRowSnapshot?) =
        (previous ?: EmbeddingCacheRowSnapshot()).copy(countLoading = true, countFailed = false)

    /**
     * [active] covers every unfinished work state, so an enqueued run already reads as CACHING.
     * While active, only a RUNNING worker publishes progress; keep the last published snapshot
     * across enqueue and retry-backoff gaps so the count never drops back to the baseline
     * mid-run just because the worker is not executing at this instant.
     */
    fun workChanged(
        previous: EmbeddingCacheRowSnapshot?,
        active: Boolean,
        progress: EmbeddingCacheWorkSnapshot? = null,
    ) = (previous ?: EmbeddingCacheRowSnapshot()).copy(
        workActive = active,
        progress = when {
            !active -> null
            progress != null -> progress
            else -> previous?.progress
        },
    )

    fun refreshed(previous: EmbeddingCacheRowSnapshot?, cached: Int, total: Int) =
        (previous ?: EmbeddingCacheRowSnapshot()).copy(
            cached = cached,
            indexableTotal = total,
            countLoading = false,
            countFailed = false,
        )

    fun refreshFailed(previous: EmbeddingCacheRowSnapshot?) =
        (previous ?: EmbeddingCacheRowSnapshot()).copy(countLoading = false, countFailed = true)
}

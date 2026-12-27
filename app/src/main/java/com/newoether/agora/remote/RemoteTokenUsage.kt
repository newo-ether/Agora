package com.newoether.agora.remote

import com.newoether.agora.model.TokenUsage
import kotlinx.serialization.Serializable

/** A native owner's per-message counters. Response contents and provider configuration are never input. */
@Serializable
internal data class RemoteTokenUsage(
    val totalTokenCount: Long = 0L,
    val inputTokenCount: Long? = null,
    val cachedInputTokenCount: Long? = null,
    val cacheWriteInputTokenCount: Long? = null,
    val uncachedInputTokenCount: Long? = null,
    val outputTokenCount: Long? = null,
    val reasoningTokenCount: Long? = null,
    val generationDurationMs: Long? = null,
) {
    private fun Long.counter(): Int? = takeIf { it in 0L..Int.MAX_VALUE }?.toInt()

    fun toUsage(): TokenUsage? = TokenUsage.fromPersisted(
        totalTokenCount.counter() ?: 0, inputTokenCount?.counter(), cachedInputTokenCount?.counter(),
        cacheWriteInputTokenCount?.counter(), uncachedInputTokenCount?.counter(),
        outputTokenCount?.counter(), reasoningTokenCount?.counter(), generationDurationMs,
    )
}

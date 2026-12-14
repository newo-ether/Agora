package com.newoether.agora.service

import android.content.Context
import androidx.work.WorkManager
import androidx.work.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serialize manual stops with every scheduler, including metadata bootstrap and automation. */
internal object EmbeddingCacheGate {
    private val lock = Mutex()

    // Local scheduling state stays on this device, separate from portable model settings.
    private fun preferences(context: Context) =
        context.getSharedPreferences("embedding_cache_stops", Context.MODE_PRIVATE)

    fun stopped(context: Context, modelId: String): Boolean =
        preferences(context).getBoolean(modelId, false)

    suspend fun admit(
        context: Context,
        modelId: String,
        manual: Boolean = false,
        schedule: suspend () -> Unit,
    ): Boolean = lock.withLock {
        if (stopped(context, modelId)) {
            if (!manual) return@withLock false
            check(preferences(context).edit().remove(modelId).commit())
        }
        schedule()
        true
    }

    suspend fun stop(context: Context, modelId: String, manager: WorkManager) = lock.withLock {
        check(preferences(context).edit().putBoolean(modelId, true).commit())
        manager.cancelUniqueWork(EmbeddingCacheWorker.workNameFor(modelId)).await()
    }

    suspend fun forget(context: Context, modelId: String) = lock.withLock {
        preferences(context).edit().remove(modelId).apply()
    }
}

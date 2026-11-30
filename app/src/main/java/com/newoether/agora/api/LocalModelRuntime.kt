package com.newoether.agora.api

import android.content.Context
import com.newoether.agora.data.DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES
import com.newoether.agora.data.normalizeLocalModelIdleRetentionMinutes
import com.newoether.agora.litert.LiteRtLmEngine
import com.newoether.agora.util.DebugLog
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal sealed interface LocalModelIdentity {
    val canonicalPath: String

    data class Chat(
        override val canonicalPath: String,
        val nCtx: Int = 2048,
        val nThreads: Int = 4,
        val kvCacheType: String = "f16",
    ) : LocalModelIdentity

    data class Embedding(
        override val canonicalPath: String,
    ) : LocalModelIdentity
}

/** Fair process-wide admission gate for local model operations. */
internal class LocalModelTaskQueue(
    private val onTaskArrived: () -> Unit = {},
    private val onQueueIdle: () -> Unit = {},
) {
    private val permit = Semaphore(1)
    private val stateLock = Any()
    private var submittedTasks = 0

    suspend fun <T> run(block: suspend () -> T): T {
        synchronized(stateLock) {
            submittedTasks++
            onTaskArrived()
        }
        try {
            return permit.withPermit { block() }
        } finally {
            synchronized(stateLock) {
                submittedTasks--
                if (submittedTasks == 0) onQueueIdle()
            }
        }
    }

    fun signalIdleIfEmpty(): Boolean = synchronized(stateLock) {
        if (submittedTasks != 0) return@synchronized false
        onQueueIdle()
        true
    }

    suspend fun runIfIdle(block: () -> Unit): Boolean = permit.withPermit {
        synchronized(stateLock) {
            if (submittedTasks != 0) return@synchronized false
            block()
            true
        }
    }
}

/**
 * Process-wide owner of resident on-device model lifecycle, FIFO task scheduling,
 * and idle memory reclamation.
 */
internal object LocalModelRuntime {
    private const val TAG = "LocalModelRuntime"
    private const val MILLIS_PER_MINUTE = 60_000L

    private val lifecycleLock = Any()
    private val tasks = LocalModelTaskQueue(
        onTaskArrived = ::cancelIdleDeadline,
        onQueueIdle = ::startIdleDeadline,
    )

    private var idleScope: CoroutineScope? = null
    private var idleBindingJob: Job? = null
    private var idleDeadlineJob: Job? = null
    private var idleEpoch = 0L
    private var idleRetentionMinutes = DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES

    @Volatile
    private var nativeBackendDirectory: String? = null

    val isInitialized: Boolean
        get() = nativeBackendDirectory != null

    internal fun initialize(nativeLibraryDir: String, context: Context? = null) {
        require(nativeLibraryDir.isNotBlank()) { "Native library directory must not be blank" }
        synchronized(lifecycleLock) {
            nativeBackendDirectory = canonicalize(nativeLibraryDir)
            DebugLog.d(TAG, "Local model runtime initialized")
        }
    }

    suspend fun runChat(
        modelPath: String,
        nCtx: Int = 2048,
        nThreads: Int = 4,
        kvCacheType: String = "f16",
        block: suspend (LlamaChatEngine) -> Unit,
    ): Boolean = tasks.run {
        val dummy = LlamaChatEngine(modelPath, nCtx, nThreads, kvCacheType)
        block(dummy)
        true
    }

    suspend fun <T> runEmbedding(
        modelPath: String,
        block: () -> T,
    ): T? = tasks.run {
        block()
    }

    fun cancelActiveChat() {
        LiteRtLmEngine.close()
    }

    /**
     * Exact token count from the resident chat model, or null when using heuristic estimation.
     */
    fun exactTokenCountOrNull(text: String): Int? = null

    fun bindIdleRetention(
        retentionMinutes: StateFlow<Int>,
        scope: CoroutineScope,
    ) {
        synchronized(lifecycleLock) {
            if (idleBindingJob != null) return
            idleScope = scope
            idleBindingJob = scope.launch {
                retentionMinutes.collect(::updateIdleRetention)
            }
        }
    }

    private fun updateIdleRetention(minutes: Int) {
        synchronized(lifecycleLock) {
            idleRetentionMinutes = normalizeLocalModelIdleRetentionMinutes(minutes)
            invalidateIdleDeadlineLocked()
        }
        tasks.signalIdleIfEmpty()
    }

    private fun cancelIdleDeadline() {
        synchronized(lifecycleLock) {
            invalidateIdleDeadlineLocked()
        }
    }

    private fun startIdleDeadline() {
        synchronized(lifecycleLock) {
            val scope = idleScope ?: return
            invalidateIdleDeadlineLocked()
            val epoch = idleEpoch
            val delayMillis = idleRetentionMinutes * MILLIS_PER_MINUTE
            idleDeadlineJob = scope.launch {
                if (delayMillis > 0) delay(delayMillis)
                tasks.runIfIdle {
                    synchronized(lifecycleLock) {
                        if (epoch != idleEpoch) return@runIfIdle
                        idleDeadlineJob = null
                        unloadResident()
                    }
                }
            }
        }
    }

    private fun invalidateIdleDeadlineLocked() {
        idleEpoch++
        idleDeadlineJob?.cancel()
        idleDeadlineJob = null
    }

    private fun unloadResident() {
        LiteRtLmEngine.close()
        DebugLog.d(TAG, "Unloaded resident local models on idle timeout")
    }

    private fun canonicalize(path: String): String {
        val file = File(path)
        return runCatching(file::getCanonicalPath).getOrElse { file.absolutePath }
    }
}

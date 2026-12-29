package com.newoether.agora.api

import com.newoether.agora.data.DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES
import com.newoether.agora.data.normalizeLocalModelIdleRetentionMinutes
import com.newoether.agora.util.DebugLog
import com.newoether.agora.viewmodel.GenerationCancelHandle
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal sealed interface LocalModelIdentity {
    val canonicalPath: String

    data class Chat(
        override val canonicalPath: String,
        val nCtx: Int,
        val nThreads: Int,
        val kvCacheType: String,
    ) : LocalModelIdentity

    data class Embedding(
        override val canonicalPath: String,
    ) : LocalModelIdentity
}

/** Fair process-wide admission gate for every embedded llama.cpp operation. */
internal class LocalModelTaskQueue(
    private val onTaskArrived: () -> Unit = {},
    private val onQueueIdle: () -> Unit = {},
) {
    private val permit = Semaphore(1)
    private val stateLock = Any()
    private var submittedTasks = 0

    suspend fun <T> run(block: suspend () -> T): T {
        currentCoroutineContext().ensureActive()
        synchronized(stateLock) {
            submittedTasks++
            onTaskArrived()
        }
        try {
            return permit.withPermit {
                // Semaphore's uncontended fast path does not suspend.
                currentCoroutineContext().ensureActive()
                block()
            }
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
        val context = currentCoroutineContext()
        synchronized(stateLock) {
            context.ensureActive()
            if (submittedTasks != 0) return@synchronized false
            block()
            true
        }
    }
}

/**
 * A stop may already have detached the stream handle when its owner unregisters it. Drain an
 * in-flight JNI cancellation before handing the resident engine to the next FIFO task.
 */
internal class LocalChatCancellation(cancelNative: () -> Unit) : GenerationCancelHandle {
    private var action: (() -> Unit)? = cancelNative

    @Synchronized
    override fun cancel() {
        action?.invoke()
    }

    @Synchronized
    fun retire() {
        action = null
    }
}

/** A failing loader can already own a native handle, including when wrapping the result
 * runs out of memory. Close it before the FIFO permit is returned for another attempt. */
internal inline fun <T : Any> loadLocalResident(disposeFailed: () -> Unit, load: () -> T?): T? {
    var result: T? = null
    try {
        result = load()
        return result
    } finally {
        if (result == null) disposeFailed()
    }
}

/**
 * Canonical owner of the one llama.cpp model/context that may be resident in this process.
 *
 * A complete Chat request or Embedding batch holds [tasks] until its native work and cleanup have
 * finished. Kotlin's coroutine Semaphore is FIFO, so remote work stays parallel while every local
 * waiter observes one strict order. Resident identity changes always close the old native owner
 * before attempting the new load; a failed replacement therefore leaves no model resident.
 */
internal object LocalModelRuntime {
    private const val TAG = "LocalModelRuntime"
    private const val MILLIS_PER_MINUTE = 60_000L

    private sealed interface Resident {
        val identity: LocalModelIdentity

        data class Chat(
            override val identity: LocalModelIdentity.Chat,
            val engine: LlamaChatEngine,
        ) : Resident

        data class Embedding(
            override val identity: LocalModelIdentity.Embedding,
        ) : Resident
    }

    private val lifecycleLock = Any()
    private val tasks = LocalModelTaskQueue(
        onTaskArrived = ::cancelIdleDeadline,
        onQueueIdle = ::startIdleDeadline,
    )
    // Volatile because token counting reads the resident model from arbitrary threads, outside the
    // task queue that loads and unloads it.
    @Volatile
    private var resident: Resident? = null
    private var idleScope: CoroutineScope? = null
    private var idleBindingJob: Job? = null
    private var idleDeadlineJob: Job? = null
    private var idleEpoch = 0L
    private var idleRetentionMinutes = DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES

    @Volatile
    private var nativeBackendDirectory: String? = null

    @Volatile
    private var activeChat: LocalChatCancellation? = null

    internal fun initialize(nativeLibraryDir: String) {
        require(nativeLibraryDir.isNotBlank()) { "Native library directory must not be blank" }
        val canonicalDirectory = canonicalize(nativeLibraryDir)
        synchronized(lifecycleLock) {
            val currentDirectory = nativeBackendDirectory
            if (currentDirectory != null) {
                check(currentDirectory == canonicalDirectory) {
                    "Local llama backends already initialized from a different directory"
                }
                return
            }
            if (!LlamaEngine.initializeBackends(canonicalDirectory)) {
                DebugLog.e(TAG, "Unable to initialize the Local llama CPU backend")
                return
            }
            nativeBackendDirectory = canonicalDirectory
        }
    }

    suspend fun runChat(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        kvCacheType: String,
        block: suspend (LlamaChatEngine, GenerationCancelHandle) -> Unit,
    ): Boolean = tasks.run {
        if (nativeBackendDirectory == null) return@run false
        val identity = LocalModelIdentity.Chat(canonicalize(modelPath), nCtx, nThreads, kvCacheType)
        val current = resident
        val engine = if (current is Resident.Chat && current.identity == identity) {
            current.engine
        } else {
            unloadResident()
            val loaded = LlamaChatEngine(identity.canonicalPath, identity.nCtx, identity.nThreads, identity.kvCacheType)
            resident = loadLocalResident(loaded::close) {
                if (loaded.load()) Resident.Chat(identity, loaded) else null
            } ?: return@run false
            loaded
        }

        // Never clear a Stop delivered between stream registration and asynchronous JNI entry.
        engine.beginTurn()
        val cancellation = LocalChatCancellation(engine::cancel)
        activeChat = cancellation
        try {
            currentCoroutineContext().ensureActive()
            block(engine, cancellation)
            true
        } finally {
            activeChat = null
            cancellation.retire()
        }
    }

    suspend fun <T> runEmbedding(
        modelPath: String,
        block: () -> T,
    ): T? = tasks.run {
        if (nativeBackendDirectory == null) return@run null
        val identity = LocalModelIdentity.Embedding(canonicalize(modelPath))
        if (resident?.identity != identity) {
            unloadResident()
            resident = loadLocalResident(LlamaEngine::unloadResident) {
                if (LlamaEngine.loadResident(identity.canonicalPath)) Resident.Embedding(identity) else null
            } ?: return@run null
        }
        currentCoroutineContext().ensureActive()
        block()
    }

    fun cancelActiveChat() {
        activeChat?.cancel()
    }

    /**
     * Exact token count from the resident chat model, or null when no chat model is loaded.
     *
     * Used by the context estimate, which must stay synchronous, so this neither loads a model nor
     * waits for the task queue. A model that is being freed reports null through the engine's own
     * lock, and the caller falls back to its offline counter.
     */
    fun exactTokenCountOrNull(text: String): Int? =
        (resident as? Resident.Chat)?.engine?.countTokensOrNull(text)

    fun bindIdleRetention(
        retentionMinutes: StateFlow<Int>,
        scope: CoroutineScope,
    ) {
        val binding = synchronized(lifecycleLock) {
            if (idleBindingJob != null) return
            idleScope = scope
            scope.launch(start = CoroutineStart.LAZY) {
                retentionMinutes.collect(::updateIdleRetention)
            }.also { idleBindingJob = it }
        }
        // The first StateFlow emission can be inline. Never enter the queue with lifecycleLock held.
        binding.start()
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
        val description = when (val current = resident ?: return) {
            is Resident.Chat -> {
                current.engine.close()
                "Chat"
            }
            is Resident.Embedding -> {
                LlamaEngine.unloadResident()
                "Embedding"
            }
        }
        resident = null
        DebugLog.d(TAG, "Unloaded resident $description")
    }

    private fun canonicalize(path: String): String {
        val file = File(path)
        return runCatching(file::getCanonicalPath).getOrElse { file.absolutePath }
    }
}

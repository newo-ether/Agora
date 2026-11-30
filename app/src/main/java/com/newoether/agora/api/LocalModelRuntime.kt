package com.newoether.agora.api

import android.content.Context
import com.newoether.agora.data.DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES
import com.newoether.agora.data.normalizeLocalModelIdleRetentionMinutes
import com.newoether.agora.util.DebugLog
import java.io.File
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

    val isInitialized: Boolean
        get() = nativeBackendDirectory != null

    @Volatile
    private var activeChatEngine: LlamaChatEngine? = null

    private fun ensureBackendDirectory(context: Context, nativeLibraryDir: String): String {
        val nativeDir = File(nativeLibraryDir)
        val hasCpuBackend = nativeDir.exists() && nativeDir.listFiles { _, name ->
            name.startsWith("libggml-cpu-") && name.endsWith(".so")
        }?.isNotEmpty() == true

        if (hasCpuBackend) {
            return nativeLibraryDir
        }

        // On Android 15/16 with uncompressed JNI packaging (extractNativeLibs=false),
        // Package Manager does not extract .so files into nativeLibraryDir.
        // Extract the ggml CPU backends from the APK into codeCacheDir/llama_backends.
        val targetDir = File(context.codeCacheDir, "llama_backends")
        val apkFile = File(context.applicationInfo.sourceDir)
        val apkLastModified = apkFile.lastModified()
        val stampFile = File(targetDir, ".apk_timestamp")

        val targetHasBackends = targetDir.exists() && targetDir.listFiles { _, name ->
            name.startsWith("libggml-cpu-") && name.endsWith(".so")
        }?.isNotEmpty() == true

        if (targetHasBackends && stampFile.exists() && stampFile.readText().trim() == apkLastModified.toString()) {
            return targetDir.absolutePath
        }

        targetDir.mkdirs()
        try {
            java.util.zip.ZipFile(apkFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.name.startsWith("lib/arm64-v8a/libggml") && entry.name.endsWith(".so")) {
                        val outFile = File(targetDir, File(entry.name).name)
                        zip.getInputStream(entry).use { input ->
                            outFile.outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                        outFile.setReadable(true, false)
                        outFile.setExecutable(true, false)
                    }
                }
            }
            stampFile.writeText(apkLastModified.toString())
            DebugLog.d(TAG, "Extracted ggml CPU backends to ${targetDir.absolutePath}")
        } catch (e: Exception) {
            DebugLog.e(TAG, "Failed to extract ggml backends from APK: ${e.message}", e)
        }

        val finalCheck = targetDir.exists() && targetDir.listFiles { _, name ->
            name.startsWith("libggml-cpu-") && name.endsWith(".so")
        }?.isNotEmpty() == true

        return if (finalCheck) targetDir.absolutePath else nativeLibraryDir
    }

    internal fun initialize(nativeLibraryDir: String, context: Context? = null) {
        require(nativeLibraryDir.isNotBlank()) { "Native library directory must not be blank" }
        val resolvedDir = if (context != null) ensureBackendDirectory(context, nativeLibraryDir) else nativeLibraryDir
        val canonicalDirectory = canonicalize(resolvedDir)
        synchronized(lifecycleLock) {
            val currentDirectory = nativeBackendDirectory
            if (currentDirectory != null) {
                check(currentDirectory == canonicalDirectory) {
                    "Local llama backends already initialized from a different directory"
                }
                return@synchronized
            }
            if (!LlamaEngine.initializeBackends(canonicalDirectory)) {
                DebugLog.e(TAG, "Unable to initialize the Local llama CPU backend from $canonicalDirectory")
                return@synchronized
            }
            nativeBackendDirectory = canonicalDirectory
            DebugLog.d(TAG, "Successfully initialized Local llama CPU backend from $canonicalDirectory")
        }
    }

    suspend fun runChat(
        modelPath: String,
        nCtx: Int,
        nThreads: Int,
        kvCacheType: String,
        block: suspend (LlamaChatEngine) -> Unit,
    ): Boolean = tasks.run {
        if (nativeBackendDirectory == null) return@run false
        val identity = LocalModelIdentity.Chat(canonicalize(modelPath), nCtx, nThreads, kvCacheType)
        val current = resident
        val engine = if (current is Resident.Chat && current.identity == identity) {
            current.engine
        } else {
            unloadResident()
            val loaded = LlamaChatEngine(identity.canonicalPath, identity.nCtx, identity.nThreads, identity.kvCacheType)
            if (!loaded.load()) {
                loaded.close()
                return@run false
            }
            resident = Resident.Chat(identity, loaded)
            loaded
        }

        activeChatEngine = engine
        try {
            block(engine)
            true
        } finally {
            activeChatEngine = null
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
            if (!LlamaEngine.loadResident(identity.canonicalPath)) return@run null
            resident = Resident.Embedding(identity)
        }
        block()
    }

    fun cancelActiveChat() {
        activeChatEngine?.cancel()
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

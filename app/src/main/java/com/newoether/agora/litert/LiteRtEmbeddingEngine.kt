package com.newoether.agora.litert

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.util.DebugLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Sovereign on-device text embedding runtime backed by Google AI Edge LiteRT-LM.
 *
 * Provides accelerated vector generation (Tensor NPU, GPU, CPU) for:
 * - Document RAG indexing and search
 * - Conversation message semantic indexing and query retrieval
 */
object LiteRtEmbeddingEngine {
    private const val TAG = "LiteRtEmbeddingEngine"

    private val mutex = Mutex()
    private var residentPath: String? = null
    private var engine: EmbeddingEngine? = null

    var activeBackendName: String? = null
        private set

    val isReady: Boolean
        get() = engine?.isInitialized() == true

    fun isModelReady(modelPath: String): Boolean =
        modelPath.isNotBlank() && File(modelPath).exists() && File(modelPath).length() > 0

    /**
     * Computes a normalized vector for a single string using LiteRT-LM.
     */
    suspend fun computeEmbedding(
        text: String,
        modelPath: String,
        preferredBackend: String = EmbeddingModelConfig.BACKEND_AUTO,
    ): FloatArray? {
        val results = computeEmbeddings(listOf(text), modelPath, preferredBackend)
        return results.firstOrNull()
    }

    /**
     * Computes normalized vectors for a batch of strings using LiteRT-LM.
     */
    suspend fun computeEmbeddings(
        texts: List<String>,
        modelPath: String,
        preferredBackend: String = EmbeddingModelConfig.BACKEND_AUTO,
    ): List<FloatArray?> =
        withContext(Dispatchers.Default) {
            if (texts.isEmpty()) return@withContext emptyList()
            if (modelPath.isBlank() || !File(modelPath).exists()) {
                DebugLog.e(TAG, "Embedding model file not found: $modelPath")
                return@withContext List(texts.size) { null }
            }

            mutex.withLock {
                val activeEngine = getOrLoadEngine(modelPath, preferredBackend)
                if (activeEngine == null) {
                    DebugLog.e(TAG, "Failed to initialize LiteRT embedding engine for $modelPath")
                    return@withContext List(texts.size) { null }
                }

                try {
                    val batchInput = texts.map { text ->
                        listOf(InputData.Text(text))
                    }
                    val options = EmbeddingOptions(normalize = true)
                    val responses = activeEngine.computeEmbeddingBatch(batchInput, options)
                    responses.map { it.embedding }
                } catch (t: Throwable) {
                    DebugLog.e(TAG, "Embedding batch inference failed: ${t.message}", t)
                    // Fall back to item-by-item computation if batch fails
                    texts.map { text ->
                        try {
                            val single = activeEngine.computeEmbedding(
                                listOf(InputData.Text(text)),
                                EmbeddingOptions(normalize = true),
                            )
                            single.embedding
                        } catch (itemError: Throwable) {
                            DebugLog.w(TAG, "Single embedding failed for text: ${itemError.message}")
                            null
                        }
                    }
                }
            }
        }

    private fun getOrLoadEngine(
        modelPath: String,
        preferredBackend: String = EmbeddingModelConfig.BACKEND_AUTO,
    ): EmbeddingEngine? {
        val canonical = File(modelPath).canonicalPath
        if (engine != null && residentPath == canonical && engine?.isInitialized() == true) {
            return engine
        }

        close()

        val backends: List<Pair<String, Backend>> = when (preferredBackend.uppercase()) {
            "TENSOR NPU", "NPU" -> listOf("Google Tensor NPU" to Backend.GOOGLE_TENSOR(), "CPU" to Backend.CPU())
            "GPU" -> listOf("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
            "CPU" -> listOf("CPU" to Backend.CPU())
            else -> listOf(
                "Google Tensor NPU" to Backend.GOOGLE_TENSOR(),
                "GPU" to Backend.GPU(),
                "CPU" to Backend.CPU(),
            )
        }

        for ((name, backend) in backends) {
            try {
                DebugLog.d(TAG, "Attempting to load LiteRT EmbeddingEngine on $name ($backend)...")
                val config = EmbeddingEngineConfig(
                    modelPath = canonical,
                    backend = backend,
                )
                val newEngine = EmbeddingEngine(config)
                newEngine.initialize()
                engine = newEngine
                residentPath = canonical
                activeBackendName = name
                DebugLog.d(TAG, "Successfully initialized LiteRT EmbeddingEngine on $name")
                return newEngine
            } catch (t: Throwable) {
                DebugLog.w(TAG, "Failed initializing EmbeddingEngine on $name: ${t.message}")
            }
        }
        activeBackendName = null
        return null
    }

    fun close() {
        try {
            engine?.close()
        } catch (_: Throwable) {
        } finally {
            engine = null
            residentPath = null
            activeBackendName = null
        }
    }
}

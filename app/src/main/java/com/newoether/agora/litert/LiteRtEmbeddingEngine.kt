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

    private val LITERTLM_MAGIC = byteArrayOf(
        'L'.code.toByte(), 'I'.code.toByte(), 'T'.code.toByte(), 'E'.code.toByte(),
        'R'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte(), 'M'.code.toByte()
    )

    private const val HEADER_TEMPLATE_B64 =
        "TElURVJUTE0BAAAABQAAAAAAAAAAAAAA2AEAAAAAAAAQAAAAAAAAAAgADAAIAAQACAAAAAgAAACEAAAAmv7//wQAAAABAAAAEAAAAAwAHAAYABAACAAHAAwAAAAAAAAD8GADAAAAAAAAQAAAAAAAAAQAAAABAAAABAAAAE7///8MAAAAAAAACSQAAADq/v//BAAAABAAAAB0Zl9saXRlX2VtYmVkZGVyAAAAAAoAAABtb2RlbF90eXBlAAAa////BAAAAAMAAADIAAAAbAAAAAQAAACm////DAAAAAAAAAk0AAAAQv///wQAAAAgAAAAMjAyNi0wNS0xMVQxNToxNjo0OC42MzQ2MTUrMDA6MDAAAAAAEgAAAGNyZWF0aW9uX3RpbWVzdGFtcAAAAAAKABAADAALAAQACgAAAAwAAAAAAAAJOAAAAKb///8EAAAAJAAAADlmNTYzNWMyLTY0NDMtNDIzMy04YjYzLWViZjBlOTQzZmY4YgAAAAAEAAAAdXVpZAAACgASAAwACwAEAAoAAAAUAAAAAAAACTAAAAAAAAYACAAEAAYAAAAEAAAAFgAAAEFJLUVkZ2UtUXVhbnRpemVyIHRlYW0AAAcAAABBdXRob3JzAA=="

    fun isModelReady(modelPath: String): Boolean {
        if (modelPath.isBlank()) return false
        val file = File(modelPath)
        if (!file.exists() || file.length() < 16L) return false
        return runCatching {
            file.inputStream().use { stream ->
                val header = ByteArray(8)
                val read = stream.read(header)
                if (read < 8) return false
                header.contentEquals(LITERTLM_MAGIC) || (
                    header[4] == 'T'.code.toByte() && header[5] == 'F'.code.toByte() &&
                    header[6] == 'L'.code.toByte() && header[7] == '3'.code.toByte()
                )
            }
        }.getOrDefault(false)
    }

    /**
     * Ensures that the model file has the LiteRT-LM container structure (magic bytes 'LITERTLM').
     * If given a raw TensorFlow Lite flatbuffer ('TFL3'), dynamically packages it with the
     * required 'tf_lite_embedder' section header so LiteRT-LM can load it directly.
     */
    fun ensureLiteRtLmContainer(modelPath: String): String {
        val file = File(modelPath)
        if (!file.exists() || file.length() < 8L) return modelPath

        val isLiteRtLm = runCatching {
            file.inputStream().use { stream ->
                val magic = ByteArray(8)
                val read = stream.read(magic)
                read == 8 && magic.contentEquals(LITERTLM_MAGIC)
            }
        }.getOrDefault(false)
        if (isLiteRtLm) return file.canonicalPath

        val isTflite = runCatching {
            file.inputStream().use { stream ->
                val header = ByteArray(8)
                val read = stream.read(header)
                read == 8 && header[4] == 'T'.code.toByte() && header[5] == 'F'.code.toByte() &&
                    header[6] == 'L'.code.toByte() && header[7] == '3'.code.toByte()
            }
        }.getOrDefault(false)
        if (!isTflite) return file.canonicalPath

        val targetFile = File("${file.canonicalPath}.litertlm")
        val expectedLength = 16384L + file.length()
        if (targetFile.exists() && targetFile.length() == expectedLength) {
            return targetFile.canonicalPath
        }

        android.util.Log.i(TAG, "Packaging raw TFLite into LiteRT-LM container: ${targetFile.name}")
        val rawHeader = android.util.Base64.decode(HEADER_TEMPLATE_B64, android.util.Base64.DEFAULT)
        val header16k = ByteArray(16384)
        System.arraycopy(rawHeader, 0, header16k, 0, rawHeader.size)
        for (i in 0..7) {
            header16k[96 + i] = ((expectedLength shr (i * 8)) and 0xFF).toByte()
        }

        val tempFile = File("${targetFile.canonicalPath}.tmp")
        try {
            tempFile.outputStream().use { out ->
                out.write(header16k)
                file.inputStream().use { input ->
                    input.copyTo(out)
                }
            }
            if (tempFile.renameTo(targetFile)) {
                android.util.Log.i(TAG, "Created LiteRT-LM container: ${targetFile.canonicalPath} (${targetFile.length()} bytes)")
                return targetFile.canonicalPath
            }
        } catch (t: Throwable) {
            android.util.Log.e(TAG, "Failed creating LiteRT-LM container: ${t.message}", t)
            tempFile.delete()
        }
        return file.canonicalPath
    }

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
            if (!isModelReady(modelPath)) {
                android.util.Log.e(TAG, "Embedding model file not found or invalid format: $modelPath")
                return@withContext List(texts.size) { null }
            }

            mutex.withLock {
                var activeEngine = getOrLoadEngine(modelPath, preferredBackend)
                if (activeEngine == null) {
                    android.util.Log.e(TAG, "Failed to initialize LiteRT embedding engine for $modelPath")
                    return@withContext List(texts.size) { null }
                }

                var results = runInference(activeEngine, texts)
                if (results.all { it != null && it.isNotEmpty() && it.all { f -> f.isFinite() } }) {
                    return@withContext results
                }

                // If inference on NPU/GPU failed or returned nulls, fall back to CPU
                if (activeBackendName != "CPU") {
                    android.util.Log.w(TAG, "Inference on $activeBackendName failed or returned nulls, falling back to CPU")
                    val cpuEngine = getOrLoadEngine(modelPath, "CPU")
                    if (cpuEngine != null) {
                        results = runInference(cpuEngine, texts)
                    }
                }
                results
            }
        }

    private fun runInference(
        activeEngine: EmbeddingEngine,
        texts: List<String>,
    ): List<FloatArray?> {
        try {
            val batchInput = texts.map { text ->
                listOf(InputData.Text(text))
            }
            val options = EmbeddingOptions(normalize = true)
            val responses = activeEngine.computeEmbeddingBatch(batchInput, options)
            val embeddings = responses.map { it.embedding }
            if (embeddings.size == texts.size && embeddings.all { it != null && it.isNotEmpty() }) {
                return embeddings
            }
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "Embedding batch inference failed: ${t.message}, trying single", t)
        }
        // Fall back to item-by-item computation if batch fails or returns empty
        return texts.map { text ->
            try {
                val single = activeEngine.computeEmbedding(
                    listOf(InputData.Text(text)),
                    EmbeddingOptions(normalize = true),
                )
                single.embedding
            } catch (itemError: Throwable) {
                android.util.Log.w(TAG, "Single embedding failed for text: ${itemError.message}")
                null
            }
        }
    }

    private fun getOrLoadEngine(
        modelPath: String,
        preferredBackend: String = EmbeddingModelConfig.BACKEND_AUTO,
    ): EmbeddingEngine? {
        val canonical = ensureLiteRtLmContainer(modelPath)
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
                android.util.Log.i(TAG, "Successfully initialized LiteRT EmbeddingEngine on $name")
                return newEngine
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "Failed initializing EmbeddingEngine on $name: ${t.message}")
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

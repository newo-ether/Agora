package com.newoether.agora.litert

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.util.DebugLog
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream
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

    const val CONTAINER_PREFIX_SIZE = 4734976L
    private const val CONTAINER_PREFIX_ASSET = "tokenizers/litert_embedding_container_prefix.bin.gz"

    private val mutex = Mutex()
    private var residentPath: String? = null
    private var engine: EmbeddingEngine? = null
    private var appContext: Context? = null

    var activeBackendName: String? = null
        private set

    val isReady: Boolean
        get() = engine?.isInitialized() == true

    private val LITERTLM_MAGIC = byteArrayOf(
        'L'.code.toByte(), 'I'.code.toByte(), 'T'.code.toByte(), 'E'.code.toByte(),
        'R'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte(), 'M'.code.toByte()
    )

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    fun isValidModelFile(file: File): Boolean {
        if (!file.exists() || file.length() < 16L) return false
        return runCatching {
            file.inputStream().use { stream ->
                val header = ByteArray(8)
                val read = stream.read(header)
                if (read < 8) return false
                header.contentEquals(LITERTLM_MAGIC) || (
                    header[4] == 'T'.code.toByte() && header[5] == 'F'.code.toByte() &&
                    header[6] == 'L'.code.toByte() && header[7] == '3'.code.toByte()
                ) || (
                    header[0] == 'T'.code.toByte() && header[1] == 'F'.code.toByte() &&
                    header[2] == 'L'.code.toByte() && header[3] == '3'.code.toByte()
                )
            }
        }.getOrDefault(false)
    }

    /**
     * Resolves the actual File on disk for a given model path with multi-stage fallback:
     * 1. Exact path
     * 2. Path with .litertlm suffix
     * 3. Path stripped of .litertlm suffix
     * 4. Any embedding_* file in app filesDir
     * 5. Download folder fallback (/sdcard/Download/embeddinggemma-*.tflite)
     */
    fun resolveModelFile(modelPath: String, context: Context? = null): File? {
        if (modelPath.isNotBlank()) {
            val primary = File(modelPath)
            if (isValidModelFile(primary)) return primary

            val litertlm = File("${modelPath}.litertlm")
            if (isValidModelFile(litertlm)) return litertlm

            val stripped = File(modelPath.removeSuffix(".litertlm"))
            if (isValidModelFile(stripped)) return stripped
        }

        val ctx = context ?: appContext
        if (ctx != null) {
            val appFiles = ctx.filesDir.listFiles()?.filter {
                it.name.startsWith("embedding_") && it.length() >= 16L
            }.orEmpty()
            val litertlmCandidate = appFiles.firstOrNull { it.name.endsWith(".litertlm") && isValidModelFile(it) }
            if (litertlmCandidate != null) return litertlmCandidate

            val tfliteCandidate = appFiles.firstOrNull { isValidModelFile(it) }
            if (tfliteCandidate != null) return tfliteCandidate
        }

        val candidatePaths = listOf(
            File("/sdcard/Download/embeddinggemma-300M_seq1024_mixed-precision.google.tensor_g5.tflite"),
            File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "embeddinggemma-300M_seq1024_mixed-precision.google.tensor_g5.tflite")
        )
        for (candidate in candidatePaths) {
            if (isValidModelFile(candidate)) {
                if (ctx != null) {
                    val dest = File(ctx.filesDir, "embedding_tensor_g5.tflite")
                    if (!dest.exists() || dest.length() != candidate.length()) {
                        runCatching {
                            candidate.inputStream().use { inp ->
                                dest.outputStream().use { outp ->
                                    inp.copyTo(outp)
                                }
                            }
                        }
                    }
                    if (isValidModelFile(dest)) return dest
                }
                return candidate
            }
        }
        return null
    }

    fun resolveModelPath(modelPath: String, context: Context? = null): String? {
        val file = resolveModelFile(modelPath, context) ?: return null
        return ensureLiteRtLmContainer(file.canonicalPath, context)
    }

    fun isModelReady(modelPath: String, context: Context? = null): Boolean {
        return resolveModelFile(modelPath, context) != null
    }

    private fun openPrefixAsset(ctx: Context): Pair<InputStream, Boolean> {
        val stream = try {
            ctx.assets.open("tokenizers/litert_embedding_container_prefix.bin")
        } catch (_: Exception) {
            ctx.assets.open(CONTAINER_PREFIX_ASSET)
        }
        val buffered = BufferedInputStream(stream)
        buffered.mark(2)
        val b1 = buffered.read()
        val b2 = buffered.read()
        buffered.reset()
        val isGzip = (b1 == 0x1f && b2 == 0x8b)
        return buffered to isGzip
    }

    /**
     * Ensures that the model file has the LiteRT-LM container structure (magic bytes 'LITERTLM').
     * If given a raw TensorFlow Lite flatbuffer ('TFL3'), dynamically packages it with the
     * required 'tf_lite_embedder' section header and Gemma SentencePiece tokenizer so
     * LiteRT-LM can load and run it directly.
     */
    fun ensureLiteRtLmContainer(modelPath: String, context: Context? = null): String {
        val file = resolveModelFile(modelPath, context) ?: File(modelPath)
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
                read == 8 && (
                    (header[4] == 'T'.code.toByte() && header[5] == 'F'.code.toByte() &&
                     header[6] == 'L'.code.toByte() && header[7] == '3'.code.toByte()) ||
                    (header[0] == 'T'.code.toByte() && header[1] == 'F'.code.toByte() &&
                     header[2] == 'L'.code.toByte() && header[3] == '3'.code.toByte())
                )
            }
        }.getOrDefault(false)
        if (!isTflite) return file.canonicalPath

        val targetFile = File("${file.canonicalPath}.litertlm")
        val expectedLength = CONTAINER_PREFIX_SIZE + file.length()
        if (targetFile.exists() && targetFile.length() == expectedLength) {
            return targetFile.canonicalPath
        }

        val ctx = context ?: appContext
        if (ctx == null) {
            android.util.Log.w(TAG, "Application context unavailable to package TFLite into LiteRT-LM container")
            return file.canonicalPath
        }

        android.util.Log.i(TAG, "Packaging raw TFLite into LiteRT-LM container: ${targetFile.name}")
        val tempFile = File("${targetFile.canonicalPath}.tmp")
        try {
            val (prefixStream, isGzip) = openPrefixAsset(ctx)
            prefixStream.use { rawIn ->
                val src = if (isGzip) GZIPInputStream(rawIn) else rawIn
                src.use { stream ->
                    tempFile.outputStream().use { out ->
                        // 1. Read first 16KB header from decompressed prefix
                        val header16k = ByteArray(16384)
                        var headerRead = 0
                        while (headerRead < 16384) {
                            val r = stream.read(header16k, headerRead, 16384 - headerRead)
                            if (r < 0) break
                            headerRead += r
                        }
                        // 2. Patch offset 88..95 with (CONTAINER_PREFIX_SIZE + file.length()) in little-endian uint64
                        val totalEndOffset = CONTAINER_PREFIX_SIZE + file.length()
                        for (i in 0..7) {
                            header16k[88 + i] = ((totalEndOffset shr (i * 8)) and 0xFF).toByte()
                        }
                        out.write(header16k, 0, headerRead)

                        // 3. Stream remainder of prefix (tokenizer, metadata, alignment padding)
                        val buffer = ByteArray(65536)
                        while (true) {
                            val r = stream.read(buffer)
                            if (r < 0) break
                            out.write(buffer, 0, r)
                        }

                        // 4. Stream original TFLite model weights
                        file.inputStream().use { tfliteIn ->
                            tfliteIn.copyTo(out)
                        }
                    }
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
            "TENSOR NPU", "NPU" -> listOf(
                "Google Tensor NPU" to Backend.GOOGLE_TENSOR(),
                "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
                "CPU" to Backend.CPU(),
            )
            "GPU" -> listOf(
                "GPU" to Backend.GPU(),
                "CPU" to Backend.CPU(),
            )
            "CPU" -> listOf("CPU" to Backend.CPU())
            else -> listOf(
                "Google Tensor NPU" to Backend.GOOGLE_TENSOR(),
                "Pixel NPU (/vendor/lib64)" to Backend.NPU("/vendor/lib64"),
                "GPU" to Backend.GPU(),
                "CPU" to Backend.CPU(),
            )
        }

        val cacheDir = appContext?.cacheDir?.let {
            File(it, "litert_embedding").apply { mkdirs() }.canonicalPath
        }

        for ((name, backend) in backends) {
            try {
                DebugLog.d(TAG, "Attempting to load LiteRT EmbeddingEngine on $name ($backend)...")
                val config = EmbeddingEngineConfig(
                    modelPath = canonical,
                    backend = backend,
                    cacheDir = cacheDir,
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

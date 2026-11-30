package com.newoether.agora.litert

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.InputData
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.util.DebugLog
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Sovereign on-device text embedding runtime backed by Google AI Edge LiteRT
 * (`CompiledModel` for monolithic `.tflite` models like EmbeddingGemma-300M on
 * Google Tensor NPU / GPU / CPU) and LiteRT-LM (`EmbeddingEngine` for split
 * multi-model `.litertlm` embedding bundles).
 *
 * Provides accelerated vector generation for:
 * - Document RAG indexing and search
 * - Conversation message semantic indexing and query retrieval
 */
object LiteRtEmbeddingEngine {
    private const val TAG = "LiteRtEmbeddingEngine"
    private const val DEFAULT_SEQ_LEN = 1024

    private val mutex = Mutex()
    private var appContext: Context? = null

    // Active LiteRT CompiledModel state (monolithic .tflite models such as EmbeddingGemma-300M)
    private var compiledModelPath: String? = null
    private var litertEnv: Environment? = null
    private var compiledModel: CompiledModel? = null
    private var inputBuffers: List<TensorBuffer>? = null
    private var outputBuffers: List<TensorBuffer>? = null
    private var inputSeqLen: Int = DEFAULT_SEQ_LEN

    // Active LiteRT-LM EmbeddingEngine state (multi-model .litertlm bundles)
    private var lmResidentPath: String? = null
    private var lmEngine: EmbeddingEngine? = null

    var activeBackendName: String? = null
        private set

    val isReady: Boolean
        get() = compiledModel != null || lmEngine?.isInitialized() == true

    private val LITERTLM_MAGIC = byteArrayOf(
        'L'.code.toByte(), 'I'.code.toByte(), 'T'.code.toByte(), 'E'.code.toByte(),
        'R'.code.toByte(), 'T'.code.toByte(), 'L'.code.toByte(), 'M'.code.toByte(),
    )

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext
        }
    }

    private fun isRawTflite(file: File): Boolean {
        if (!file.exists() || file.length() < 16L) return false
        return runCatching {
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
    }

    /**
     * Returns true for a genuine multi-model LiteRT-LM embedding bundle (contains both
     * `tf_lite_text_encoder` and `tf_lite_embedder`), which [EmbeddingEngine] can load directly.
     */
    private fun isMultiModelLiteRtLm(file: File): Boolean {
        if (!file.exists() || file.length() < 16384L) return false
        return runCatching {
            file.inputStream().use { stream ->
                val buf = ByteArray(4096)
                val read = stream.read(buf)
                if (read < 256) return false
                for (i in 0 until 8) {
                    if (buf[i] != LITERTLM_MAGIC[i]) return false
                }
                val str = String(buf, 0, read, Charsets.ISO_8859_1)
                str.contains("tf_lite_text_encoder") && str.contains("tf_lite_embedder")
            }
        }.getOrDefault(false)
    }

    /**
     * Returns true for a single-section `.litertlm` wrapper whose only model section is
     * `tf_lite_embedder` (e.g. Google's AI-Edge-Quantizer `.litertlm` wrapping a monolithic
     * EmbeddingGemma `.tflite` at offset 16384).
     */
    private fun isSingleEmbedderLiteRtLm(file: File): Boolean {
        if (!file.exists() || file.length() < 16384L + 16L) return false
        return runCatching {
            file.inputStream().use { stream ->
                val buf = ByteArray(4096)
                val read = stream.read(buf)
                if (read < 256) return false
                for (i in 0 until 8) {
                    if (buf[i] != LITERTLM_MAGIC[i]) return false
                }
                val str = String(buf, 0, read, Charsets.ISO_8859_1)
                str.contains("tf_lite_embedder") && !str.contains("tf_lite_text_encoder")
            }
        }.getOrDefault(false)
    }

    fun isValidModelFile(file: File): Boolean {
        if (!file.exists() || file.length() < 16L) return false
        return isRawTflite(file) || isMultiModelLiteRtLm(file) || isSingleEmbedderLiteRtLm(file)
    }

    /**
     * Resolves the actual File on disk for a given model path with multi-stage fallback:
     * 1. Exact path (deleting stale single-section `tf_lite_text_encoder` wrappers from older builds)
     * 2. Path stripped of `.litertlm` suffix
     * 3. Any valid `embedding_*` file in app filesDir (preferring raw `.tflite`)
     * 4. Download folder fallback (`/sdcard/Download/embeddinggemma-*.tflite`)
     */
    fun resolveModelFile(modelPath: String, context: Context? = null): File? {
        if (modelPath.isNotBlank()) {
            val primary = File(modelPath)
            if (isValidModelFile(primary)) return primary

            val stripped = File(modelPath.removeSuffix(".litertlm"))
            if (isValidModelFile(stripped)) {
                if (primary.exists() && primary.name.endsWith(".litertlm") && !isValidModelFile(primary)) {
                    android.util.Log.i(TAG, "Deleting stale/unsupported litertlm wrapper: ${primary.name}")
                    runCatching { primary.delete() }
                }
                return stripped
            }

            if (primary.exists() && primary.name.endsWith(".litertlm") && !isValidModelFile(primary)) {
                android.util.Log.i(TAG, "Deleting stale/unsupported litertlm wrapper: ${primary.name}")
                runCatching { primary.delete() }
            }

            val litertlm = File("${modelPath}.litertlm")
            if (isValidModelFile(litertlm)) return litertlm
        }

        val ctx = context ?: appContext
        if (ctx != null) {
            val appFiles = ctx.filesDir.listFiles()?.filter {
                it.name.startsWith("embedding_") && it.length() >= 16L
            }.orEmpty()
            // Clean up any stale broken wrappers in filesDir.
            appFiles.filter { it.name.endsWith(".tflite.litertlm") && !isValidModelFile(it) }
                .forEach { stale ->
                    android.util.Log.i(TAG, "Deleting stale wrapper in filesDir: ${stale.name}")
                    runCatching { stale.delete() }
                }
            val tfliteCandidate = appFiles.firstOrNull { isRawTflite(it) }
            if (tfliteCandidate != null) return tfliteCandidate

            val otherCandidate = appFiles.firstOrNull { isValidModelFile(it) }
            if (otherCandidate != null) return otherCandidate
        }

        val candidatePaths = listOf(
            File("/sdcard/Download/embeddinggemma-300M_seq1024_mixed-precision.google.tensor_g5.tflite"),
            File(
                android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS,
                ),
                "embeddinggemma-300M_seq1024_mixed-precision.google.tensor_g5.tflite",
            ),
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

    /**
     * Prepares a resolved model file for execution:
     * - Raw `.tflite` files are returned directly (executed via LiteRT [CompiledModel]).
     * - Single-embedder `.litertlm` files have their embedded raw `.tflite` extracted so LiteRT
     *   [CompiledModel] can execute them directly on NPU/GPU/CPU.
     * - Multi-model `.litertlm` bundles are returned directly for LiteRT-LM [EmbeddingEngine].
     */
    fun ensureLiteRtLmContainer(modelPath: String, context: Context? = null): String {
        val file = resolveModelFile(modelPath, context) ?: File(modelPath)
        if (!file.exists() || file.length() < 16L) return modelPath
        if (isRawTflite(file) || isMultiModelLiteRtLm(file)) {
            return file.canonicalPath
        }
        if (isSingleEmbedderLiteRtLm(file)) {
            return extractEmbeddedTflite(file, context) ?: file.canonicalPath
        }
        return file.canonicalPath
    }

    fun resolveModelPath(modelPath: String, context: Context? = null): String? {
        val file = resolveModelFile(modelPath, context) ?: return null
        return ensureLiteRtLmContainer(file.canonicalPath, context)
    }

    fun isModelReady(modelPath: String, context: Context? = null): Boolean {
        return resolveModelFile(modelPath, context) != null
    }

    private fun extractEmbeddedTflite(wrapper: File, context: Context?): String? {
        val ctx = context ?: appContext ?: return null
        val target = File(ctx.filesDir, "${wrapper.nameWithoutExtension}.tflite")
        val tfliteStartOffset = findEmbeddedTfliteOffset(wrapper) ?: return null
        val expectedLength = wrapper.length() - tfliteStartOffset
        if (target.exists() && target.length() == expectedLength && isRawTflite(target)) {
            return target.canonicalPath
        }
        val tmp = File("${target.canonicalPath}.tmp")
        return runCatching {
            wrapper.inputStream().use { inp ->
                var remaining = tfliteStartOffset
                val skipBuf = ByteArray(16384)
                while (remaining > 0) {
                    val r = inp.read(skipBuf, 0, minOf(skipBuf.size.toLong(), remaining).toInt())
                    if (r < 0) break
                    remaining -= r
                }
                tmp.outputStream().use { out ->
                    inp.copyTo(out)
                }
            }
            if (isRawTflite(tmp) && tmp.renameTo(target)) {
                android.util.Log.i(TAG, "Extracted raw TFLite from ${wrapper.name} -> ${target.name} (${target.length()} bytes)")
                target.canonicalPath
            } else {
                tmp.delete()
                null
            }
        }.onFailure {
            tmp.delete()
        }.getOrNull()
    }

    private fun findEmbeddedTfliteOffset(file: File): Long? = runCatching {
        file.inputStream().use { stream ->
            val buf = ByteArray(65536)
            val read = stream.read(buf)
            for (i in 16384 until (read - 8)) {
                if (buf[i + 4] == 'T'.code.toByte() &&
                    buf[i + 5] == 'F'.code.toByte() &&
                    buf[i + 6] == 'L'.code.toByte() &&
                    buf[i + 7] == '3'.code.toByte()
                ) {
                    return@runCatching i.toLong()
                }
            }
            null
        }
    }.getOrNull()

    /**
     * Extracts LiteRT NPU dispatch / compiler plugin / GPU accelerator `.so` files from the
     * uncompressed APK (`useLegacyPackaging = false`) into a real filesystem directory so
     * LiteRT's `dlopen` directory scan can load Google Tensor NPU & GPU runtimes.
     */
    private fun ensureExtractedRuntimeLibsDir(ctx: Context): String? {
        val dir = File(ctx.filesDir, "litert_npu_libs")
        dir.mkdirs()

        val apkPaths = buildList {
            ctx.applicationInfo.sourceDir?.let { add(it) }
            ctx.applicationInfo.splitSourceDirs?.forEach { add(it) }
        }
        val stamp = apkPaths.joinToString("|") { path ->
            val f = File(path)
            "${f.name}:${f.lastModified()}:${f.length()}"
        }
        val stampFile = File(dir, ".apk_stamp")
        if (stampFile.exists() && runCatching { stampFile.readText() }.getOrNull() == stamp) {
            val hasDispatch = dir.listFiles()?.any { it.name.startsWith("libLiteRtDispatch_") } == true
            if (hasDispatch) return dir.canonicalPath
        }

        var extractedCount = 0
        for (apkPath in apkPaths) {
            runCatching {
                ZipFile(apkPath).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        val name = entry.name
                        if (!name.startsWith("lib/arm64-v8a/") || !name.endsWith(".so")) continue
                        val baseName = name.substringAfterLast('/')
                        val needed = baseName.startsWith("libLiteRtDispatch_") ||
                            baseName.startsWith("libLiteRtCompilerPlugin_") ||
                            (baseName.startsWith("libLiteRt") && baseName.endsWith("Accelerator.so"))
                        if (!needed) continue
                        val outFile = File(dir, baseName)
                        val tmpFile = File(dir, "$baseName.tmp")
                        zip.getInputStream(entry).use { inp ->
                            tmpFile.outputStream().use { out -> inp.copyTo(out) }
                        }
                        tmpFile.setReadable(true, false)
                        tmpFile.setExecutable(true, false)
                        tmpFile.renameTo(outFile)
                        extractedCount++
                    }
                }
            }.onFailure { t ->
                android.util.Log.w(TAG, "Failed scanning APK $apkPath for LiteRT libs: ${t.message}")
            }
        }
        runCatching { stampFile.writeText(stamp) }
        android.util.Log.i(TAG, "Prepared LiteRT runtime lib dir ${dir.canonicalPath} (extracted=$extractedCount)")
        return dir.canonicalPath
    }

    /**
     * Parses the primary input tensor sequence length (e.g. `1024` from shape `[1, 1024]`) directly
     * from a TFLite flatbuffer header without touching native tensor buffers.
     */
    private fun parseTfliteInputSeqLen(file: File): Int = runCatching {
        // Read first 256KB (or whole file if smaller) — metadata/subgraphs sit at start or end;
        // TFLite flatbuffer root table can live near EOF, so use RandomAccessFile / ByteBuffer.
        val raf = java.io.RandomAccessFile(file, "r")
        raf.use { r ->
            fun u32(pos: Long): Int {
                r.seek(pos)
                val b = ByteArray(4)
                r.readFully(b)
                return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).int
            }
            fun u16(pos: Long): Int {
                r.seek(pos)
                val b = ByteArray(2)
                r.readFully(b)
                return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
            }
            fun tableField(tbl: Long, fieldIdx: Int): Long? {
                val voff = tbl - u32(tbl).toLong()
                val vlen = u16(voff)
                val foff = 4 + fieldIdx * 2
                if (foff >= vlen) return null
                val rel = u16(voff + foff)
                return if (rel == 0) null else tbl + rel
            }
            fun vecTables(off: Long?): List<Long> {
                if (off == null) return emptyList()
                val v = off + (u32(off).toLong() and 0xFFFFFFFFL)
                val n = u32(v)
                return List(n) { i ->
                    val elemPos = v + 4L + i * 4L
                    elemPos + (u32(elemPos).toLong() and 0xFFFFFFFFL)
                }
            }
            fun vecInts(off: Long?): IntArray {
                if (off == null) return IntArray(0)
                val v = off + (u32(off).toLong() and 0xFFFFFFFFL)
                val n = u32(v)
                val arr = IntArray(n)
                for (i in 0 until n) {
                    arr[i] = u32(v + 4L + i * 4L)
                }
                return arr
            }

            val root = u32(0L).toLong() and 0xFFFFFFFFL
            val subgraphs = vecTables(tableField(root, 2))
            if (subgraphs.isEmpty()) return@runCatching DEFAULT_SEQ_LEN
            val sg0 = subgraphs[0]
            val tensors = vecTables(tableField(sg0, 0))
            val inputs = vecInts(tableField(sg0, 1))
            if (inputs.isEmpty()) return@runCatching DEFAULT_SEQ_LEN
            val inTensor = tensors[inputs[0]]
            val shape = vecInts(tableField(inTensor, 0))
            val seqLen = when {
                shape.size >= 2 && shape[1] > 0 -> shape[1]
                shape.size == 1 && shape[0] > 0 -> shape[0]
                else -> DEFAULT_SEQ_LEN
            }
            android.util.Log.i(TAG, "Parsed TFLite input tensor shape=${shape.contentToString()} -> seqLen=$seqLen")
            seqLen
        }
    }.getOrElse { t ->
        android.util.Log.w(TAG, "Could not parse TFLite input shape (${t.message}), defaulting to $DEFAULT_SEQ_LEN")
        DEFAULT_SEQ_LEN
    }

    /** Computes a normalized vector for a single string. */
    suspend fun computeEmbedding(
        text: String,
        modelPath: String,
        preferredBackend: String = EmbeddingModelConfig.BACKEND_AUTO,
    ): FloatArray? {
        val results = computeEmbeddings(listOf(text), modelPath, preferredBackend)
        return results.firstOrNull()
    }

    /** Computes normalized vectors for a batch of strings. */
    suspend fun computeEmbeddings(
        texts: List<String>,
        modelPath: String,
        preferredBackend: String = EmbeddingModelConfig.BACKEND_AUTO,
    ): List<FloatArray?> =
        withContext(Dispatchers.Default) {
            if (texts.isEmpty()) return@withContext emptyList()
            val resolvedPath = resolveModelPath(modelPath)
            if (resolvedPath == null) {
                android.util.Log.e(TAG, "Embedding model file not found or invalid format: $modelPath")
                return@withContext List(texts.size) { null }
            }
            val resolvedFile = File(resolvedPath)

            mutex.withLock {
                if (isRawTflite(resolvedFile)) {
                    computeWithLiteRtCompiledModel(texts, resolvedFile, preferredBackend)
                } else {
                    computeWithLiteRtLmEngine(texts, resolvedPath, preferredBackend)
                }
            }
        }

    private fun computeWithLiteRtCompiledModel(
        texts: List<String>,
        modelFile: File,
        preferredBackend: String,
    ): List<FloatArray?> {
        val ctx = appContext
        if (ctx == null) {
            android.util.Log.e(TAG, "Application context unavailable for LiteRT embedding inference")
            return List(texts.size) { null }
        }
        val tokenizer = runCatching { GemmaSentencePieceTokenizer.getOrLoad(ctx) }
            .onFailure { android.util.Log.e(TAG, "Failed loading Gemma SentencePiece tokenizer: ${it.message}", it) }
            .getOrNull()
            ?: return List(texts.size) { null }

        var loaded = getOrLoadCompiledModel(modelFile, preferredBackend, ctx)
        if (!loaded) {
            android.util.Log.e(TAG, "Failed to initialize LiteRT CompiledModel for ${modelFile.canonicalPath}")
            return List(texts.size) { null }
        }

        var results = runCompiledModelInference(texts, tokenizer)
        if (results.all { it != null && it.isNotEmpty() && it.all { f -> f.isFinite() } }) {
            return results
        }

        if (activeBackendName != "CPU") {
            android.util.Log.w(TAG, "CompiledModel inference on $activeBackendName failed or returned nulls, falling back to CPU")
            loaded = getOrLoadCompiledModel(modelFile, "CPU", ctx)
            if (loaded) {
                results = runCompiledModelInference(texts, tokenizer)
            }
        }
        return results
    }

    private fun runCompiledModelInference(
        texts: List<String>,
        tokenizer: GemmaSentencePieceTokenizer,
    ): List<FloatArray?> {
        val model = compiledModel ?: return List(texts.size) { null }
        val inBufs = inputBuffers ?: return List(texts.size) { null }
        val outBufs = outputBuffers ?: return List(texts.size) { null }
        val seqLen = inputSeqLen
        val startMs = System.currentTimeMillis()
        var okCount = 0

        val results = texts.mapIndexed { idx, text ->
            try {
                val (tokenIds, activeLen) = tokenizer.encodePadded(text, seqLen)
                inBufs[0].writeInt(tokenIds)
                if (inBufs.size >= 2) {
                    val mask = IntArray(seqLen) { i -> if (i < activeLen) 1 else 0 }
                    inBufs[1].writeInt(mask)
                }
                model.run(inBufs, outBufs)
                val raw = outBufs[0].readFloat()
                if (raw.isEmpty() || raw.any { !it.isFinite() }) {
                    android.util.Log.w(TAG, "CompiledModel produced empty/non-finite embedding for item $idx")
                    null
                } else {
                    okCount++
                    l2Normalize(raw)
                }
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "CompiledModel inference failed for item $idx on $activeBackendName: ${t.message}", t)
                null
            }
        }
        android.util.Log.i(
            TAG,
            "Computed $okCount/${texts.size} embeddings (seqLen=$seqLen) on $activeBackendName in ${System.currentTimeMillis() - startMs} ms",
        )
        return results
    }

    private fun getOrLoadCompiledModel(
        modelFile: File,
        preferredBackend: String,
        ctx: Context,
    ): Boolean {
        val canonical = modelFile.canonicalPath
        if (compiledModel != null && compiledModelPath == canonical &&
            (preferredBackend == EmbeddingModelConfig.BACKEND_AUTO || activeBackendName.equals(preferredBackend, ignoreCase = true))
        ) {
            return true
        }

        close()

        val npuLibDir = ensureExtractedRuntimeLibsDir(ctx)
        val envOptions = buildMap {
            if (npuLibDir != null) {
                put(Environment.Option.DispatchLibraryDir, npuLibDir)
                put(Environment.Option.CompilerPluginLibraryDir, npuLibDir)
            }
        }
        val env = try {
            Environment.create(ctx, envOptions, enableCompilerCache = true)
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "Failed creating LiteRT Environment with options ($envOptions): ${t.message}, retrying default")
            try {
                Environment.create(ctx)
            } catch (t2: Throwable) {
                android.util.Log.e(TAG, "Failed creating default LiteRT Environment: ${t2.message}", t2)
                return false
            }
        }

        val available = runCatching { env.getAvailableAccelerators() }.getOrDefault(emptySet())
        android.util.Log.i(TAG, "LiteRT Environment created; available accelerators=$available, npuLibDir=$npuLibDir")

        val candidates: List<Pair<String, CompiledModel.Options>> = when (preferredBackend.uppercase()) {
            "TENSOR NPU", "NPU" -> listOf(
                "Google Tensor NPU" to CompiledModel.Options(Accelerator.NPU),
                "CPU" to CompiledModel.Options(Accelerator.CPU),
            )
            "GPU" -> listOf(
                "GPU" to CompiledModel.Options(Accelerator.GPU),
                "CPU" to CompiledModel.Options(Accelerator.CPU),
            )
            "CPU" -> listOf(
                "CPU" to CompiledModel.Options(Accelerator.CPU),
            )
            else -> listOf(
                "Google Tensor NPU" to CompiledModel.Options(Accelerator.NPU),
                "GPU" to CompiledModel.Options(Accelerator.GPU),
                "CPU" to CompiledModel.Options(Accelerator.CPU),
            )
        }

        val parsedSeqLen = parseTfliteInputSeqLen(modelFile)

        for ((name, options) in candidates) {
            var model: CompiledModel? = null
            var inBufs: List<TensorBuffer>? = null
            var outBufs: List<TensorBuffer>? = null
            try {
                DebugLog.d(TAG, "Attempting to load LiteRT CompiledModel on $name for $canonical...")
                model = CompiledModel.create(canonical, options, env)
                inBufs = model.createInputBuffers()
                outBufs = model.createOutputBuffers()
                if (inBufs.isEmpty() || outBufs.isEmpty()) {
                    throw IllegalStateException("CompiledModel created empty I/O buffers (in=${inBufs.size}, out=${outBufs.size})")
                }
                litertEnv = env
                compiledModel = model
                inputBuffers = inBufs
                outputBuffers = outBufs
                compiledModelPath = canonical
                inputSeqLen = parsedSeqLen
                activeBackendName = name
                android.util.Log.i(
                    TAG,
                    "Successfully initialized LiteRT CompiledModel on $name (inputs=${inBufs.size}, outputs=${outBufs.size}, seqLen=$parsedSeqLen)",
                )
                return true
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "Failed initializing LiteRT CompiledModel on $name: ${t.message}")
                inBufs?.forEach { runCatching { it.close() } }
                outBufs?.forEach { runCatching { it.close() } }
                runCatching { model?.close() }
            }
        }

        runCatching { env.close() }
        activeBackendName = null
        return false
    }

    private fun computeWithLiteRtLmEngine(
        texts: List<String>,
        modelPath: String,
        preferredBackend: String,
    ): List<FloatArray?> {
        val activeEngine = getOrLoadLmEngine(modelPath, preferredBackend)
        if (activeEngine == null) {
            android.util.Log.e(TAG, "Failed to initialize LiteRT-LM EmbeddingEngine for $modelPath")
            return List(texts.size) { null }
        }

        var results = runLmInference(activeEngine, texts)
        if (results.all { it != null && it.isNotEmpty() && it.all { f -> f.isFinite() } }) {
            return results
        }

        if (activeBackendName != "CPU") {
            android.util.Log.w(TAG, "LiteRT-LM inference on $activeBackendName failed or returned nulls, falling back to CPU")
            val cpuEngine = getOrLoadLmEngine(modelPath, "CPU")
            if (cpuEngine != null) {
                results = runLmInference(cpuEngine, texts)
            }
        }
        return results
    }

    private fun runLmInference(
        activeEngine: EmbeddingEngine,
        texts: List<String>,
    ): List<FloatArray?> {
        try {
            val batchInput = texts.map { text -> listOf(InputData.Text(text)) }
            val options = EmbeddingOptions(normalize = true)
            val responses = activeEngine.computeEmbeddingBatch(batchInput, options)
            val embeddings = responses.map { it.embedding }
            if (embeddings.size == texts.size && embeddings.all { it.isNotEmpty() }) {
                return embeddings
            }
        } catch (t: Throwable) {
            android.util.Log.w(TAG, "Embedding batch inference failed: ${t.message}, trying single", t)
        }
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

    private fun getOrLoadLmEngine(
        modelPath: String,
        preferredBackend: String,
    ): EmbeddingEngine? {
        if (lmEngine != null && lmResidentPath == modelPath && lmEngine?.isInitialized() == true) {
            return lmEngine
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
                DebugLog.d(TAG, "Attempting to load LiteRT-LM EmbeddingEngine on $name ($backend)...")
                val config = EmbeddingEngineConfig(
                    modelPath = modelPath,
                    backend = backend,
                    cacheDir = cacheDir,
                )
                val newEngine = EmbeddingEngine(config)
                newEngine.initialize()
                lmEngine = newEngine
                lmResidentPath = modelPath
                activeBackendName = name
                android.util.Log.i(TAG, "Successfully initialized LiteRT-LM EmbeddingEngine on $name")
                return newEngine
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "Failed initializing LiteRT-LM EmbeddingEngine on $name: ${t.message}")
            }
        }
        activeBackendName = null
        return null
    }

    private fun l2Normalize(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) {
            sumSq += v.toDouble() * v.toDouble()
        }
        if (sumSq <= 0.0) return vec
        val invNorm = (1.0 / sqrt(sumSq)).toFloat()
        return FloatArray(vec.size) { i -> vec[i] * invNorm }
    }

    fun close() {
        inputBuffers?.forEach { runCatching { it.close() } }
        inputBuffers = null
        outputBuffers?.forEach { runCatching { it.close() } }
        outputBuffers = null
        runCatching { compiledModel?.close() }
        compiledModel = null
        compiledModelPath = null
        runCatching { litertEnv?.close() }
        litertEnv = null

        runCatching { lmEngine?.close() }
        lmEngine = null
        lmResidentPath = null

        activeBackendName = null
    }
}

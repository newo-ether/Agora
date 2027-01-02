package com.newoether.agora.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.newoether.agora.R
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.newoether.agora.util.DebugLog
import java.io.Closeable
import java.nio.FloatBuffer
import kotlin.math.exp

/** Outcome of one Smart Turn v3.2 end-of-turn evaluation. */
internal data class SmartTurnResult(
    val probability: Float,
    val completed: Boolean,
    val fallback: Boolean = false,
)

/**
 * Runs Pipecat's cached `smart-turn-v3.2-cpu.onnx` model via ONNX Runtime to distinguish an
 * intentional end-of-turn pause from a mid-sentence hesitation.
 *
 * If the native runtime or model fails to load on a device, every call degrades cleanly to
 * `completed = false` so Voice Chat falls back to Silero VAD silence timing rather than stalling.
 */
internal class SmartTurnDetector(
    private val threshold: Float = DEFAULT_THRESHOLD,
) : Closeable {
    private val lock = Any()
    private var env: OrtEnvironment? = null
    @Volatile private var session: OrtSession? = null
    private var inputName: String = DEFAULT_INPUT_NAME
    private var closed = false

    suspend fun prepare(
        directory: () -> File,
        store: SmartTurnModelStore = SmartTurnModelStore.shared,
        notify: (Int) -> Unit,
    ) {
        val ready = try {
            val root = withContext(Dispatchers.IO) { directory() }
            val file = store.obtain(root) {
                notify(R.string.voice_chat_smart_turn_download)
            }
            withContext(Dispatchers.IO) { open(file) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        } catch (_: LinkageError) {
            false
        }
        if (!ready) notify(R.string.voice_chat_smart_turn_fallback)
    }

    /**
     * Evaluates whether the user's current utterance (16 kHz mono float samples in `[-1, 1]`) has
     * reached a natural conversational turn boundary.
     */
    fun predictEndOfTurn(samples16k: FloatArray): SmartTurnResult {
        if (session == null) return SmartTurnResult(0f, false, fallback = true)
        val features = WhisperFeatureExtractor.extract(samples16k, doNormalize = true)
        return synchronized(lock) {
            val activeSession = session
            val activeEnv = env
            if (activeSession == null || activeEnv == null) {
                return@synchronized SmartTurnResult(probability = 0f, completed = false, fallback = true)
            }
            try {
                val shape = longArrayOf(
                    1L,
                    WhisperFeatureExtractor.N_MELS.toLong(),
                    WhisperFeatureExtractor.N_FRAMES.toLong(),
                )
                OnnxTensor.createTensor(activeEnv, FloatBuffer.wrap(features), shape).use { tensor ->
                    activeSession.run(mapOf(inputName to tensor)).use { outputs ->
                        val raw = extractScalar(outputs[0].value)
                        val prob = normalizeProbability(raw)
                        SmartTurnResult(
                            probability = prob,
                            completed = prob >= threshold,
                            fallback = false,
                        )
                    }
                }
            } catch (t: Throwable) {
                DebugLog.w(TAG, "Smart Turn inference failed, falling back to VAD silence", t)
                SmartTurnResult(probability = 0f, completed = false, fallback = true)
            }
        }
    }

    // Initialization can outlive a cancelled call. Never hold the prediction/release lock here.
    private fun open(file: File): Boolean {
        val ortEnv = OrtEnvironment.getEnvironment()
        val created = OrtSession.SessionOptions().use { options ->
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 2))
            options.setInterOpNumThreads(1)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            ortEnv.createSession(file.absolutePath, options)
        }
        synchronized(lock) {
            if (!closed && session == null) {
                inputName = created.inputNames.firstOrNull() ?: DEFAULT_INPUT_NAME
                env = ortEnv
                session = created
                return true
            }
        }
        created.close()
        return false
    }

    override fun close() {
        synchronized(lock) {
            closed = true
            runCatching { session?.close() }
            session = null
            env = null
        }
    }

    internal companion object {
        const val DEFAULT_INPUT_NAME = "input_features"
        const val DEFAULT_THRESHOLD = 0.5f
        private const val TAG = "SmartTurnDetector"

        internal fun normalizeProbability(raw: Float): Float {
            if (!raw.isFinite()) return 0f
            // Smart Turn v3.2 ONNX already outputs a sigmoid probability in [0, 1]; guard against
            // logit exports just in case.
            return if (raw in 0f..1f) raw else (1.0 / (1.0 + exp(-raw.toDouble()))).toFloat()
        }

        internal fun extractScalar(value: Any?): Float = when (value) {
            is Float -> value
            is Double -> value.toFloat()
            is FloatArray -> value.firstOrNull() ?: 0f
            is DoubleArray -> value.firstOrNull()?.toFloat() ?: 0f
            is Array<*> -> extractScalar(value.firstOrNull())
            else -> 0f
        }
    }
}

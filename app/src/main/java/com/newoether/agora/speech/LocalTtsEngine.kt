package com.newoether.agora.speech

import androidx.annotation.Keep
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.newoether.agora.data.TextToSpeechConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs sherpa-onnx offline text-to-speech on-device. Keeps one [OfflineTts] resident between
 * utterances and releases it after [IDLE_RELEASE_MS] to reclaim memory.
 */
internal class LocalTtsEngine(
    private val store: LocalTtsModelStore,
    private val scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private var tts: OfflineTts? = null
    private var loadedModelId: String? = null
    private var releaseJob: Job? = null

    /** Fails fast when the selected on-device model is unknown or not downloaded. */
    fun requireReady(config: TextToSpeechConfig): LocalTtsModel {
        val model = LocalTtsModels.byId(config.presetId)
            ?: throw TtsException("Unknown local TTS model")
        if (!store.isInstalled(model)) {
            throw TtsException("${model.displayName} is not downloaded")
        }
        return model
    }

    /**
     * Synthesizes [chunks] sequentially and streams PCM floats into [player]. Calls
     * [onFirstAudio] once the first non-empty audio buffer arrives so the UI can transition from
     * loading to speaking.
     */
    suspend fun speak(
        config: TextToSpeechConfig,
        chunks: List<String>,
        player: TtsAudioSink,
        aborted: AtomicBoolean,
        onFirstAudio: () -> Unit,
    ) = withContext(Dispatchers.Default) {
        val model = requireReady(config)
        mutex.withLock {
            releaseJob?.cancel()
            try {
                val engine = obtain(model)
                val sampleRate = engine.sampleRate().takeIf { it > 0 } ?: 24_000
                val maxSpeakers = engine.numSpeakers().coerceAtLeast(1)
                val sid = (config.voice.toIntOrNull() ?: model.defaultVoiceId.toIntOrNull() ?: 0)
                    .coerceIn(0, maxSpeakers - 1)
                val speed = config.speed.coerceIn(0.5f, 2.0f)
                val started = AtomicBoolean(false)
                val ctx = currentCoroutineContext()

                val callback = SherpaTtsCallback { samples ->
                    if (aborted.get() || !ctx.isActive) {
                        0
                    } else {
                        if (samples.isNotEmpty()) {
                            if (started.compareAndSet(false, true)) onFirstAudio()
                            player.writeFloatPcm(samples, sampleRate)
                        }
                        if (aborted.get() || !ctx.isActive) 0 else 1
                    }
                }

                for (chunk in chunks) {
                    ctx.ensureActive()
                    if (aborted.get()) break
                    when (model.kind) {
                        LocalTtsModelKind.SUPERTONIC -> {
                            val lang = SpeechLanguages.primary(config.language)
                                .takeIf { it in model.languages } ?: "na"
                            val genConfig = GenerationConfig(
                                sid = sid,
                                speed = speed,
                                numSteps = SUPERTONIC_STEPS,
                                extra = mapOf("lang" to lang),
                            )
                            engine.generateWithConfigAndCallback(chunk, genConfig, callback)
                        }
                        LocalTtsModelKind.KOKORO,
                        LocalTtsModelKind.MATCHA -> {
                            engine.generateWithCallback(chunk, sid, speed, callback)
                        }
                    }
                }
            } finally {
                scheduleRelease()
            }
        }
    }

    private fun obtain(model: LocalTtsModel): OfflineTts {
        tts?.let { if (loadedModelId == model.id) return it }
        unload()
        val dir = store.directory(model)
        val created = try {
            OfflineTts(assetManager = null, config = buildConfig(model, dir))
        } catch (e: Exception) {
            throw TtsException("Cannot load ${model.displayName}: ${e.message ?: e.javaClass.simpleName}")
        }
        tts = created
        loadedModelId = model.id
        return created
    }

    private fun buildConfig(model: LocalTtsModel, dir: File): OfflineTtsConfig {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val zhFsts = listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
            .map { File(dir, it).absolutePath }
            .joinToString(",")
        return when (model.kind) {
            LocalTtsModelKind.KOKORO -> OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    kokoro = OfflineTtsKokoroModelConfig(
                        model = File(dir, "model.int8.onnx").absolutePath,
                        voices = File(dir, "voices.bin").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                        lexicon = "${File(dir, "lexicon-us-en.txt").absolutePath},${File(dir, "lexicon-zh.txt").absolutePath}",
                    ),
                    numThreads = threads,
                    provider = "cpu",
                ),
                ruleFsts = zhFsts,
                maxNumSentences = 1,
            )
            LocalTtsModelKind.SUPERTONIC -> OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    supertonic = OfflineTtsSupertonicModelConfig(
                        durationPredictor = File(dir, "duration_predictor.int8.onnx").absolutePath,
                        textEncoder = File(dir, "text_encoder.int8.onnx").absolutePath,
                        vectorEstimator = File(dir, "vector_estimator.int8.onnx").absolutePath,
                        vocoder = File(dir, "vocoder.int8.onnx").absolutePath,
                        ttsJson = File(dir, "tts.json").absolutePath,
                        unicodeIndexer = File(dir, "unicode_indexer.bin").absolutePath,
                        voiceStyle = File(dir, "voice.bin").absolutePath,
                    ),
                    numThreads = threads,
                    provider = "cpu",
                ),
                maxNumSentences = 1,
            )
            LocalTtsModelKind.MATCHA -> OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    matcha = OfflineTtsMatchaModelConfig(
                        acousticModel = File(dir, "model-steps-3.onnx").absolutePath,
                        vocoder = File(dir, "vocos-16khz-univ.onnx").absolutePath,
                        lexicon = File(dir, "lexicon.txt").absolutePath,
                        tokens = File(dir, "tokens.txt").absolutePath,
                    ),
                    numThreads = threads,
                    provider = "cpu",
                ),
                ruleFsts = zhFsts,
                maxNumSentences = 1,
            )
        }
    }

    private fun scheduleRelease() {
        releaseJob = scope.launch {
            delay(IDLE_RELEASE_MS)
            mutex.withLock { unload() }
        }
    }

    private fun unload() {
        tts?.release()
        tts = null
        loadedModelId = null
    }

    fun releaseNow(): Job = scope.releaseAfterSynthesis(mutex) {
        releaseJob?.cancel()
        releaseJob = null
        unload()
    }

    private companion object {
        const val IDLE_RELEASE_MS = 120_000L
        const val SUPERTONIC_STEPS = 5
    }
}

/**
 * onCleared runs after viewModelScope cancellation. Enter the cleanup before dispatch, switch
 * off Main, and wait for the last native synthesis to return before releasing the resident.
 */
internal fun CoroutineScope.releaseAfterSynthesis(mutex: Mutex, release: () -> Unit): Job =
    launch(start = CoroutineStart.UNDISPATCHED) {
        withContext(NonCancellable + Dispatchers.Default) {
            mutex.withLock { release() }
        }
    }

/**
 * Concrete [Function1] kept intact across R8. sherpa-onnx's JNI resolves
 * `invoke([F)Ljava/lang/Integer;` directly on the callback object, whereas Kotlin/D8 synthetic
 * lambdas only expose the erased `invoke(Ljava/lang/Object;)Ljava/lang/Object;` bridge and cause
 * a native abort on release builds.
 */
@Keep
internal class SherpaTtsCallback(
    private val block: (FloatArray) -> Int,
) : Function1<FloatArray, Int> {
    @Keep
    override fun invoke(samples: FloatArray): Int = block(samples)
}

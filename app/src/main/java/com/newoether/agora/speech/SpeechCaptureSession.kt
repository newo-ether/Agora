package com.newoether.agora.speech

import android.content.Context
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechInputDevices
import com.newoether.agora.data.SpeechRecognitionConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One microphone capture bound to a recognizer. [start] begins capture on the main thread,
 * [finish] stops it and returns the transcript, and [cancel] drops everything. Level callbacks
 * report 0..1 loudness and may arrive on any thread.
 */
internal interface SpeechCaptureSession {
    /** True once the capture hit [SpeechAudioFormat.MAX_DURATION_MS] and stopped on its own. */
    val reachedLimit: Boolean

    fun start()

    suspend fun finish(): String

    fun cancel()
}

internal object SpeechCaptureSessions {
    fun create(
        context: Context,
        config: SpeechRecognitionConfig,
        localEngine: LocalSpeechEngine,
        inputDevice: String = SpeechInputDevices.AUTO,
        onLevel: (Float) -> Unit,
    ): SpeechCaptureSession = when (config.type) {
        SpeechEngineType.CLOUD -> CloudSpeechCaptureSession(context, config, inputDevice, onLevel)
        SpeechEngineType.SYSTEM -> SystemSpeechRecognizerSession(context, config, onLevel)
        SpeechEngineType.LOCAL -> LocalSpeechCaptureSession(context, config, localEngine, inputDevice, onLevel)
    }
}

/** Records PCM locally, then decodes it with an on-device sherpa-onnx model. */
private class LocalSpeechCaptureSession(
    context: Context,
    private val config: SpeechRecognitionConfig,
    private val engine: LocalSpeechEngine,
    inputDevice: String,
    onLevel: (Float) -> Unit,
) : SpeechCaptureSession {
    private val recorder = PcmSpeechRecorder(context, inputDevice, onLevel)

    override val reachedLimit: Boolean get() = recorder.reachedLimit

    override fun start() {
        engine.requireReady(config)
        recorder.start()
    }

    override suspend fun finish(): String {
        val pcm = withContext(Dispatchers.IO) { recorder.stop() }
        if (pcm.size < SpeechAudioFormat.BYTES_PER_SECOND / 5) return ""
        val samples = withContext(Dispatchers.Default) { pcm16ToFloat(pcm) }
        return engine.transcribe(config, samples).trim()
    }

    override fun cancel() = recorder.cancel()
}

/** Records PCM locally, then uploads a WAV once the user stops. */
private class CloudSpeechCaptureSession(
    context: Context,
    private val config: SpeechRecognitionConfig,
    inputDevice: String,
    onLevel: (Float) -> Unit,
) : SpeechCaptureSession {
    private val recorder = PcmSpeechRecorder(context, inputDevice, onLevel)

    override val reachedLimit: Boolean get() = recorder.reachedLimit

    override fun start() = recorder.start()

    override suspend fun finish(): String {
        val pcm = withContext(Dispatchers.IO) { recorder.stop() }
        if (pcm.size < SpeechAudioFormat.BYTES_PER_SECOND / 5) return ""
        return CloudSpeechTranscriber.transcribe(config, encodeWav(pcm)).trim()
    }

    override fun cancel() = recorder.cancel()
}

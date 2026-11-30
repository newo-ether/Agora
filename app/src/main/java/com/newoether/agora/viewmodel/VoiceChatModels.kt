package com.newoether.agora.viewmodel

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.FileProvider
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.speech.CloudSpeechTranscriber
import com.newoether.agora.speech.DuplexVoiceEngine
import com.newoether.agora.speech.LiveVisionMode
import com.newoether.agora.speech.VoiceSpectrumAnalyzer
import com.newoether.agora.speech.encodeWav
import com.newoether.agora.speech.floatSamplesToPcm16
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Lifecycle phase of an active Voice Chat session. */
enum class VoiceChatPhase {
    IDLE,
    CONNECTING,
    LISTENING,
    USER_SPEAKING,
    THINKING,
    AI_SPEAKING,
}

/** UI-facing snapshot of Voice Chat for the bottom bar capsule and live vision overlays. */
data class VoiceChatUiState(
    val phase: VoiceChatPhase = VoiceChatPhase.IDLE,
    val isMuted: Boolean = false,
    val spectrumBars: List<Float> = List(VoiceSpectrumAnalyzer.DEFAULT_BAR_COUNT) { 0f },
    val liveVisionMode: LiveVisionMode = LiveVisionMode.OFF,
    val cameraFacingFront: Boolean = false,
    val screenPreview: Bitmap? = null,
    val boundOwnerId: String? = null,
) {
    val isConnecting: Boolean get() = phase == VoiceChatPhase.CONNECTING
    val isActive: Boolean get() = phase != VoiceChatPhase.IDLE && phase != VoiceChatPhase.CONNECTING
    val isSessionOpen: Boolean get() = phase != VoiceChatPhase.IDLE
}

/** Provides the ViewModel-scoped [VoiceChatController] to the composer and overlays. */
val LocalVoiceChat = staticCompositionLocalOf<VoiceChatController?> { null }

internal fun synthesizeVoiceBarsFromLevel(level: Float): List<Float> {
    val clamped = level.coerceIn(0f, 1f)
    val weights = floatArrayOf(0.45f, 0.72f, 0.92f, 1.0f, 0.92f, 0.72f, 0.45f)
    return weights.map { (clamped * it).coerceIn(0f, 1f) }
}

internal fun extractSpeakableMarkdown(message: ChatMessage): String {
    val answerSegments = message.segments
        ?.filter { it.type == "answer" && it.content.isNotBlank() }
        ?.joinToString("\n\n") { it.content }
    return if (!answerSegments.isNullOrBlank()) answerSegments else message.text
}

/** True when the reply's latest segment is a tool call or thinking block, so its answer text so far is complete. */
internal fun speakableTailClosed(message: ChatMessage): Boolean =
    message.segments?.lastOrNull { it.content.isNotBlank() || it.type != "answer" }?.let { it.type != "answer" } == true

internal suspend fun persistLiveVisionFrame(appContext: Context, jpegBytes: ByteArray): File? =
    withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(appContext.filesDir, "images")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "voice_vision_${UUID.randomUUID()}.jpg")
            file.writeBytes(jpegBytes)
            file
        }.onFailure {
            DebugLog.w("VoiceChatController", "Failed to persist live vision frame", it)
        }.getOrNull()
    }

/**
 * Imports the latest live camera/screen snapshot (if any) into the composer draft for [ownerId]
 * and returns the ordered attachment IDs ready for [ConversationComposerSubmissionController.submit].
 */
internal suspend fun prepareVoiceTurnAttachments(
    appContext: Context,
    composer: ConversationComposerController,
    ownerId: String,
    frameJpeg: ByteArray?,
): List<String> {
    var importedVisionFile: File? = null
    return try {
        composer.load(ownerId)
        try {
            if (frameJpeg != null && frameJpeg.isNotEmpty()) {
                val saved = persistLiveVisionFrame(appContext, frameJpeg)
                if (saved != null) {
                    importedVisionFile = saved
                    val attachment = SelectedAttachment(
                        uri = FileProvider.getUriForFile(
                            appContext,
                            "${appContext.packageName}.fileprovider",
                            saved,
                        ).toString(),
                        type = "image",
                        storage = AttachmentStorage.APP_PRIVATE,
                        fileName = saved.name,
                        mimeType = "image/jpeg",
                        fileSize = saved.length(),
                        localPath = saved.absolutePath,
                    )
                    val admitted = composer.importAttachment(ownerId, attachment)
                    if (!admitted) {
                        runCatching { saved.delete() }
                        importedVisionFile = null
                    }
                }
            }
            composer.state(ownerId).value.attachments.map(SelectedAttachment::localId)
        } finally {
            withContext(NonCancellable) { composer.release(ownerId) }
        }
    } catch (e: CancellationException) {
        importedVisionFile?.let { runCatching { it.delete() } }
        throw e
    } catch (t: Throwable) {
        DebugLog.w("VoiceChatController", "Failed to prepare composer attachments for voice turn", t)
        importedVisionFile?.let { runCatching { it.delete() } }
        emptyList()
    }
}

internal suspend fun transcribeVoiceUtterance(
    sttConfig: SpeechRecognitionConfig,
    speechInput: SpeechInputController,
    pcm16Le: ByteArray,
    floatSamples: FloatArray,
): String = when (sttConfig.type) {
    SpeechEngineType.CLOUD -> {
        val wav = withContext(Dispatchers.Default) { encodeWav(pcm16Le) }
        CloudSpeechTranscriber.transcribe(sttConfig, wav).trim()
    }
    SpeechEngineType.LOCAL -> speechInput.localEngine.transcribe(sttConfig, floatSamples).trim()
    SpeechEngineType.SYSTEM -> ""
}

/**
 * One-shot transcription of the live barge-in probe window. Returns an empty string when the
 * engine has no utterance in progress, the recognizer is unavailable, or the request fails: the
 * probe only ever decides whether to commit early, and a failed probe must stay a resume.
 */
internal suspend fun transcribeProbeWindow(
    engine: DuplexVoiceEngine?,
    sttConfig: SpeechRecognitionConfig?,
    speechInput: SpeechInputController,
    windowMs: Long,
): String {
    if (engine == null || sttConfig == null) return ""
    if (sttConfig.type == SpeechEngineType.SYSTEM) return ""
    val samples = engine.recentUtteranceSamples(windowMs) ?: return ""
    if (samples.isEmpty()) return ""
    return try {
        val pcm = withContext(Dispatchers.Default) { floatSamplesToPcm16(samples) }
        transcribeVoiceUtterance(sttConfig, speechInput, pcm, samples)
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        DebugLog.w("VoiceChatController", "Barge-in probe transcription failed", t)
        ""
    }
}

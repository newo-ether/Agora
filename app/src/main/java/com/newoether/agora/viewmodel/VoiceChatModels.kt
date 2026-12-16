package com.newoether.agora.viewmodel

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.FileProvider
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.CitationPolicy
import com.newoether.agora.model.SelectedAttachment
import com.newoether.agora.model.toCitationRecord
import com.newoether.agora.speech.CloudSpeechTranscriber
import com.newoether.agora.speech.LiveVisionMode
import com.newoether.agora.speech.VoiceCallInputRoute
import com.newoether.agora.speech.VoiceCallOutputRoute
import com.newoether.agora.speech.VoiceSpectrumAnalyzer
import com.newoether.agora.speech.encodeWav
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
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

/** Finer sub-states of one captured voice turn, surfaced in the developer phase label. */
enum class VoiceTurnDetail {
    /** The end-of-turn detector captured a complete sentence; transcription is running. */
    TRANSCRIBING,
    /** The transcript is being submitted as a conversation message. */
    SUBMITTING,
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
    val turnDetail: VoiceTurnDetail? = null,
) {
    val isConnecting: Boolean get() = phase == VoiceChatPhase.CONNECTING
    val isActive: Boolean get() = phase != VoiceChatPhase.IDLE && phase != VoiceChatPhase.CONNECTING
    val isSessionOpen: Boolean get() = phase != VoiceChatPhase.IDLE
}

/** Provides the ViewModel-scoped [VoiceChatController] to the composer and overlays. */
val LocalVoiceChat = staticCompositionLocalOf<VoiceChatController?> { null }

/** UI state for the in-call audio device switcher shown in the chat top bar. */
internal data class VoiceAudioDeviceState(
    val outputRoute: VoiceCallOutputRoute = VoiceCallOutputRoute.AUTO,
    val inputRoute: VoiceCallInputRoute = VoiceCallInputRoute.AUTO,
    val bluetoothConnected: Boolean = false,
    val headsetConnected: Boolean = false,
)

internal fun synthesizeVoiceBarsFromLevel(level: Float): List<Float> {
    val clamped = level.coerceIn(0f, 1f)
    val weights = floatArrayOf(0.45f, 0.72f, 0.92f, 1.0f, 0.92f, 0.72f, 0.45f)
    return weights.map { (clamped * it).coerceIn(0f, 1f) }
}

// Provider annotations can arrive several sentences after their Markdown wrappers.
// Never let a provisional label advance the chunker's offset into the cleaned text.
private val sourceLinkStart = Regex("""\(\[([^\]\r\n]+)]\((https?://)""", RegexOption.IGNORE_CASE)

internal fun extractSpeakableMarkdown(message: ChatMessage, settled: Boolean): String {
    val answerSegments = message.segments
        ?.filter { it.type == "answer" && it.content.isNotBlank() }
        ?.joinToString("\n\n") { it.content }
    val markdown = answerSegments?.takeIf { it.isNotBlank() } ?: message.text
    if ("([" !in markdown) return markdown
    val urls = message.segments.orEmpty().mapNotNull { it.toCitationRecord()?.url }.toSet()
    return buildString {
        var copied = 0
        for (match in sourceLinkStart.findAll(markdown)) {
            val start = match.range.first
            if (start < copied) continue
            val target = match.groups[2]!!.range.first
            val end = sourceLinkEnd(markdown, target)
            if (end < 0) continue
            // A stopped response may end before the outer closing parenthesis.
            val partial = end >= markdown.lastIndex
            if (partial && !settled) {
                append(markdown, copied, start)
                return@buildString
            }
            if (!partial && markdown[end + 1] != ')') continue
            val url = CitationPolicy.safeHttpUrl(markdown.substring(target, end)) ?: continue
            val host = URI(url).host.removePrefix("www.")
            val title = match.groupValues[1].trim().lowercase().removePrefix("www.")
            val source = url in urls || title == host || title == url.lowercase() ||
                url.contains("utm_source=chatgpt.com", ignoreCase = true)
            if (!source && settled) continue
            append(markdown, copied, start)
            // A descriptive parenthesized link could still be ordinary prose. Preserve its
            // position until an annotation arrives or the row settles without one.
            if (!source || partial) return@buildString
            copied = end + 2
        }
        append(markdown, copied, markdown.length)
    }
}

// Return the destination's closing parenthesis, the current end for a partial URL,
// or -1 for text that cannot be a source target.
private fun sourceLinkEnd(markdown: String, target: Int): Int {
    var depth = 0
    for (i in target until markdown.length) {
        val ch = markdown[i]
        if (ch.isWhitespace() || i - target > CitationPolicy.MAX_URL_CHARS) return -1
        if (ch == '(') depth++
        if (ch == ')') {
            if (depth == 0) return i
            depth--
        }
    }
    return markdown.length
}

/** Citation metadata is appended after the live answer and never closes its speech stream. */
internal fun speakableTailClosed(message: ChatMessage): Boolean {
    val tail = message.segments?.lastOrNull {
        it.type == "tool" || it.type == "thought" || (it.type == "answer" && it.content.isNotBlank())
    }
    return tail?.type == "tool" || tail?.type == "thought"
}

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
 * Prepared content for one voice turn: the composer draft's existing attachment IDs (they ride
 * through the normal draft pipeline) plus the latest live camera/screen frame, built ready-to-send
 * so it joins the message without ever entering the draft (no composer chip flash before submit).
 */
internal data class VoiceTurnPreparation(
    val draftAttachmentIds: List<String>,
    val frame: SelectedAttachment?,
) {
    /** Deletes the persisted frame file when the turn's submission did not go through. */
    fun discardFrame() {
        frame?.localPath?.let { path -> runCatching { File(path).delete() } }
    }
}

/**
 * Persists the latest live camera/screen snapshot (if any) as a send-ready attachment and reads the
 * composer draft's existing attachment IDs for [ownerId]. The frame is never imported into the
 * draft; it rides alongside the message inline.
 */
internal suspend fun prepareVoiceTurnAttachments(
    appContext: Context,
    composer: ConversationComposerController,
    ownerId: String,
    frameJpeg: ByteArray?,
): VoiceTurnPreparation {
    var frameFile: File? = null
    return try {
        composer.load(ownerId)
        try {
            var frame: SelectedAttachment? = null
            if (frameJpeg != null && frameJpeg.isNotEmpty()) {
                val saved = persistLiveVisionFrame(appContext, frameJpeg)
                frameFile = saved
                if (saved != null) {
                    frame = runCatching {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeFile(saved.absolutePath, bounds)
                        SelectedAttachment(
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
                            pixelWidth = bounds.outWidth.takeIf { it > 0 },
                            pixelHeight = bounds.outHeight.takeIf { it > 0 },
                        )
                    }.onFailure {
                        runCatching { saved.delete() }
                        frameFile = null
                    }.getOrNull()
                }
            }
            VoiceTurnPreparation(
                draftAttachmentIds = composer.state(ownerId).value.attachments
                    .map(SelectedAttachment::localId),
                frame = frame,
            )
        } finally {
            withContext(NonCancellable) { composer.release(ownerId) }
        }
    } catch (e: CancellationException) {
        frameFile?.let { runCatching { it.delete() } }
        throw e
    } catch (t: Throwable) {
        DebugLog.w("VoiceChatController", "Failed to prepare composer attachments for voice turn", t)
        frameFile?.let { runCatching { it.delete() } }
        VoiceTurnPreparation(emptyList(), null)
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

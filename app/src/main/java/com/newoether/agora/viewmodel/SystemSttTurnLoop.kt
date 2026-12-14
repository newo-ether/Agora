package com.newoether.agora.viewmodel

import android.content.Context
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.speech.SpeechRecognitionException
import com.newoether.agora.speech.SystemSpeechRecognizerSession
import com.newoether.agora.speech.VoiceBargeInClassifier
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Turn loop for Android's built-in SpeechRecognizer, which owns the microphone and cannot stream
 * raw PCM to Silero VAD, so voice chat falls back to listening for one natural turn at a time.
 *
 * Lives outside [VoiceChatController] to keep that file inside the repository's 800-line budget.
 */
internal class SystemSttTurnLoop(
    private val context: Context,
    private val config: SpeechRecognitionConfig,
    private val sessionActive: () -> Boolean,
    private val isMuted: () -> Boolean,
    private val isBusy: () -> Boolean,
    private val onStart: () -> Unit,
    private val onEnd: () -> Unit,
    private val onIdle: () -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onSubmit: suspend (String) -> Unit,
    private val onSession: (SystemSpeechRecognizerSession?) -> Unit,
) {
    suspend fun run() {
        while (currentCoroutineContext().isActive && sessionActive()) {
            if (isMuted() || isBusy()) {
                delay(IDLE_POLL_MS)
                continue
            }
            val session = SystemSpeechRecognizerSession(context, config) { level ->
                if (sessionActive() && !isMuted()) onLevel(level)
            }
            onSession(session)
            try {
                val transcript = session.recognizeTurn(
                    { if (sessionActive() && !isMuted() && !isBusy()) onStart() },
                    { if (sessionActive() && !isMuted() && !isBusy()) onEnd() },
                )
                onSession(null)
                if (!sessionActive()) break
                if (VoiceBargeInClassifier.isSpeech(transcript) && !isMuted() && !isBusy()) {
                    onSubmit(transcript)
                } else {
                    onIdle()
                    delay(200L)
                }
            } catch (e: CancellationException) {
                session.cancel()
                throw e
            } catch (e: SpeechRecognitionException) {
                session.cancel()
                onSession(null)
                if (sessionActive()) onIdle()
                delay(400L)
            } catch (t: Throwable) {
                session.cancel()
                onSession(null)
                DebugLog.w(TAG, "System STT turn error", t)
                if (sessionActive()) onIdle()
                delay(500L)
            }
        }
    }

    private companion object {
        const val TAG = "SystemSttTurnLoop"
        const val IDLE_POLL_MS = 180L
    }
}

package com.newoether.agora.viewmodel

import android.content.Context
import com.newoether.agora.speech.PcmAudioPlayer
import com.newoether.agora.speech.VoiceSpectrumAnalyzer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The short tone that marks an established Voice Chat call.
 *
 * It runs on its own communication-mode [PcmAudioPlayer] and reports playback through [onActive], so
 * the same VAD gate that covers a reply covers those ~140 ms too. Only a session that actually
 * connects calls [play]; restoring the app or switching conversations never re-enters it.
 */
internal class VoiceChatConnectChime(
    context: Context,
    private val scope: CoroutineScope,
    private val onActive: (Boolean) -> Unit,
) {
    private val player = PcmAudioPlayer(context.applicationContext, communicationMode = true)
    private var job: Job? = null

    /** Plays the tone once; [stillConnected] decides whether the end may touch the live flags. */
    fun play(stillConnected: () -> Boolean) {
        job?.cancel()
        val pcm = VoiceSpectrumAnalyzer.generateThinkingChimePcm16(SAMPLE_RATE)
        job = scope.launch {
            onActive(true)
            try {
                withContext(Dispatchers.IO) {
                    player.reset()
                    player.writePcm16(pcm, sampleRate = SAMPLE_RATE)
                    player.finishAndRelease()
                }
            } finally {
                if (stillConnected()) onActive(false)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        player.stopNow()
    }

    private companion object {
        const val SAMPLE_RATE = 24_000
    }
}

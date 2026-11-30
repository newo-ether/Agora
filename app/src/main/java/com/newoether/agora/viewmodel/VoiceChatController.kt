package com.newoether.agora.viewmodel

import android.content.Context
import android.content.Intent
import androidx.camera.core.ImageProxy
import com.newoether.agora.R
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.speech.BargeInAction
import com.newoether.agora.speech.BargeInCoordinator
import com.newoether.agora.speech.DuplexVoiceEngine
import com.newoether.agora.speech.DuplexVoiceListener
import com.newoether.agora.speech.LatencyFiller
import com.newoether.agora.speech.LiveVisionController
import com.newoether.agora.speech.LiveVisionMode
import com.newoether.agora.speech.StreamingTtsChunker
import com.newoether.agora.speech.StreamingTtsPipeline
import com.newoether.agora.speech.SystemSpeechRecognizerSession
import com.newoether.agora.speech.VoiceBargeInClassifier
import com.newoether.agora.speech.VoiceSpectrumAnalyzer
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Orchestrates full-duplex Voice Chat inside Agora:
 * - Full-duplex audio + hardware AEC/NS + frame-level Silero VAD + Smart Turn v3.2 endpointing
 *   ([DuplexVoiceEngine]) for Cloud and Local STT engines, with a graceful turn-based fallback on
 *   Android's [SystemSpeechRecognizerSession] when System STT is selected.
 * - Reversible barge-in ([BargeInCoordinator]): speech over the reply only pauses playback and
 *   queues text. A short probe transcription, or the full utterance, decides whether that hold
 *   becomes a real cutoff; everything else resumes, and a 4 s watchdog caps the hold.
 * - Low-latency streaming TTS ([StreamingTtsPipeline] + [StreamingTtsChunker]) fed directly from
 *   the live assistant message stream, plus a gentle thinking chime after 1.2 s of silence.
 * - Live camera / screen sharing ([LiveVisionController]) that automatically snapshots the latest
 *   frame and attaches it right when the user finishes speaking.
 */
class VoiceChatController internal constructor(
    context: Context,
    private val scope: CoroutineScope,
    private val speechInput: SpeechInputController,
    private val speechOutput: SpeechOutputController,
    private val composer: ConversationComposerController,
    private val composerSubmission: ConversationComposerSubmissionController,
    private val currentConversationId: StateFlow<String?>,
    private val messages: StateFlow<List<ChatMessage>>,
    private val isLoading: StateFlow<Boolean>,
    private val stopGeneration: () -> Unit,
    private val emitSnackbar: (String) -> Unit,
    val callPreferences: VoiceCallPreferences,
    /** App-language setting, used as the filler's second language choice. */
    private val appLanguage: () -> String = { "system" },
) {
    private val appContext = context.applicationContext
    private val micSpectrum = VoiceSpectrumAnalyzer()
    private val ttsSpectrum = VoiceSpectrumAnalyzer()
    private val liveVision = LiveVisionController(appContext)
    private val chunker = StreamingTtsChunker()

    /** True only when both STT and TTS are enabled and have a runnable active configuration. */
    val isAvailable: StateFlow<Boolean> = combine(
        speechInput.settings,
        speechOutput.settings,
        speechInput.localModels.status,
        speechOutput.localModels.status,
    ) { stt, tts, _, _ ->
        speechInput.isReady(stt) && speechOutput.isReady(tts)
    }.stateIn(scope, SharingStarted.Eagerly, false)

    private val _uiState = MutableStateFlow(VoiceChatUiState())
    val uiState: StateFlow<VoiceChatUiState> = _uiState.asStateFlow()

    private val ttsPipeline = StreamingTtsPipeline(
        context = appContext,
        localEngine = speechOutput.localEngine,
        systemEngine = speechOutput.systemEngine,
        scope = scope,
        spectrumAnalyzer = ttsSpectrum,
        onSpectrum = { bars ->
            val phase = _uiState.value.phase
            if (phase == VoiceChatPhase.AI_SPEAKING || phase == VoiceChatPhase.THINKING) {
                _uiState.update { it.copy(spectrumBars = bars) }
            }
        },
        onSpeakingChanged = { speaking ->
            handleTtsSpeakingChanged(speaking)
        },
        onError = { detail ->
            emitSnackbar(appContext.getString(R.string.tts_failed, detail))
        },
    )

    /** Speaks one short line into its own track while waiting for the reply's first word. */
    private val latencyFiller = LatencyFiller(appContext, speechOutput.localEngine, scope) { playing ->
        fillerAudioActive = playing
        refreshAiPlaybackActive()
    }

    /** Reversible barge-in: speech only holds playback until it proves substantive. */
    private val bargeIn = BargeInCoordinator(
        scope = scope,
        suspendPlayback = { ttsPipeline.suspendPlayback() },
        resumePlayback = { ttsPipeline.resumePlayback() },
        commitStop = { silenceAssistant() },
        holdOffBargeIn = { ms -> duplexEngine?.holdOffBargeIn(ms) },
        probeTranscript = {
            transcribeProbeWindow(
                engine = duplexEngine,
                sttConfig = speechInput.settings.value.active,
                speechInput = speechInput,
                windowMs = BargeInCoordinator.PROBE_WINDOW_MS,
            )
        },
    )

    private val sessionSeq = AtomicInteger(0)
    private var duplexEngine: DuplexVoiceEngine? = null

    /** Reply audio and filler audio share one VAD gate, so neither can clear the other's flag. */
    @Volatile private var replyAudioActive = false
    @Volatile private var fillerAudioActive = false

    private fun refreshAiPlaybackActive() {
        duplexEngine?.setAiPlaybackActive(replyAudioActive || fillerAudioActive)
    }

    private var systemSttJob: Job? = null
    private var systemSttSession: SystemSpeechRecognizerSession? = null
    private var startJob: Job? = null
    private var observerJob: Job? = null
    private var visionSyncJob: Job? = null
    private var transcribeJob: Job? = null
    private var thinkingChimeJob: Job? = null

    // Per-turn runtime coordination (accessed on main / synchronized carefully).
    private val turnLock = Any()
    private var speechStartedDuringAi = false
    private var hardInterruptedCurrentTurn = false

    /** Reads every answer row of the current turn aloud, ignoring everything that is not one. */
    private val speechQueue = VoiceChatSpeechQueue(chunker)
    private var firstAssistantTextSeen = false
    private var currentTurnCutExcerpt: String? = null
    private val usingSystemStt = AtomicBoolean(false)

    init {
        com.newoether.agora.speech.VoiceCallService.bind(appContext, scope, uiState, { stop() }, { toggleMute() })
        visionSyncJob = startVoiceVisionSync(scope, liveVision, _uiState)
    }

    /**
     * Supplies the live voice-call system prompt addendum (and barge-in cutNote when applicable)
     * to [GenerationRequestBuilder] for the conversation currently in a voice call.
     */
    internal fun extraSystemPromptFor(conversationId: String): String? {
        val state = _uiState.value
        if (!state.isSessionOpen) return null
        val bound = state.boundOwnerId ?: return null
        if (bound != NEW_CHAT_WORKSPACE_ID && bound != conversationId) return null
        val cut = synchronized(turnLock) { currentTurnCutExcerpt }
        return VoiceBargeInClassifier.buildVoiceCallSystemAddendum(cut)
    }

    /**
     * Starts a Voice Chat session for [ownerId]. Caller must already hold `RECORD_AUDIO`.
     * Transitions immediately to [VoiceChatPhase.CONNECTING] so the UI can show the loading
     * spinner while hardware AEC, Silero VAD, and Smart Turn v3.2 initialize off-main.
     */
    fun start(ownerId: String): Boolean {
        if (!isAvailable.value) {
            emitSnackbar(appContext.getString(R.string.voice_chat_not_ready))
            return false
        }
        if (_uiState.value.isSessionOpen) return false

        val sttSettings = speechInput.settings.value
        val sttConfig = sttSettings.active ?: return false
        val ttsConfig = speechOutput.settings.value.active ?: return false

        speechInput.cancelAll("voice-chat-start")
        speechOutput.stop()

        val mySession = sessionSeq.incrementAndGet()
        resetTurnTracking()
        micSpectrum.reset()
        ttsSpectrum.reset()
        _uiState.value = VoiceChatUiState(
            phase = VoiceChatPhase.CONNECTING,
            isMuted = false,
            spectrumBars = List(VoiceSpectrumAnalyzer.DEFAULT_BAR_COUNT) { 0f },
            liveVisionMode = LiveVisionMode.OFF,
            boundOwnerId = ownerId,
        )

        startJob?.cancel()
        startJob = scope.launch {
            try {
                if (sttConfig.type == SpeechEngineType.SYSTEM) {
                    usingSystemStt.set(true)
                    withContext(Dispatchers.Default) {
                        // Brief readiness yield so CONNECTING spinner renders smoothly.
                        delay(160L)
                    }
                    if (sessionSeq.get() != mySession) return@launch
                    _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
                    startSessionObservers(mySession)
                    launchSystemSttLoop(mySession, sttConfig)
                } else {
                    usingSystemStt.set(false)
                    if (sttConfig.type == SpeechEngineType.LOCAL) {
                        speechInput.localEngine.requireReady(sttConfig)
                    }
                    val engine = DuplexVoiceEngine(
                        context = appContext,
                        inputDevice = sttSettings.inputDevice,
                        spectrumAnalyzer = micSpectrum,
                        listener = createDuplexListener(mySession),
                        endOfTurnDelay = callPreferences.settings.value.endOfTurnDelay,
                    )
                    withContext(Dispatchers.IO) {
                        engine.start()
                    }
                    if (sessionSeq.get() != mySession) {
                        withContext(NonCancellable + Dispatchers.IO) { engine.stop() }
                        return@launch
                    }
                    duplexEngine = engine
                    applyLiveCallSettings(callPreferences.settings.value)
                    _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
                    startSessionObservers(mySession)
                }
                DebugLog.voiceStage("session started stt=${sttConfig.type} tts=${ttsConfig.type}")
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                DebugLog.e(TAG, "Voice Chat failed to start", t)
                if (sessionSeq.get() == mySession) {
                    stopInternal(emitStopReason = null)
                    val detail = t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName
                    emitSnackbar(appContext.getString(R.string.voice_chat_start_failed, detail))
                }
            }
        }
        return true
    }

    fun toggleMute() {
        val current = _uiState.value
        if (!current.isActive) return
        val nextMuted = !current.isMuted
        _uiState.update {
            it.copy(
                isMuted = nextMuted,
                spectrumBars = if (nextMuted && it.phase != VoiceChatPhase.AI_SPEAKING) {
                    List(VoiceSpectrumAnalyzer.DEFAULT_BAR_COUNT) { 0f }
                } else {
                    it.spectrumBars
                },
            )
        }
        duplexEngine?.setMuted(nextMuted)
        if (nextMuted && usingSystemStt.get()) {
            systemSttSession?.cancel()
            systemSttSession = null
        }
    }

    fun enableLiveCamera(front: Boolean = false) {
        if (_uiState.value.isSessionOpen) liveVision.enableCamera(front)
    }

    fun toggleCameraFacing() {
        if (_uiState.value.isSessionOpen) liveVision.toggleCameraFacing()
    }

    fun startScreenShare(resultCode: Int, data: Intent) {
        if (_uiState.value.isSessionOpen) liveVision.startScreenShare(resultCode, data)
    }

    fun stopLiveVision() = liveVision.stop()

    /** Feeds the latest CameraX analysis frame into [LiveVisionController]. */
    fun onCameraAnalysisFrame(image: ImageProxy) = liveVision.updateCameraFrame(image)

    fun reportPermissionDenied() =
        emitSnackbar(appContext.getString(R.string.speech_input_permission_denied))

    fun reportCameraPermissionDenied() =
        emitSnackbar(appContext.getString(R.string.voice_chat_camera_permission_denied))

    fun stop() = stopInternal(emitStopReason = null)

    fun release() {
        stopInternal(emitStopReason = null)
        visionSyncJob?.cancel()
        visionSyncJob = null
    }

    private fun stopInternal(emitStopReason: String?) {
        sessionSeq.incrementAndGet()
        startJob?.cancel()
        startJob = null
        observerJob?.cancel()
        observerJob = null
        transcribeJob?.cancel()
        transcribeJob = null
        thinkingChimeJob?.cancel()
        thinkingChimeJob = null
        systemSttJob?.cancel()
        systemSttJob = null
        systemSttSession?.cancel()
        systemSttSession = null

        val engine = duplexEngine
        duplexEngine = null
        if (engine != null) {
            scope.launch(Dispatchers.IO) {
                runCatching { engine.stop() }
            }
        }
        ttsPipeline.stopNow()
        latencyFiller.cancel()
        liveVision.stop()
        resetTurnTracking()
        micSpectrum.reset()
        ttsSpectrum.reset()
        usingSystemStt.set(false)
        _uiState.value = VoiceChatUiState()
        if (!emitStopReason.isNullOrBlank()) {
            emitSnackbar(emitStopReason)
        }
    }

    private fun resetTurnTracking() {
        synchronized(turnLock) {
            speechStartedDuringAi = false
            hardInterruptedCurrentTurn = false
            firstAssistantTextSeen = false
            currentTurnCutExcerpt = null
            speechQueue.clear()
        }
        bargeIn.reset()
    }

    private fun createDuplexListener(mySession: Int): DuplexVoiceListener = object : DuplexVoiceListener {
        override fun onSpectrum(bars: List<Float>) {
            if (sessionSeq.get() != mySession) return
            val state = _uiState.value
            if (state.isMuted) return
            if (state.phase == VoiceChatPhase.LISTENING || state.phase == VoiceChatPhase.USER_SPEAKING) {
                _uiState.update { it.copy(spectrumBars = bars) }
            }
        }

        override fun onSpeechStart() {
            if (sessionSeq.get() != mySession) return
            scope.launch(Dispatchers.Main.immediate) {
                if (sessionSeq.get() != mySession || _uiState.value.isMuted) return@launch
                val currentPhase = _uiState.value.phase
                val aiBusy = currentPhase == VoiceChatPhase.AI_SPEAKING ||
                    currentPhase == VoiceChatPhase.THINKING ||
                    ttsPipeline.isSpeaking ||
                    isLoading.value
                synchronized(turnLock) {
                    speechStartedDuringAi = aiBusy
                    hardInterruptedCurrentTurn = false
                }
                if (aiBusy) {
                    // Stage 1 barge-in: duck and hold playback in place so nothing is lost yet.
                    ttsPipeline.duck()
                    latencyFiller.cancel()
                    bargeIn.beginHold()
                }
                _uiState.update { it.copy(phase = VoiceChatPhase.USER_SPEAKING) }
            }
        }

        override fun onHardBargeIn() {
            if (sessionSeq.get() != mySession) return
            scope.launch(Dispatchers.Main.immediate) {
                if (sessionSeq.get() != mySession) return@launch
                // 500 ms of net speech: transcribe the opening now instead of waiting for the turn to end.
                bargeIn.startProbe()
            }
        }

        override fun onUtteranceReady(
            pcm16Le: ByteArray,
            floatSamples: FloatArray,
            speechDurationMs: Long,
        ) {
            if (sessionSeq.get() != mySession) return
            transcribeJob?.cancel()
            transcribeJob = scope.launch {
                handleCapturedUtterance(mySession, pcm16Le, floatSamples, speechDurationMs)
            }
        }

        override fun onFatalError(error: Throwable) {
            if (sessionSeq.get() != mySession) return
            scope.launch(Dispatchers.Main.immediate) {
                if (sessionSeq.get() != mySession) return@launch
                val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
                stopInternal(appContext.getString(R.string.voice_chat_audio_error, detail))
            }
        }
    }

    private suspend fun handleCapturedUtterance(
        mySession: Int,
        pcm16Le: ByteArray,
        floatSamples: FloatArray,
        speechDurationMs: Long,
    ) {
        val sttConfig = speechInput.settings.value.active
        if (sttConfig == null || sessionSeq.get() != mySession) {
            DebugLog.voiceStage("utterance dropped config=${sttConfig != null}")
            bargeIn.resumeFromHold("no recognizer")
            restorePhaseAfterNoSend(mySession)
            return
        }
        val (wasDuringAi, alreadyHardCut) = synchronized(turnLock) { speechStartedDuringAi to hardInterruptedCurrentTurn }
        // The whole utterance outranks the probe: drop any verdict still in flight.
        bargeIn.cancelProbe()

        if (speechDurationMs < 220L) {
            if (wasDuringAi && !alreadyHardCut) bargeIn.resumeFromHold("too short ${speechDurationMs}ms")
            restorePhaseAfterNoSend(mySession)
            return
        }

        val transcript = try {
            transcribeVoiceUtterance(sttConfig, speechInput, pcm16Le, floatSamples)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            DebugLog.w(TAG, "Voice Chat STT failed", e)
            if (sessionSeq.get() == mySession) {
                val detail = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                emitSnackbar(appContext.getString(R.string.speech_input_failed, detail))
                if (wasDuringAi && !alreadyHardCut) bargeIn.resumeFromHold("STT failed")
                restorePhaseAfterNoSend(mySession)
            }
            return
        }

        if (sessionSeq.get() != mySession) return
        DebugLog.voiceStage("utterance speech=${speechDurationMs}ms chars=${transcript.length} duringAi=$wasDuringAi hardCut=$alreadyHardCut")

        if (wasDuringAi && !alreadyHardCut) {
            val action = VoiceBargeInClassifier.classify(transcript, speechDurationMs)
            DebugLog.voiceStage("barge-in $action")
            when (action) {
                BargeInAction.RESUME -> {
                    bargeIn.resumeFromHold("backchannel or empty")
                    restorePhaseAfterNoSend(mySession)
                    return
                }
                BargeInAction.STOP_ONLY -> {
                    bargeIn.commitHold("stop cue")
                    _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
                    return
                }
                BargeInAction.INTERRUPT_AND_SEND -> {
                    bargeIn.commitHold("interrupt")
                    if (transcript.isNotBlank()) {
                        submitVoiceTurn(mySession, transcript)
                    } else {
                        _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
                    }
                    return
                }
            }
        }

        if (transcript.isBlank()) {
            restorePhaseAfterNoSend(mySession)
            return
        }
        submitVoiceTurn(mySession, transcript)
    }

    /** Barge-in: stops reading the current reply aloud. Generation keeps going; only sending a new turn stops it. */
    private fun silenceAssistant() {
        thinkingChimeJob?.cancel()
        thinkingChimeJob = null
        latencyFiller.cancel()
        synchronized(turnLock) {
            hardInterruptedCurrentTurn = true
            val excerpt = chunker.spokenExcerpt()
            if (excerpt.isNotEmpty()) {
                currentTurnCutExcerpt = excerpt
            }
            speechQueue.stopReading()
        }
        ttsPipeline.stopNow()
        replyAudioActive = false
        fillerAudioActive = false
        refreshAiPlaybackActive()
    }

    private fun restorePhaseAfterNoSend(mySession: Int) {
        if (sessionSeq.get() != mySession) return
        val nextPhase = when {
            ttsPipeline.isSpeaking -> VoiceChatPhase.AI_SPEAKING
            isLoading.value -> VoiceChatPhase.THINKING
            else -> VoiceChatPhase.LISTENING
        }
        _uiState.update { it.copy(phase = nextPhase) }
    }

    private suspend fun submitVoiceTurn(
        mySession: Int,
        transcript: String,
    ) {
        if (sessionSeq.get() != mySession) return
        if (isLoading.value) {
            // Sending a new turn is what interrupts the previous generation.
            stopGeneration()
            withTimeoutOrNull(1_500L) { isLoading.first { !it } }
        }
        if (sessionSeq.get() != mySession) return

        val ownerId = currentConversationId.value ?: NEW_CHAT_WORKSPACE_ID
        val frameJpeg = liveVision.captureLatestFrameJpeg()
        val attachmentIds = prepareVoiceTurnAttachments(
            appContext = appContext,
            composer = composer,
            ownerId = ownerId,
            frameJpeg = frameJpeg,
        )

        if (sessionSeq.get() != mySession) return

        val ttsConfig = speechOutput.settings.value.active
        val lastAssistantId = messages.value.lastOrNull { it.isSpeakableAssistantRow() }?.id
        synchronized(turnLock) {
            speechStartedDuringAi = false
            hardInterruptedCurrentTurn = false
            speechQueue.beginTurn(lastAssistantId)
        }
        bargeIn.reset()
        firstAssistantTextSeen = false
        val accepted = composerSubmission.submit(
            ownerId = ownerId,
            text = transcript,
            attachmentIds = attachmentIds,
        )
        if (!accepted) {
            synchronized(turnLock) { speechQueue.abandon() }
            _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
            return
        }

        _uiState.update { it.copy(phase = VoiceChatPhase.THINKING) }
        if (ttsConfig != null) {
            ttsPipeline.startTurn(ttsConfig)
            // One short line if the reply stays silent past 800 ms; dropping it the moment any
            // reply text or audio arrives.
            val sttLanguage = speechInput.settings.value.active?.language
            latencyFiller.startAfter(
                ttsConfig,
                LatencyFiller.resolveLanguageTag(sttLanguage, appLanguage()),
            ) {
                sessionSeq.get() == mySession &&
                    callPreferences.settings.value.thinkingFiller &&
                    _uiState.value.phase == VoiceChatPhase.THINKING &&
                    !ttsPipeline.isSpeaking &&
                    !firstAssistantTextSeen
            }
        }
        scheduleThinkingChime(mySession)
    }

    private fun scheduleThinkingChime(mySession: Int) {
        thinkingChimeJob?.cancel()
        thinkingChimeJob = scope.launch {
            delay(THINKING_CHIME_DELAY_MS)
            if (sessionSeq.get() != mySession || !callPreferences.settings.value.thinkingChime) return@launch
            // The spoken filler already covers this wait, so the chime stays silent while it is on.
            if (callPreferences.settings.value.thinkingFiller) return@launch
            if (_uiState.value.phase == VoiceChatPhase.THINKING && !ttsPipeline.isSpeaking) {
                withContext(Dispatchers.IO) {
                    ttsPipeline.playThinkingChime()
                }
            }
        }
    }

    private fun startSessionObservers(mySession: Int) {
        observerJob?.cancel()
        observerJob = scope.launch {
            // 1. Track conversation migration (New Chat -> persisted conversationId) and auto-hangup on switch.
            launch {
                currentConversationId.collect { currentId ->
                    if (sessionSeq.get() != mySession) return@collect
                    val bound = _uiState.value.boundOwnerId ?: return@collect
                    if (bound == NEW_CHAT_WORKSPACE_ID && currentId != null) {
                        _uiState.update { it.copy(boundOwnerId = currentId) }
                    } else if (bound != NEW_CHAT_WORKSPACE_ID && currentId != bound) {
                        stopInternal(emitStopReason = null)
                    }
                }
            }

            // 2. Auto-stop if user disables STT/TTS or removes required models mid-call.
            launch {
                isAvailable.collect { available ->
                    if (sessionSeq.get() == mySession && !available && _uiState.value.isSessionOpen) {
                        stopInternal(appContext.getString(R.string.voice_chat_not_ready))
                    }
                }
            }

            // Barge-in toggles and sensitivity apply mid-call; end-of-turn delay applies next call.
            launch { callPreferences.settings.collect { applyLiveCallSettings(it) } }

            // 3. Stream assistant reply chunks into StreamingTtsPipeline.
            launch {
                combine(messages, isLoading) { msgList, loading -> msgList to loading }
                    .collect { (msgList, loading) ->
                        if (sessionSeq.get() != mySession) return@collect
                        processAssistantStreamUpdate(mySession, msgList, loading)
                    }
            }
        }
    }

    /**
     * Feeds the current turn's assistant rows into TTS. Non-assistant rows (task or loop prompts,
     * subagent receipts, tool results, errors) are invisible here: [VoiceChatSpeechQueue] never
     * tracks them, so they cannot interrupt, flush or reset reading. A settled row hands over to the
     * next answer row of the same turn instead of ending playback.
     */
    private fun processAssistantStreamUpdate(
        mySession: Int,
        msgList: List<ChatMessage>,
        loading: Boolean,
    ) {
        val update = synchronized(turnLock) { speechQueue.onUpdate(msgList, loading) }
        if (update.firstTextSeen) {
            // First text increment landed: the turn is alive, so no filler should start now.
            firstAssistantTextSeen = true
        }

        if (update.chunks.isNotEmpty()) {
            thinkingChimeJob?.cancel()
            thinkingChimeJob = null
            for (chunk in update.chunks) {
                ttsPipeline.enqueueChunk(chunk)
            }
        }
        if (update.finishInput) {
            thinkingChimeJob?.cancel()
            thinkingChimeJob = null
            latencyFiller.cancel()
            ttsPipeline.finishInput()
            if (!ttsPipeline.isSpeaking && sessionSeq.get() == mySession) {
                val cur = _uiState.value.phase
                if (cur == VoiceChatPhase.THINKING) {
                    _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
                }
            }
        }
        if (update.cleanlyFinished) {
            synchronized(turnLock) {
                // Previous cutNote has been consumed by this completed reply.
                currentTurnCutExcerpt = null
            }
        }
    }

    private fun applyLiveCallSettings(settings: com.newoether.agora.data.VoiceCallSettings) {
        duplexEngine?.apply { bargeInEnabled = settings.bargeInEnabled; bargeInSensitivity = settings.bargeInSensitivity }
    }

    private fun handleTtsSpeakingChanged(speaking: Boolean) {
        replyAudioActive = speaking
        refreshAiPlaybackActive()
        if (speaking) {
            thinkingChimeJob?.cancel()
            thinkingChimeJob = null
            // The reply's first audio block preempts the filler mid-word.
            latencyFiller.cancel()
            _uiState.update {
                if (it.isActive && it.phase != VoiceChatPhase.USER_SPEAKING) {
                    it.copy(phase = VoiceChatPhase.AI_SPEAKING)
                } else {
                    it
                }
            }
        } else {
            ttsSpectrum.reset()
            _uiState.update {
                if (it.phase == VoiceChatPhase.AI_SPEAKING) {
                    it.copy(
                        phase = if (isLoading.value) VoiceChatPhase.THINKING else VoiceChatPhase.LISTENING,
                        spectrumBars = List(VoiceSpectrumAnalyzer.DEFAULT_BAR_COUNT) { 0f },
                    )
                } else {
                    it
                }
            }
        }
    }

    private fun launchSystemSttLoop(mySession: Int, config: SpeechRecognitionConfig) {
        systemSttJob?.cancel()
        val loop = SystemSttTurnLoop(
            context = appContext,
            config = config,
            sessionActive = { sessionSeq.get() == mySession },
            isMuted = { _uiState.value.isMuted },
            isBusy = {
                val phase = _uiState.value.phase
                phase == VoiceChatPhase.AI_SPEAKING || phase == VoiceChatPhase.THINKING ||
                    ttsPipeline.isSpeaking || isLoading.value
            },
            onLevel = { level ->
                _uiState.update { it.copy(spectrumBars = synthesizeVoiceBarsFromLevel(level)) }
            },
            onSubmit = { transcript -> submitVoiceTurn(mySession, transcript) },
            onSession = { systemSttSession = it },
        )
        systemSttJob = scope.launch(Dispatchers.Main.immediate) { loop.run() }
    }

    private companion object {
        const val TAG = "VoiceChatController"
        const val THINKING_CHIME_DELAY_MS = 1_200L
    }
}

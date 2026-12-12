package com.newoether.agora.viewmodel

import android.content.Context
import android.content.Intent
import androidx.camera.core.ImageProxy
import com.newoether.agora.R
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.data.ThinkingSoundMode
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
import com.newoether.agora.speech.VoiceEngineSlot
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
        onError = { detail -> emitSnackbar(appContext.getString(R.string.tts_failed, detail)) },
        suspendBeforeFirstAudio = { latencyFiller.awaitFinished() },
    )

    /** Speaks one short line into its own track while waiting for the reply's first word. */
    private val latencyFiller = LatencyFiller(appContext, speechOutput.fillerAudio, scope) { playing ->
        fillerAudioActive = playing
        refreshAiPlaybackActive()
        if (playing) speechGate.markActive() else speechGate.settle()
    }

    /** Reversible barge-in: speech only holds playback until it proves substantive. */
    private val bargeIn = BargeInCoordinator(
        scope = scope,
        suspendPlayback = { ttsPipeline.suspendPlayback() },
        resumePlayback = { ttsPipeline.resumePlayback() },
        commitStop = { silenceAssistant() },
        holdOffBargeIn = { ms -> engineSlot.current()?.holdOffBargeIn(ms) },
        probeTranscript = {
            transcribeProbeWindow(
                engine = engineSlot.current(),
                sttConfig = speechInput.settings.value.active,
                speechInput = speechInput,
                windowMs = BargeInCoordinator.PROBE_WINDOW_MS,
            )
        },
    )

    private val sessionSeq = AtomicInteger(0)
    /** Owns the live engine so an exit still closes it after the ViewModel scope is cancelled. */
    private val engineSlot = VoiceEngineSlot<DuplexVoiceEngine>(DuplexVoiceEngine::release)
    internal val audioCoordinator = VoiceAudioDeviceCoordinator(appContext, engineSlot, _uiState, scope)

    /** Reply audio and filler audio share one VAD gate, so neither can clear the other's flag. */
    @Volatile private var replyAudioActive = false
    @Volatile private var fillerAudioActive = false

    private fun refreshAiPlaybackActive() {
        engineSlot.current()?.setAiPlaybackActive(replyAudioActive || fillerAudioActive)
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

    /** Reads every answer row the watermark has not covered, and only the main model's own rows. */
    private val speechQueue = VoiceChatSpeechQueue(chunker)
    /** Opens the queue again once the line has been quiet for 300 ms. */
    private val speechGate = AssistantSpeechGate(
        scope, quiet = ::assistantLineQuiet,
        onQuiet = { processAssistantStreamUpdate(sessionSeq.get(), messages.value, isLoading.value) },
    )
    /** The tone that marks an established call; it counts as reply audio so the VAD stays gated. */
    private val connectChime = VoiceChatConnectChime(appContext, scope) { active ->
        replyAudioActive = active
        refreshAiPlaybackActive()
        if (!active) speechGate.settle()
    }
    /** True while the pipeline holds a turn the queue has not put text into yet. */
    private var replyPipelineArmed = false
    /** True from the engine's speech onset to the end of that utterance. */
    @Volatile private var userSpeechActive = false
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
        audioCoordinator.begin()

        val previousStart = startJob
        startJob?.cancel()
        startJob = scope.launch {
            // A cancelled start may still be inside AudioRecord/ONNX init; serializing here keeps
            // the next call from racing it for the microphone.
            previousStart?.join()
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
                    // A previous hang-up may still be releasing the recorder; starting ahead of it
                    // would fail with "microphone busy" and leave the new engine unowned.
                    engineSlot.awaitTeardown()
                    if (sessionSeq.get() != mySession) return@launch
                    val engine = DuplexVoiceEngine(
                        context = appContext,
                        inputDevice = sttSettings.inputDevice,
                        spectrumAnalyzer = micSpectrum,
                        listener = createDuplexListener(mySession),
                        endOfTurnDelay = callPreferences.settings.value.endOfTurnDelay,
                        echoReference = ttsPipeline.playbackReference,
                    )
                    var live = false
                    try {
                        // AudioRecord and ONNX init cannot be interrupted, so a start cancelled mid-way
                        // still has to finish and hand the engine over for release.
                        withContext(NonCancellable + Dispatchers.IO) {
                            engine.start()
                        }
                        if (sessionSeq.get() != mySession) return@launch
                        engineSlot.attach(engine)
                        live = true
                        applyLiveCallSettings(callPreferences.settings.value)
                        _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
                        startSessionObservers(mySession)
                    } finally {
                        if (!live) engineSlot.discard(engine)
                    }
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
        engineSlot.current()?.setMuted(nextMuted)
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

    fun reportPermissionDenied() = emitSnackbar(appContext.getString(R.string.speech_input_permission_denied))

    fun reportCameraPermissionDenied() = emitSnackbar(appContext.getString(R.string.voice_chat_camera_permission_denied))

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
        connectChime.stop()
        systemSttJob?.cancel()
        systemSttJob = null
        systemSttSession?.cancel()
        systemSttSession = null

        engineSlot.detachAndRelease()
        ttsPipeline.stopNow()
        latencyFiller.cancel()
        liveVision.stop()
        resetTurnTracking()
        micSpectrum.reset()
        ttsSpectrum.reset()
        usingSystemStt.set(false)
        userSpeechActive = false
        replyAudioActive = false
        _uiState.value = VoiceChatUiState()
        audioCoordinator.end()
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
            speechGate.clear()
            replyPipelineArmed = false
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
                userSpeechActive = true
                speechGate.markActive()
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
                _uiState.update { it.copy(phase = VoiceChatPhase.USER_SPEAKING, turnDetail = null) }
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
            userSpeechActive = false
            speechGate.settle()
            _uiState.update { it.copy(turnDetail = VoiceTurnDetail.TRANSCRIBING) }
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
                    _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING, turnDetail = null) }
                    return
                }
                BargeInAction.INTERRUPT_AND_SEND -> {
                    bargeIn.commitHold("interrupt")
                    if (transcript.isNotBlank()) {
                        submitVoiceTurn(mySession, transcript)
                    } else {
                        _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING, turnDetail = null) }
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
        replyPipelineArmed = false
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
        _uiState.update { it.copy(phase = nextPhase, turnDetail = null) }
        speechGate.settle()
    }

    private suspend fun submitVoiceTurn(
        mySession: Int,
        transcript: String,
    ) {
        if (sessionSeq.get() != mySession) return
        _uiState.update { it.copy(turnDetail = VoiceTurnDetail.SUBMITTING) }
        if (isLoading.value) {
            // Sending a new turn is what interrupts the previous generation.
            stopGeneration()
            withTimeoutOrNull(1_500L) { isLoading.first { !it } }
        }
        if (sessionSeq.get() != mySession) return

        val ownerId = currentConversationId.value ?: NEW_CHAT_WORKSPACE_ID
        val frameJpeg = liveVision.captureLatestFrameJpeg()
        val prepared = prepareVoiceTurnAttachments(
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
            attachmentIds = prepared.draftAttachmentIds,
            inlineAttachments = listOfNotNull(prepared.frame),
        )
        if (!accepted) {
            prepared.discardFrame()
            synchronized(turnLock) { speechQueue.abandon() }
            _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING, turnDetail = null) }
            return
        }

        _uiState.update { it.copy(phase = VoiceChatPhase.THINKING, turnDetail = null) }
        if (ttsConfig != null) {
            armReplyPipeline()
            // One short line if the reply stays silent past the configured wait. Reply text only drops
            // it while it is still waiting; once it speaks, the reply waits for the line to finish.
            val sttLanguage = speechInput.settings.value.active?.language
            latencyFiller.startAfter(
                ttsConfig,
                callPreferences.waitingLineLanguageTag(sttLanguage, appLanguage()),
                callPreferences.settings.value.thinkingSoundDelayMs.toLong(),
            ) {
                sessionSeq.get() == mySession &&
                    callPreferences.settings.value.thinkingSound == ThinkingSoundMode.SENTENCE &&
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
            // The same configured wait as the spoken filler drives the tone.
            delay(callPreferences.settings.value.thinkingSoundDelayMs.toLong())
            // The three modes are exclusive by construction, so only CHIME reaches the tone.
            val mode = callPreferences.settings.value.thinkingSound
            if (sessionSeq.get() != mySession || mode != ThinkingSoundMode.CHIME) return@launch
            if (_uiState.value.phase == VoiceChatPhase.THINKING && !ttsPipeline.isSpeaking) {
                withContext(Dispatchers.IO) {
                    ttsPipeline.playThinkingChime()
                }
            }
        }
    }

    private fun startSessionObservers(mySession: Int) {
        observerJob?.cancel()
        synchronized(turnLock) { speechQueue.beginSession(messages.value) }
        connectChime.play { sessionSeq.get() == mySession }
        speechGate.settle()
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
     * Feeds every assistant row the watermark has not covered into TTS; tool results, subagent
     * receipts and task prompts are invisible here. Only a quiet line may start a stream.
     */
    private fun processAssistantStreamUpdate(
        mySession: Int,
        msgList: List<ChatMessage>,
        loading: Boolean,
    ) {
        if (sessionSeq.get() != mySession) return
        val update = synchronized(turnLock) { speechQueue.onUpdate(msgList, loading, speechGate.isOpen) }
        if (update.firstTextSeen) firstAssistantTextSeen = true

        if (update.chunks.isNotEmpty()) {
            thinkingChimeJob?.cancel()
            thinkingChimeJob = null
            if (!replyPipelineArmed) armReplyPipeline()
            update.chunks.forEach(ttsPipeline::enqueueChunk)
        }
        if (update.finishInput) {
            thinkingChimeJob?.cancel()
            thinkingChimeJob = null
            latencyFiller.dropPending()
            replyPipelineArmed = false
            ttsPipeline.finishInput()
            if (!ttsPipeline.isSpeaking && sessionSeq.get() == mySession &&
                _uiState.value.phase == VoiceChatPhase.THINKING
            ) {
                _uiState.update { it.copy(phase = VoiceChatPhase.LISTENING) }
            }
        }
        if (update.cleanlyFinished) {
            synchronized(turnLock) { currentTurnCutExcerpt = null }
        }
    }

    /** Opens a pipeline turn for whoever is about to speak: a submitted reply or a background one. */
    private fun armReplyPipeline() {
        ttsPipeline.startTurn(speechOutput.settings.value.active ?: return)
        replyPipelineArmed = true
    }

    /** Idle gate input: nothing of the call is talking, and the session is past CONNECTING. */
    private fun assistantLineQuiet(): Boolean {
        val state = _uiState.value
        if (!state.isActive || state.phase == VoiceChatPhase.USER_SPEAKING || userSpeechActive) return false
        return !ttsPipeline.isSpeaking && !replyAudioActive && !fillerAudioActive
    }

    private fun applyLiveCallSettings(settings: com.newoether.agora.data.VoiceCallSettings) {
        engineSlot.current()?.apply { bargeInEnabled = settings.bargeInEnabled; bargeInSensitivity = settings.bargeInSensitivity }
    }

    private fun handleTtsSpeakingChanged(speaking: Boolean) {
        replyAudioActive = speaking
        refreshAiPlaybackActive()
        if (speaking) {
            speechGate.markActive()
            thinkingChimeJob?.cancel()
            thinkingChimeJob = null
            _uiState.update {
                if (it.isActive && it.phase != VoiceChatPhase.USER_SPEAKING) it.copy(phase = VoiceChatPhase.AI_SPEAKING) else it
            }
        } else {
            ttsSpectrum.reset()
            speechGate.settle()
            // The turn is over, so a later row must be able to open a fresh one.
            replyPipelineArmed = false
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

    private companion object { const val TAG = "VoiceChatController" }
}

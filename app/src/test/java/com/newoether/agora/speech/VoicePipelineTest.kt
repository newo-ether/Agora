package com.newoether.agora.speech

import com.newoether.agora.ui.chat.bottombar.transcribingLevel
import com.newoether.agora.viewmodel.VoiceClip
import com.newoether.agora.viewmodel.VoiceTurnAssembler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoicePipelineTest {
    private val frame = ShortArray(512) { 1000 }
    private val clip = VoiceClip(ByteArray(8), FloatArray(4), 320)

    @Test fun ignoresNoiseStepsAndPlaybackEchoButKeepsSoftWords() {
        val gate = AdaptiveVoiceActivityDetector()
        val quiet = ShortArray(512) { 10 }
        repeat(20) { gate.process(quiet, false, speechProbability = 0.01f) }
        repeat(8) { assertFalse(gate.process(frame, false, speechProbability = 0.47f).voiced) }
        repeat(20) { assertFalse(gate.process(frame, false, speechProbability = 0.01f).voiced) }
        repeat(10) { gate.process(frame, false, speechProbability = 0.9f) }
        assertTrue(gate.process(frame, false, speechProbability = 0.8f).voiced)
        repeat(10) { assertFalse(gate.process(frame, true, -10f, 0.99f).voiced) }
    }

    @Test fun fallbackAndSteadySoftNoiseCannotForceAnEarlyOrInfinitePause() {
        val sm = StreamingVadStateMachine()
        repeat(8) { sm.onFrame(frame, true) }
        val events = (1..12).flatMap { sm.onFrame(frame, false) }
        val request = events.filterIsInstance<VadStepEvent.EvaluateSmartTurn>().single()
        sm.onSmartTurnResult(request.generation, SmartTurnResult(1f, true, fallback = true))
        repeat(37) { assertTrue(sm.onFrame(frame, false, softSpeechFrame = true).isEmpty()) }
        assertTrue(sm.onFrame(frame, false, softSpeechFrame = true).single() is VadStepEvent.UtteranceReady)
        assertEquals(0f, SmartTurnDetector.normalizeProbability(Float.NaN), 0f)
        assertEquals(0f, SmartTurnDetector.extractScalar(null), 0f)
    }

    @Test fun sustainedVoiceStillClosesAtTheAudioLimitIncludingPreRoll() {
        val sm = StreamingVadStateMachine(maxUtteranceMs = 1_280L)
        repeat(24) { sm.onFrame(frame, false) }
        val events = (1..18).flatMap { sm.onFrame(frame, true) }
        val ready = events.filterIsInstance<VadStepEvent.UtteranceReady>().single()
        assertEquals(40 * 512, ready.floatSamples.size)
        assertEquals(40 * 1024, ready.pcm16Le.size)
    }

    @Test fun weakAudioNeedsFullSilenceAndResumptionWinsOverSmartTurn() {
        val sm = StreamingVadStateMachine()
        repeat(8) { sm.onFrame(frame, true, speechProbability = 0.52f) }
        repeat(24) { assertTrue(sm.onFrame(frame, false, speechProbability = 0.01f).isEmpty()) }
        repeat(10) { sm.onFrame(frame, true, speechProbability = 0.93f) }
        val pause = (1..14).flatMap { sm.onFrame(frame, false, speechProbability = 0.01f) }
        val request = pause.filterIsInstance<VadStepEvent.EvaluateSmartTurn>().single()
        sm.onSmartTurnResult(request.generation, SmartTurnResult(0.99f, true))
        assertTrue(sm.onFrame(frame, true).none { it is VadStepEvent.UtteranceReady })
        assertTrue(sm.isSpeaking)
    }

    @Test fun continuationDuringRecognitionKeepsBothClipsAndOriginalPlaybackContext() = runTest {
        val first = CompletableDeferred<String>()
        val sent = mutableListOf<String>()
        var calls = 0
        val turns = VoiceTurnAssembler(this, { if (++calls == 1) first.await() else "后半句" }) {
                text, ms, duringAi, error ->
            assertNull(error)
            assertTrue(duringAi)
            assertEquals(640L, ms)
            sent += text
        }
        turns.begin(true)
        turns.end(clip)
        runCurrent()
        assertTrue(turns.begin(false))
        first.complete("前半句")
        runCurrent()
        assertTrue(sent.isEmpty())
        turns.end(clip)
        runCurrent()
        assertEquals(listOf("前半句\n后半句"), sent)
    }

    @Test fun mutedAndFailedOrTimedOutTurnsNeverSubmitFragments() = runTest {
        val sent = mutableListOf<String>()
        var failures = 0
        var calls = 0
        val turns = VoiceTurnAssembler(this, {
            when (++calls) {
                1 -> { delay(20); "muted" }
                2 -> "prefix"
                3 -> error("failed")
                4 -> { delay(70_000); "too late" }
                else -> "fresh"
            }
        }) { text, _, _, error ->
            if (error != null) failures++
            if (text.isNotBlank()) sent += text
        }
        fun speak() { turns.begin(false); turns.end(clip) }
        speak()
        runCurrent()
        turns.reset()
        speak()
        speak()
        runCurrent()
        speak()
        advanceTimeBy(65_000)
        speak()
        runCurrent()
        assertEquals(2, failures)
        assertEquals(listOf("fresh"), sent)
    }

    @Test fun systemTurnWaitsPastFourSecondsAndNeedsFinalResult() = runTest {
        var starts = 0
        var ends = 0
        val turn = SystemSttTurn({ starts++ }, { ends++ })
        val pending = async { turn.await() }
        turn.begin()
        advanceTimeBy(9_000)
        assertFalse(pending.isCompleted)
        turn.endpoint()
        turn.endpoint()
        turn.finish(" complete ")
        assertEquals("complete", pending.await())
        assertEquals(1, starts)
        assertEquals(1, ends)
        val stalled = SystemSttTurn({}, {})
        stalled.endpoint()
        assertEquals("", stalled.await())
        val direct = SystemSttTurn({}, {})
        direct.finish("final")
        assertEquals("final", direct.await())
    }

    @Test fun recognizerTagsAndPunctuationAreNotUserTurns() {
        for (text in listOf("...", "[BLANK_AUDIO]", "【音乐】", "(silence)", "[noise]")) {
            assertFalse(VoiceBargeInClassifier.isSpeech(text))
            assertEquals(BargeInAction.RESUME, VoiceBargeInClassifier.classify(text, 1000))
        }
        assertTrue(VoiceBargeInClassifier.isSpeech("音乐"))
        assertEquals(BargeInAction.STOP_ONLY, VoiceBargeInClassifier.classify("停一下", 192))
    }

    @Test fun transcriptionPulseLoopsAndHasAStaticCenterPeak() {
        for (i in 0..6) {
            assertEquals(transcribingLevel(i, 7, 0f), transcribingLevel(i, 7, 1f), 0f)
        }
        assertTrue(transcribingLevel(3, 7, 0.5f) > transcribingLevel(2, 7, 0.5f))
    }
}

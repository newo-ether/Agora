package com.newoether.agora.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class VoiceChatEnginesTest {

    // -------------------------------------------------------------------------
    // WhisperFeatureExtractor
    // -------------------------------------------------------------------------

    @Test
    fun whisperPrepareAudioLeftPadsShortClipsAndTruncatesLongClips() {
        val shortClip = FloatArray(1000) { i -> sin(2.0 * PI * 440.0 * i / 16_000.0).toFloat() }
        val paddedNoNorm = WhisperFeatureExtractor.prepareAudio(shortClip, doNormalize = false)
        assertEquals(WhisperFeatureExtractor.MAX_SAMPLES, paddedNoNorm.size)
        for (i in 0 until WhisperFeatureExtractor.MAX_SAMPLES - 1000) {
            assertEquals(0f, paddedNoNorm[i], 0f)
        }
        assertEquals(shortClip[100], paddedNoNorm[WhisperFeatureExtractor.MAX_SAMPLES - 900], 1e-6f)

        val longClip = FloatArray(WhisperFeatureExtractor.MAX_SAMPLES + 5000) { it.toFloat() }
        val truncated = WhisperFeatureExtractor.prepareAudio(longClip, doNormalize = false)
        assertEquals(5000f, truncated[0], 1e-6f)
        assertEquals((longClip.size - 1).toFloat(), truncated.last(), 1e-6f)

        val normalized = WhisperFeatureExtractor.prepareAudio(shortClip, doNormalize = true)
        var sum = 0.0
        for (v in normalized) sum += v
        val mean = sum / normalized.size
        var varSum = 0.0
        for (v in normalized) {
            val d = v - mean
            varSum += d * d
        }
        val std = sqrt(varSum / normalized.size)
        assertEquals(0.0, mean, 1e-4)
        assertEquals(1.0, std, 1e-3)
    }

    @Test
    fun whisperExtractProducesValidLogMelSpectrogramForSilenceAndSineWave() {
        val silenceFeatures = WhisperFeatureExtractor.extract(FloatArray(16_000), doNormalize = true)
        assertEquals(WhisperFeatureExtractor.N_MELS * WhisperFeatureExtractor.N_FRAMES, silenceFeatures.size)
        assertTrue(silenceFeatures.all { it.isFinite() })

        // 1 kHz sine wave placed in the last 1 second of the 8-second window.
        val sine = FloatArray(16_000) { i ->
            (0.5 * sin(2.0 * PI * 1000.0 * i / 16_000.0)).toFloat()
        }
        val features = WhisperFeatureExtractor.extract(sine, doNormalize = true)
        assertEquals(WhisperFeatureExtractor.N_MELS * WhisperFeatureExtractor.N_FRAMES, features.size)
        assertTrue(features.all { it.isFinite() })

        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY
        for (v in features) {
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        // Whisper dynamic-range clamp caps span at 8.0 / 4.0 = 2.0.
        assertTrue("Expected dynamic range <= 2.01, was ${maxVal - minVal}", maxVal - minVal <= 2.01f)
        assertTrue("Sine wave should produce clear contrast over padded silence", maxVal - minVal > 1.0f)

        // Compare late frame (inside sine wave, t = 750) vs early silent frame (t = 50) across mel bands.
        var peakMelAtLateFrame = -1
        var peakEnergy = Float.NEGATIVE_INFINITY
        for (m in 0 until WhisperFeatureExtractor.N_MELS) {
            val v = features[m * WhisperFeatureExtractor.N_FRAMES + 750]
            if (v > peakEnergy) {
                peakEnergy = v
                peakMelAtLateFrame = m
            }
        }
        val silentFrameSameMel = features[peakMelAtLateFrame * WhisperFeatureExtractor.N_FRAMES + 50]
        assertTrue(
            "Peak mel energy during tone ($peakEnergy) should exceed padded silence ($silentFrameSameMel)",
            peakEnergy > silentFrameSameMel + 0.5f,
        )
        // 1 kHz sits in the lower-mid mel bands (around mel 18..36 out of 80 for 0..8 kHz Slaney scale).
        assertTrue("Unexpected peak mel bin for 1 kHz: $peakMelAtLateFrame", peakMelAtLateFrame in 14..40)
    }

    // -------------------------------------------------------------------------
    // StreamingVadStateMachine
    // -------------------------------------------------------------------------

    @Test
    fun vadStateMachineRequiresConsecutiveOnsetFramesAndPrependsPreRoll() {
        val sm = StreamingVadStateMachine(
            frameSamples = 512,
            frameDurationMs = 32L,
            preRollFrames = 4,
            speechStartFrames = 3,
            smartTurnSilenceMs = 320L,
            fallbackSilenceMs = 1_280L,
            hardBargeInMs = 1_600L,
        )
        val quietFrame = ShortArray(512) { 10 }
        val speechFrame = ShortArray(512) { 1200 }

        // Feed pre-roll silence + isolated single-frame glitch (must not start speech).
        assertTrue(sm.onFrame(quietFrame, isSpeechFrame = false).isEmpty())
        assertTrue(sm.onFrame(quietFrame, isSpeechFrame = false).isEmpty())
        assertTrue(sm.onFrame(speechFrame, isSpeechFrame = true).isEmpty())
        assertTrue(sm.onFrame(quietFrame, isSpeechFrame = false).isEmpty())
        assertFalse(sm.isSpeaking)

        // Three consecutive speech frames trigger SpeechStarted.
        assertTrue(sm.onFrame(speechFrame, isSpeechFrame = true).isEmpty())
        assertTrue(sm.onFrame(speechFrame, isSpeechFrame = true).isEmpty())
        val startEvents = sm.onFrame(speechFrame, isSpeechFrame = true)
        assertEquals(listOf(VadStepEvent.SpeechStarted), startEvents)
        assertTrue(sm.isSpeaking)

        // Pause until Smart Turn fires, then complete immediately.
        var evalEvent: VadStepEvent.EvaluateSmartTurn? = null
        repeat(10) {
            val evs = sm.onFrame(quietFrame, isSpeechFrame = false)
            evs.filterIsInstance<VadStepEvent.EvaluateSmartTurn>().firstOrNull()?.let { evalEvent = it }
        }
        assertNotNull(evalEvent)
        val utterance = sm.onSmartTurnResult(
            evalEvent!!.generation,
            SmartTurnResult(probability = 0.85f, completed = true),
        )
        assertNotNull(utterance)
        assertFalse(sm.isSpeaking)
        // 4 pre-roll frames (including onset) + 10 silence frames = 14 frames * 512 samples * 2 bytes.
        assertEquals(14 * 512 * 2, utterance!!.pcm16Le.size)
        assertEquals(96L, utterance.speechDurationMs)
    }

    @Test
    fun vadStateMachineFiresHardBargeInOnceAndIgnoresStaleSmartTurnResults() {
        val sm = StreamingVadStateMachine(
            frameSamples = 512,
            frameDurationMs = 32L,
            preRollFrames = 2,
            speechStartFrames = 2,
            smartTurnSilenceMs = 96L,
            fallbackSilenceMs = 320L,
            hardBargeInMs = 160L,
        )
        val frame = ShortArray(512) { 800 }

        // 2 onset frames = 64 ms speech, then 3 more speech frames = 160 ms -> HardBargeIn.
        var hardCount = 0
        repeat(8) {
            hardCount += sm.onFrame(frame, isSpeechFrame = true).count { it is VadStepEvent.HardBargeIn }
        }
        assertEquals(1, hardCount)

        // Pause 96 ms (3 silent frames) -> EvaluateSmartTurn.
        var firstEval: VadStepEvent.EvaluateSmartTurn? = null
        repeat(3) {
            sm.onFrame(frame, isSpeechFrame = false)
                .filterIsInstance<VadStepEvent.EvaluateSmartTurn>()
                .firstOrNull()?.let { firstEval = it }
        }
        assertNotNull(firstEval)

        // User resumes speaking before Smart Turn returns -> generation advances.
        sm.onFrame(frame, isSpeechFrame = true)
        assertNull(
            sm.onSmartTurnResult(
                firstEval!!.generation,
                SmartTurnResult(probability = 0.99f, completed = true),
            ),
        )
        assertTrue(sm.isSpeaking)

        // Now pause until fallbackSilenceMs (320 ms = 10 frames) with Smart Turn returning incomplete.
        var ready: VadStepEvent.UtteranceReady? = null
        repeat(10) {
            val evs = sm.onFrame(frame, isSpeechFrame = false)
            evs.filterIsInstance<VadStepEvent.EvaluateSmartTurn>().firstOrNull()?.let { ev ->
                assertNull(sm.onSmartTurnResult(ev.generation, SmartTurnResult(probability = 0.2f, completed = false)))
            }
            evs.filterIsInstance<VadStepEvent.UtteranceReady>().firstOrNull()?.let { ready = it }
        }
        assertNotNull(ready)
        assertFalse(sm.isSpeaking)
    }

    @Test
    fun vadStateMachineOverPlaybackNeedsLongerOnsetAndHoldsSmartTurnUntilCutoff() {
        val sm = StreamingVadStateMachine(
            preRollFrames = 10,
            speechStartFrames = 2,
            smartTurnSilenceMs = 96L,
            fallbackSilenceMs = 320L,
            hardBargeInMs = 1_600L,
            playbackSpeechStartFrames = 4,
            playbackHardBargeInMs = 224L,
        )
        val frame = ShortArray(512) { 800 }

        // A 3-frame echo burst over playback never starts speech, though it would when idle.
        repeat(3) { assertTrue(sm.onFrame(frame, isSpeechFrame = true, duringPlayback = true).isEmpty()) }
        sm.onFrame(frame, isSpeechFrame = false, duringPlayback = true)
        assertFalse(sm.isSpeaking)

        // 4 frames start it (128 ms); a 128 ms pause asks no Smart Turn before the cutoff.
        val events = (1..4).flatMap { sm.onFrame(frame, isSpeechFrame = true, duringPlayback = true) }
        assertTrue(VadStepEvent.SpeechStarted in events)
        val pause = (1..4).flatMap { sm.onFrame(frame, isSpeechFrame = false, duringPlayback = true) }
        assertTrue(pause.none { it is VadStepEvent.EvaluateSmartTurn })

        // The pause halved the score, so speech has to run on well past 224 ms of raw frames.
        val resumed = (1..7).flatMap { sm.onFrame(frame, isSpeechFrame = true, duringPlayback = true) }
        assertEquals(1, resumed.count { it is VadStepEvent.HardBargeIn })
        val after = (1..3).flatMap { sm.onFrame(frame, isSpeechFrame = false) }
        assertTrue(after.any { it is VadStepEvent.EvaluateSmartTurn })
    }

    @Test
    fun shortPlaybackInterruptionCanFinishWithoutHardCut() {
        val sm = StreamingVadStateMachine()
        val frame = ShortArray(512)
        val speech = (1..12).flatMap { sm.onFrame(frame, isSpeechFrame = true, duringPlayback = true) }
        assertTrue(VadStepEvent.HardBargeIn !in speech)
        val pause = (1..12).flatMap { sm.onFrame(frame, isSpeechFrame = false) }
        assertEquals(1, pause.count { it is VadStepEvent.EvaluateSmartTurn })
    }

    @Test
    fun vadStateMachineDecaysTheCutoffScoreForIntermittentSpeech() {
        val sm = StreamingVadStateMachine(
            preRollFrames = 10,
            speechStartFrames = 2,
            playbackSpeechStartFrames = 4,
            smartTurnSilenceMs = 500L,
            fallbackSilenceMs = 1_600L,
            playbackHardBargeInMs = 500L,
        )
        val speech = ShortArray(512) { 1200 }
        val quiet = ShortArray(512) { 10 }

        // Bursts of 5 speech frames followed by one silent frame (160 ms in, 32 ms out) keep
        // halving: the score converges near 160 ms and 20 rounds never reach the 500 ms cutoff.
        var hardEvents = 0
        repeat(20) {
            repeat(5) { hardEvents += sm.onFrame(speech, isSpeechFrame = true, duringPlayback = true).count { e -> e is VadStepEvent.HardBargeIn } }
            hardEvents += sm.onFrame(quiet, isSpeechFrame = false, duringPlayback = true).count { e -> e is VadStepEvent.HardBargeIn }
        }
        assertTrue(sm.isSpeaking)
        assertEquals(0, hardEvents)

        // Sustained speech does reach it.
        val sustained = (1..20).flatMap { sm.onFrame(speech, isSpeechFrame = true, duringPlayback = true) }
        assertEquals(1, sustained.count { it is VadStepEvent.HardBargeIn })
    }

    @Test
    fun vadStateMachineExposesTheLiveUtteranceTailForTheProbe() {
        val sm = StreamingVadStateMachine(preRollFrames = 10, speechStartFrames = 2, playbackSpeechStartFrames = 2)
        val frame = ShortArray(512) { 4000 }
        assertNull(sm.recentUtteranceSamples(800L))

        repeat(30) { sm.onFrame(frame, isSpeechFrame = true, duringPlayback = true) }
        assertTrue(sm.isSpeaking)

        // 800 ms at 16 kHz, capped by however much the utterance holds so far.
        val tail = sm.recentUtteranceSamples(800L)
        assertNotNull(tail)
        assertEquals(16_000 * 800 / 1000, tail!!.size)
        assertEquals(4000 / 32768f, tail.last(), 1e-6f)

        // A shorter window keeps only the newest samples.
        val shortTail = sm.recentUtteranceSamples(100L)
        assertEquals(1_600, shortTail!!.size)
        assertEquals(tail.last(), shortTail.last(), 0f)
    }

    @Test
    fun vadStateMachineKeepsALatePlaybackOnsetInsideThePlaybackPreRoll() {
        val sm = StreamingVadStateMachine(
            frameSamples = 512,
            frameDurationMs = 32L,
            preRollFrames = 10,
            playbackPreRollFrames = 47,
            speechStartFrames = 2,
            playbackSpeechStartFrames = 8,
            smartTurnSilenceMs = 500L,
            fallbackSilenceMs = 1_600L,
            hardBargeInMs = 1_600L,
            playbackHardBargeInMs = 500L,
        )
        val echo = ShortArray(512) { 10 }
        val voiced = ShortArray(512) { 700 }
        val confirmed = ShortArray(512) { 800 }

        // The assistant's tail: nothing the idle threshold would call speech either.
        repeat(30) { assertTrue(sm.onFrame(echo, isSpeechFrame = false, duringPlayback = true).isEmpty()) }
        // The user's opening words: audible over playback, still below the stricter threshold.
        repeat(40) {
            assertTrue(
                sm.onFrame(voiced, isSpeechFrame = false, duringPlayback = true, softSpeechFrame = true).isEmpty(),
            )
        }
        assertFalse(sm.isSpeaking)

        // Only the next 8 frames confirm the interruption, 1.28 s after that first word began.
        val onset = (1..8).flatMap {
            sm.onFrame(confirmed, isSpeechFrame = true, duringPlayback = true, softSpeechFrame = true)
        }
        assertTrue(VadStepEvent.SpeechStarted in onset)

        val utterance = finalizeBySilence(sm, echo)
        // The whole 1.5 s playback window survived instead of the 320 ms idle one.
        assertEquals((47 + 50) * 512 * 2, utterance.pcm16Le.size)
        assertPcmSample(utterance.pcm16Le, 0, 700)
    }

    @Test
    fun vadStateMachineTrimsThePlaybackPreRollBackToTheSoftOnset() {
        val sm = StreamingVadStateMachine(
            frameSamples = 512,
            frameDurationMs = 32L,
            preRollFrames = 10,
            playbackPreRollFrames = 47,
            speechStartFrames = 2,
            playbackSpeechStartFrames = 8,
            smartTurnSilenceMs = 500L,
            fallbackSilenceMs = 1_600L,
            hardBargeInMs = 1_600L,
            playbackHardBargeInMs = 500L,
        )
        val echo = ShortArray(512) { 10 }
        val voiced = ShortArray(512) { 700 }
        val confirmed = ShortArray(512) { 800 }

        repeat(30) { sm.onFrame(echo, isSpeechFrame = false, duringPlayback = true) }
        repeat(6) { sm.onFrame(voiced, isSpeechFrame = false, duringPlayback = true, softSpeechFrame = true) }
        val onset = (1..8).flatMap {
            sm.onFrame(confirmed, isSpeechFrame = true, duringPlayback = true, softSpeechFrame = true)
        }
        assertTrue(VadStepEvent.SpeechStarted in onset)

        val utterance = finalizeBySilence(sm, echo)
        // 6 soft frames + 8 confirming frames + the 3-frame guard in front of the soft onset.
        assertEquals((17 + 50) * 512 * 2, utterance.pcm16Le.size)
        assertPcmSample(utterance.pcm16Le, 0, 10)
        assertPcmSample(utterance.pcm16Le, 3 * 512, 700)
    }

    /** Feeds silence until the state machine force-finalises, dropping any Smart Turn request. */
    private fun finalizeBySilence(
        sm: StreamingVadStateMachine,
        quiet: ShortArray,
    ): VadStepEvent.UtteranceReady {
        repeat(60) {
            val ready = sm.onFrame(quiet, isSpeechFrame = false)
                .filterIsInstance<VadStepEvent.UtteranceReady>()
                .firstOrNull()
            if (ready != null) return ready
        }
        throw AssertionError("utterance never finalised")
    }

    /** Reads one 16-bit little-endian sample out of the captured PCM. */
    private fun assertPcmSample(pcm: ByteArray, index: Int, expected: Int) {
        val lo = pcm[index * 2].toInt() and 0xFF
        val hi = pcm[index * 2 + 1].toInt() and 0xFF
        assertEquals(expected, (hi shl 8) or lo)
    }

    // -------------------------------------------------------------------------
    // AdaptiveVoiceActivityDetector
    // -------------------------------------------------------------------------

    /** A frame that sits at one constant 16-bit level, i.e. a given dBFS. */
    private fun constantFrame(amplitude: Int): ShortArray = ShortArray(512) { amplitude.toShort() }

    /** Uniform noise of the given peak amplitude, deterministic per seed. */
    private fun noiseFrame(amplitude: Float, random: Random): ShortArray =
        ShortArray(512) { ((random.nextFloat() * 2f - 1f) * amplitude).toInt().toShort() }

    /** Little-endian 16-bit PCM at one constant level, for the playback reference. */
    private fun pcm16(amplitude: Int, samples: Int = 512): ByteArray {
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            out[i * 2] = (amplitude and 0xFF).toByte()
            out[i * 2 + 1] = ((amplitude ushr 8) and 0xFF).toByte()
        }
        return out
    }

    /** Feeds one frame through the detector and on into the state machine, as the engine does. */
    private fun driveFrame(
        sm: StreamingVadStateMachine,
        detector: AdaptiveVoiceActivityDetector,
        frame: ShortArray,
        duringPlayback: Boolean,
        referenceLevelDb: Float?,
    ): List<VadStepEvent> {
        val activity = detector.process(frame, duringPlayback, referenceLevelDb)
        return sm.onFrame(frame, activity.voiced, duringPlayback, activity.soft)
    }

    @Test
    fun adaptiveDetectorPlacesTheSoftOnsetOnTheFirstSpeechFrameOverSteadyNoise() {
        val detector = AdaptiveVoiceActivityDetector()
        val random = Random(11)
        repeat(60) { index ->
            val activity = detector.process(noiseFrame(300f, random), duringPlayback = false)
            assertFalse("noise frame $index read as speech", activity.voiced)
            assertFalse("noise frame $index moved the soft marker", activity.soft)
        }
        val noiseFloorDb = detector.noiseFloorDb

        val first = detector.process(constantFrame(6_000), duringPlayback = false)
        assertTrue("the first speech frame carries the soft marker", first.soft)
        assertFalse("onset still waits for its confirmation frame", first.voiced)
        assertTrue("speech should sit far above the room: ${first.excessDb} dB", first.excessDb > 20f)

        val second = detector.process(constantFrame(6_000), duringPlayback = false)
        assertTrue(second.voiced)
        // Two frames of speech must not teach the detector that the room got louder.
        assertTrue("floor moved ${detector.noiseFloorDb - noiseFloorDb} dB", detector.noiseFloorDb < noiseFloorDb + 1f)

        // One dip inside a word is not the end of it; two in a row are.
        assertTrue(detector.process(constantFrame(80), duringPlayback = false).voiced)
        assertFalse(detector.process(constantFrame(80), duringPlayback = false).voiced)
    }

    @Test
    fun adaptiveDetectorIgnoresAFanThatSlowlyGetsLouder() {
        val detector = AdaptiveVoiceActivityDetector()
        val random = Random(5)
        // 16 dB of drift over 150 frames (4.8 s): a slowly rising air conditioner.
        for (index in 0 until 150) {
            val amplitude = 60f + 340f * index / 149f
            val activity = detector.process(noiseFrame(amplitude, random), duringPlayback = false)
            assertFalse("rising noise frame $index read as speech (${activity.excessDb} dB)", activity.voiced)
            assertFalse("rising noise frame $index moved the soft marker", activity.soft)
        }
        // The floor followed the drift instead of letting it ladder into an onset.
        assertTrue("floor never followed the drift: ${detector.noiseFloorDb}", detector.noiseFloorDb > -46f)
    }

    @Test
    fun adaptiveDetectorIgnoresSteadyResidualEchoDuringPlayback() {
        val detector = AdaptiveVoiceActivityDetector()
        val random = Random(3)
        // Ambient room first, so the floor starts well below the echo.
        repeat(40) { detector.process(noiseFrame(120f, random), duringPlayback = false) }
        // The reply comes back 20 dB down from what was written, with syllable-sized swings.
        val echoSyllables = intArrayOf(400, 900, 700, 500, 800, 600)
        repeat(180) { index ->
            val activity = detector.process(
                constantFrame(echoSyllables[index % echoSyllables.size]),
                duringPlayback = true,
                referenceLevelDb = -14f,
            )
            assertFalse("echo frame $index read as speech (${activity.excessDb} dB)", activity.voiced)
            assertFalse("echo frame $index moved the soft marker", activity.soft)
        }
        // The learned echo path is what keeps the reply out of the gate, not a raised floor.
        assertTrue("floor drifted up to ${detector.noiseFloorDb}", detector.noiseFloorDb < -45f)
    }

    @Test
    fun adaptiveDetectorHearsTheUserOverResidualEcho() {
        val detector = AdaptiveVoiceActivityDetector()
        repeat(60) { detector.process(constantFrame(600), duringPlayback = true, referenceLevelDb = -14f) }

        // 16 dB above the echo path: unmistakably a person, not the assistant.
        val first = detector.process(constantFrame(4_000), duringPlayback = true, referenceLevelDb = -14f)
        assertTrue("the soft marker lands on the first frame over the echo", first.soft)
        assertTrue("expected a clear margin over the echo, got ${first.excessDb} dB", first.excessDb > 12f)
        assertFalse(first.voiced)

        val second = detector.process(constantFrame(4_000), duringPlayback = true, referenceLevelDb = -14f)
        assertTrue(second.voiced)
    }

    @Test
    fun vadStateMachineStaysQuietWhileResidualEchoPlays() {
        val detector = AdaptiveVoiceActivityDetector()
        val sm = StreamingVadStateMachine(
            preRollFrames = 10,
            playbackPreRollFrames = 47,
            speechStartFrames = 2,
            playbackSpeechStartFrames = 8,
            smartTurnSilenceMs = 500L,
            fallbackSilenceMs = 1_600L,
            hardBargeInMs = 1_600L,
            playbackHardBargeInMs = 500L,
        )
        val echoSyllables = intArrayOf(900, 420, 780, 300, 640, 520)
        // Seven and a half seconds of reply echo with no user anywhere near the microphone.
        repeat(240) { index ->
            val events = driveFrame(sm, detector, constantFrame(echoSyllables[index % echoSyllables.size]), true, -14f)
            assertTrue("echo frame $index produced $events", events.isEmpty())
            assertFalse(sm.isSpeaking)
        }
    }

    @Test
    fun vadStateMachineTrimsThePlaybackPreRollToTheDetectorSoftOnset() {
        val detector = AdaptiveVoiceActivityDetector()
        val sm = StreamingVadStateMachine(
            preRollFrames = 10,
            playbackPreRollFrames = 47,
            speechStartFrames = 2,
            playbackSpeechStartFrames = 8,
            smartTurnSilenceMs = 500L,
            fallbackSilenceMs = 1_600L,
            hardBargeInMs = 1_600L,
            playbackHardBargeInMs = 500L,
        )
        val echo = constantFrame(700)
        repeat(30) { driveFrame(sm, detector, echo, true, -14f) }

        // The user starts speaking over the reply: 16 dB above the echo path.
        val voice = constantFrame(6_000)
        repeat(8) { index ->
            val events = driveFrame(sm, detector, voice, true, -14f)
            assertTrue("onset fired at frame $index instead of after 8 confirmations", events.none { it is VadStepEvent.SpeechStarted })
        }
        assertTrue(VadStepEvent.SpeechStarted in driveFrame(sm, detector, voice, true, -14f))

        // The pre-roll stops three frames before the first word instead of at the top of the window.
        val utterance = finalizeBySilence(sm, constantFrame(200))
        assertPcmSample(utterance.pcm16Le, 0, 700)
        assertPcmSample(utterance.pcm16Le, 3 * 512, 6_000)
    }

    @Test
    fun playbackEchoReferenceKeepsOnlyTheRecentWriteWindow() {
        var now = 1_000L
        val reference = PlaybackEchoReference { now }
        val loud = pcm16(8_000)
        val quiet = pcm16(400)

        reference.pushPcm16Le(loud)
        now += 40
        reference.pushPcm16Le(quiet)
        assertEquals(-12.2f, reference.recentLevelDb()!!, 0.5f)

        now += PlaybackEchoReference.WINDOW_MS + 1
        assertNull(reference.recentLevelDb())

        reference.pushPcm16Le(quiet)
        assertEquals(-38.2f, reference.recentLevelDb()!!, 0.5f)
        reference.clear()
        assertNull(reference.recentLevelDb())
    }

    // -------------------------------------------------------------------------
    // VoiceBargeInClassifier
    // -------------------------------------------------------------------------

    @Test
    fun bargeInClassifierDistinguishesBackchannelStopAndRealInterrupt() {
        assertEquals(BargeInAction.RESUME, VoiceBargeInClassifier.classify("", 1_000L))
        assertEquals(BargeInAction.RESUME, VoiceBargeInClassifier.classify("...", 800L))
        assertEquals(BargeInAction.RESUME, VoiceBargeInClassifier.classify("嗯嗯。", 600L))
        assertEquals(BargeInAction.RESUME, VoiceBargeInClassifier.classify("Okay!", 500L))
        assertEquals(BargeInAction.RESUME, VoiceBargeInClassifier.classify("Uh-huh", 700L))
        // Too short to count as a real interruption (likely noise/cough), unless it's an explicit stop word.
        assertEquals(BargeInAction.RESUME, VoiceBargeInClassifier.classify("换个话题", 200L))

        // Explicit stop cues halt even on short utterances.
        assertEquals(BargeInAction.STOP_ONLY, VoiceBargeInClassifier.classify("停一下！", 280L))
        assertEquals(BargeInAction.STOP_ONLY, VoiceBargeInClassifier.classify("Stop.", 250L))
        assertEquals(BargeInAction.STOP_ONLY, VoiceBargeInClassifier.classify("Hold on", 500L))

        // Substantive user utterance interrupts and submits.
        assertEquals(BargeInAction.INTERRUPT_AND_SEND, VoiceBargeInClassifier.classify("等一下把第二个方案再讲细一点", 900L))
        assertEquals(BargeInAction.INTERRUPT_AND_SEND, VoiceBargeInClassifier.classify("Actually let's compare both options", 1_200L))
    }

    @Test
    fun probeVerdictNeedsRealWordsRatherThanAcknowledgements() {
        assertFalse(VoiceBargeInClassifier.hasSubstantiveSpeech(""))
        assertFalse(VoiceBargeInClassifier.hasSubstantiveSpeech("   "))
        assertFalse(VoiceBargeInClassifier.hasSubstantiveSpeech("..."))
        assertFalse(VoiceBargeInClassifier.hasSubstantiveSpeech("嗯"))
        assertFalse(VoiceBargeInClassifier.hasSubstantiveSpeech("嗯嗯。"))
        assertFalse(VoiceBargeInClassifier.hasSubstantiveSpeech("Okay!"))
        assertTrue(VoiceBargeInClassifier.hasSubstantiveSpeech("等一下"))
        assertTrue(VoiceBargeInClassifier.hasSubstantiveSpeech("Not this one"))
    }

    @Test
    fun voiceCallSystemAddendumIncludesCutNoteOnlyWhenPresent() {
        val plain = VoiceBargeInClassifier.buildVoiceCallSystemAddendum(null)
        assertTrue(plain.contains("live voice call"))
        assertFalse(plain.contains("interrupted"))

        val withCut = VoiceBargeInClassifier.buildVoiceCallSystemAddendum("先看第一步的配置")
        assertTrue(withCut.contains("interrupted"))
        assertTrue(withCut.contains("先看第一步的配置"))
    }

    // -------------------------------------------------------------------------
    // StreamingTtsChunker
    // -------------------------------------------------------------------------

    @Test
    fun streamingChunkerSplitsEarlyFirstClauseAndDelaysIncompleteCodeAndMathBlocks() {
        val chunker = StreamingTtsChunker(
            firstChunkMinChars = 10,
            firstChunkSoftMaxChars = 36,
            maxChunkChars = 80,
        )

        // First update too short to split.
        assertTrue(chunker.onMarkdownUpdate("你好，").isEmpty())

        // Once >= firstChunkMinChars with a clause pause, emits first chunk immediately.
        val c1 = chunker.onMarkdownUpdate("你好，今天天气很不错，我们出去走走吧。")
        assertEquals(listOf("你好，今天天气很不错，", "我们出去走走吧。"), c1)

        // Open fenced code block should not leak code into speech while streaming.
        val midCode = "你好，今天天气很不错，我们出去走走吧。\n```kotlin\nval secret = 123"
        assertTrue(chunker.onMarkdownUpdate(midCode).isEmpty())

        // Once closed, prose after code block is emitted cleanly while code stays stripped.
        val afterCode = "$midCode\n```\n接下来看第二部分。"
        val c2 = chunker.onMarkdownUpdate(afterCode)
        assertEquals(listOf("接下来看第二部分。"), c2)
        assertFalse(chunker.spokenExcerpt().contains("secret"))
        assertTrue(chunker.spokenExcerpt().contains("接下来看第二部分。"))

        // Trailing text without terminal punctuation waits for flush().
        val withTail = "$afterCode 最后补充一句"
        assertTrue(chunker.onMarkdownUpdate(withTail).isEmpty())
        assertEquals(listOf("最后补充一句"), chunker.flush())
    }

    @Test
    fun streamingChunkerDoesNotSplitDecimalsMidStream() {
        val chunker = StreamingTtsChunker(firstChunkMinChars = 20, firstChunkSoftMaxChars = 80, maxChunkChars = 100)
        assertTrue(chunker.onMarkdownUpdate("Version 3.").isEmpty())
        assertTrue(chunker.onMarkdownUpdate("Version 3.14").isEmpty())
        val ready = chunker.onMarkdownUpdate("Version 3.14 is out. Next")
        assertEquals(listOf("Version 3.14 is out."), ready)
        assertEquals(listOf("Next"), chunker.flush())
    }

    // -------------------------------------------------------------------------
    // VoiceSpectrumAnalyzer
    // -------------------------------------------------------------------------

    @Test
    fun spectrumAnalyzerRespondsToToneDecaysToZeroAndGeneratesThinkingChime() {
        val analyzer = VoiceSpectrumAnalyzer(barCount = 7)
        val silence = ShortArray(512)
        val silentBars = analyzer.processPcm16(silence, silence.size, 16_000)
        assertEquals(7, silentBars.size)
        assertTrue(silentBars.all { it == 0f })

        val tone = ShortArray(512) { i ->
            (18_000.0 * sin(2.0 * PI * 600.0 * i / 16_000.0)).toInt().toShort()
        }
        val activeBars = analyzer.processPcm16(tone, tone.size, 16_000)
        assertEquals(7, activeBars.size)
        assertTrue(activeBars.all { it in 0f..1f })
        assertTrue("Expected noticeable bar response for 600 Hz tone: $activeBars", activeBars.max() > 0.3f)

        // Little-endian byte overload should behave identically on fresh analyzer.
        val bytes = ByteArray(tone.size * 2)
        for (i in tone.indices) {
            val s = tone[i].toInt()
            bytes[i * 2] = (s and 0xFF).toByte()
            bytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        val byteAnalyzer = VoiceSpectrumAnalyzer(barCount = 7)
        val byteBars = byteAnalyzer.processPcm16Bytes(bytes, sampleRate = 16_000)
        for (i in 0 until 7) {
            assertTrue(abs(activeBars[i] - byteBars[i]) < 1e-4f)
        }

        // Decay relaxes toward zero; reset zeroes immediately.
        var decayed = activeBars
        repeat(30) { decayed = analyzer.decay() }
        assertTrue(decayed.all { it == 0f })

        analyzer.processPcm16(tone, tone.size, 16_000)
        assertTrue(analyzer.reset().all { it == 0f })

        // Thinking chime PCM check (140 ms at 24 kHz = 3360 samples = 6720 bytes).
        val chime = VoiceSpectrumAnalyzer.generateThinkingChimePcm16(24_000)
        assertEquals(3360 * 2, chime.size)
        var peakSample = 0
        for (i in 0 until chime.size step 2) {
            val lo = chime[i].toInt() and 0xFF
            val hi = chime[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toInt()
            val a = abs(sample)
            if (a > peakSample) peakSample = a
        }
        assertTrue("Thinking chime should be audible but gentle, peak=$peakSample", peakSample in 1000..6000)
    }
}

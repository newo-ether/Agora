package com.newoether.agora.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BargeInCoordinatorTest {

    /** Counts the side effects a hold is allowed to have on the real playback stack. */
    private class Recorder {
        var suspends = 0
        var resumes = 0
        var commits = 0
        val holdOffs = mutableListOf<Long>()

        fun coordinator(scope: kotlinx.coroutines.CoroutineScope) =
            BargeInCoordinator(
                scope = scope,
                suspendPlayback = { suspends++ },
                resumePlayback = { resumes++ },
                commitStop = { commits++ },
                holdOffBargeIn = { holdOffs += it },
            )
    }

    @Test
    fun holdSuspendsPlaybackOnceAndEveryResumeRestoresIt() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope)

        bargeIn.beginHold()
        bargeIn.beginHold()
        assertEquals(BargeInState.Holding, bargeIn.state)
        assertEquals(1, rec.suspends)

        assertTrue(bargeIn.resumeFromHold("backchannel"))
        assertEquals(BargeInState.Idle, bargeIn.state)
        assertEquals(1, rec.resumes)
        assertEquals(0, rec.commits)
        // Restored playback ignores its own echo for the hold-off window.
        assertEquals(listOf(BargeInCoordinator.RESUME_HOLD_OFF_MS), rec.holdOffs)

        // A second resume from Idle changes nothing.
        assertFalse(bargeIn.resumeFromHold("backchannel"))
        assertEquals(1, rec.resumes)
    }

    @Test
    fun sustainedSpeechRestartsTimeoutAtEndpoint() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope)
        bargeIn.beginHold()
        bargeIn.sustainedSpeech()
        advanceTimeBy(12_000)
        assertEquals(BargeInState.Holding, bargeIn.state)
        assertEquals(0, rec.commits)
        bargeIn.awaitingTranscript()
        advanceTimeBy(BargeInCoordinator.HOLD_TIMEOUT_MS + 1)
        assertEquals(1, rec.resumes)
    }

    @Test
    fun onlyConfirmedTranscriptCommitsAndOnlyOnce() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope)
        bargeIn.beginHold()
        bargeIn.sustainedSpeech()
        bargeIn.awaitingTranscript()
        assertTrue(bargeIn.commitHold("final transcript"))
        assertFalse(bargeIn.commitHold("duplicate"))
        assertEquals(1, rec.commits)
    }

    @Test
    fun unresolvedHoldResumesPlaybackAfterTheTimeout() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope)

        bargeIn.beginHold()
        advanceTimeBy(BargeInCoordinator.HOLD_TIMEOUT_MS - 100L)
        runCurrent()
        assertEquals(BargeInState.Holding, bargeIn.state)
        assertEquals(0, rec.resumes)

        advanceTimeBy(200L)
        runCurrent()
        assertEquals(BargeInState.Idle, bargeIn.state)
        assertEquals(1, rec.resumes)
    }

    @Test
    fun failedRecognitionAndResetBothRestorePlayback() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope)

        bargeIn.beginHold()
        bargeIn.resumeFromHold("STT failure")
        runCurrent()
        assertEquals(BargeInState.Idle, bargeIn.state)
        assertEquals(1, rec.resumes)

        // Dropping a hold without a verdict must resume too, not strand the paused track.
        bargeIn.beginHold()
        bargeIn.reset()
        assertEquals(BargeInState.Idle, bargeIn.state)
        assertEquals(2, rec.resumes)
        assertEquals(0, rec.commits)
    }

    @Test
    fun committedHoldNeverResumesOnTimeout() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope)

        bargeIn.beginHold()
        bargeIn.commitHold("stop cue")
        advanceTimeBy(BargeInCoordinator.HOLD_TIMEOUT_MS * 3)
        runCurrent()

        assertEquals(BargeInState.Committed, bargeIn.state)
        assertEquals(1, rec.commits)
        assertEquals(0, rec.resumes)
    }
}

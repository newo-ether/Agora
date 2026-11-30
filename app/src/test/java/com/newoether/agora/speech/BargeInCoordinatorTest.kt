package com.newoether.agora.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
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

        fun coordinator(scope: kotlinx.coroutines.CoroutineScope, probe: suspend () -> String) =
            BargeInCoordinator(
                scope = scope,
                suspendPlayback = { suspends++ },
                resumePlayback = { resumes++ },
                commitStop = { commits++ },
                holdOffBargeIn = { holdOffs += it },
                probeTranscript = probe,
            )
    }

    @Test
    fun holdSuspendsPlaybackOnceAndEveryResumeRestoresIt() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope) { "" }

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
    fun probeCommitsOnlyForSubstantiveSpeech() = runTest {
        val rec = Recorder()
        var probeText = "嗯嗯"
        val bargeIn = rec.coordinator(backgroundScope) { probeText }

        bargeIn.beginHold()
        bargeIn.startProbe()
        runCurrent()
        assertEquals(BargeInState.Idle, bargeIn.state)
        assertEquals(1, rec.resumes)
        assertEquals(0, rec.commits)

        probeText = "等一下把第二个方案再讲细一点"
        bargeIn.beginHold()
        bargeIn.startProbe()
        runCurrent()
        assertEquals(BargeInState.Committed, bargeIn.state)
        assertEquals(1, rec.commits)
        assertEquals(1, rec.resumes)

        // Committed is terminal until reset: no resume, no second commit.
        assertFalse(bargeIn.resumeFromHold("late backchannel"))
        bargeIn.commitHold("late interrupt")
        assertEquals(1, rec.resumes)
        assertEquals(1, rec.commits)
    }

    @Test
    fun wholeUtteranceVerdictOutranksAnInFlightProbe() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope) { awaitCancellation() }

        bargeIn.beginHold()
        bargeIn.startProbe()
        runCurrent()
        assertEquals(BargeInState.Holding, bargeIn.state)

        bargeIn.cancelProbe()
        runCurrent()
        assertEquals(BargeInState.Holding, bargeIn.state)
        assertEquals(0, rec.resumes)
        assertEquals(0, rec.commits)

        assertTrue(bargeIn.commitHold("interrupt"))
        assertEquals(1, rec.commits)
    }

    @Test
    fun unresolvedHoldResumesPlaybackAfterTheTimeout() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope) { awaitCancellation() }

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
    fun failedProbeAndResetBothRestorePlayback() = runTest {
        val rec = Recorder()
        val bargeIn = rec.coordinator(backgroundScope) { error("recognizer down") }

        bargeIn.beginHold()
        bargeIn.startProbe()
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
        val bargeIn = rec.coordinator(backgroundScope) { awaitCancellation() }

        bargeIn.beginHold()
        bargeIn.commitHold("stop cue")
        advanceTimeBy(BargeInCoordinator.HOLD_TIMEOUT_MS * 3)
        runCurrent()

        assertEquals(BargeInState.Committed, bargeIn.state)
        assertEquals(1, rec.commits)
        assertEquals(0, rec.resumes)
    }
}

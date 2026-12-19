package com.newoether.agora.speech

import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.TextToSpeechConfig
import com.newoether.agora.data.ThinkingSoundMode
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LatencyFillerTest {
    private val config = TextToSpeechConfig(name = "Test", type = SpeechEngineType.CLOUD)
    private val player = mockk<PcmAudioPlayer>(relaxed = true)
    private val audio = mockk<LatencyFillerAudio>()
    private val events = mutableListOf<Boolean>()

    private fun TestScope.filler() =
        LatencyFiller(player, audio, this, StandardTestDispatcher(testScheduler)) { events += it }

    @Test fun tonePlaysAndDrainsAtDeadlineWithoutAnyReplyAudio() = runTest {
        val filler = filler()
        val drained = CompletableDeferred<Unit>()
        coEvery { player.finishAndRelease() } coAnswers { drained.await() }
        filler.startAfter(config, "en", 1500) { ThinkingSoundMode.CHIME }
        advanceTimeBy(1499)
        verify { player wasNot Called }
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(true), events)
        coVerifyOrder {
            player.reset()
            player.writePcm16(match { it.size == 6720 }, 0, 6720, 24000)
            player.finishAndRelease()
        }
        verify { audio wasNot Called }
        var replyStarted = false
        launch { filler.awaitFinished(); replyStarted = true }
        runCurrent()
        assertFalse(replyStarted)
        drained.complete(Unit)
        runCurrent()
        assertTrue(replyStarted)
        assertEquals(listOf(true, false), events)
    }

    @Test fun earlyAnswerAndCancellationSuppressPendingTone() = runTest {
        val filler = filler()
        filler.startAfter(config, "en", 1500) { ThinkingSoundMode.CHIME }
        advanceTimeBy(1499)
        filler.awaitFinished()
        advanceTimeBy(100)
        filler.startAfter(config, "en", 1500) { ThinkingSoundMode.CHIME }
        advanceTimeBy(500)
        filler.cancel()
        advanceUntilIdle()
        verify(exactly = 0) { player.reset() }
        assertTrue(events.isEmpty())
    }

    @Test fun latestTurnAndModeWinAndSpokenLineUsesSameDeadline() = runTest {
        val filler = filler()
        coEvery { audio.obtainAudio(any(), any(), any(), any()) } returns null
        var mode = ThinkingSoundMode.CHIME
        filler.startAfter(config, "en", 1500) { mode }
        advanceTimeBy(300)
        filler.startAfter(config, "en", 1500) { mode }
        advanceTimeBy(1499)
        verify { player wasNot Called }
        mode = ThinkingSoundMode.SENTENCE
        advanceTimeBy(1)
        runCurrent()
        coVerify(exactly = 1) { audio.obtainAudio(config, "en", any(), any()) }
        assertEquals(listOf(true, false), events)
        filler.startAfter(config, "en", 1500) { ThinkingSoundMode.OFF }
        advanceUntilIdle()
        coVerify(exactly = 1) { player.finishAndRelease() }
    }
}

package com.newoether.agora.speech

import android.app.Application
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechInputDevices
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.data.SpeechRecognitionSettings
import com.newoether.agora.data.SpeechRecognitionSettingsStore
import com.newoether.agora.viewmodel.SpeechInputController
import com.newoether.agora.viewmodel.SpeechInputState
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@Suppress("DEPRECATION")
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SpeechRecorderLifetimeTest {
    private val manager = mockk<AudioManager>(relaxUnitFun = true)
    private val app = mockk<Context> {
        every { applicationContext } returns this
        every { filesDir } returns RuntimeEnvironment.getApplication().filesDir
        every { getSystemService(AudioManager::class.java) } returns manager
    }
    private val headset = mockk<AudioDeviceInfo> {
        every { type } returns AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        every { address } returns "bluetooth"
        every { id } returns 1
    }
    private var selected: AudioDeviceInfo? = null

    private fun withHeadset(block: (PcmSpeechRecorder) -> Unit) {
        every { manager.getDevices(AudioManager.GET_DEVICES_INPUTS) } returns arrayOf(headset)
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            every { manager.availableCommunicationDevices } returns listOf(headset)
            every { manager.communicationDevice } answers { selected }
            every { manager.setCommunicationDevice(any()) } answers {
                selected = firstArg()
                true
            }
        }
        mockkConstructor(AudioRecord::class)
        val recorder = PcmSpeechRecorder(app, SpeechInputDevices.HEADSET) {}
        try {
            every { anyConstructed<AudioRecord>().state } returns AudioRecord.STATE_INITIALIZED
            every { anyConstructed<AudioRecord>().recordingState } returns AudioRecord.RECORDSTATE_RECORDING
            every { anyConstructed<AudioRecord>().setPreferredDevice(any()) } returns true
            every { anyConstructed<AudioRecord>().startRecording() } just Runs
            every { anyConstructed<AudioRecord>().stop() } just Runs
            every { anyConstructed<AudioRecord>().release() } just Runs
            every { anyConstructed<AudioRecord>().read(any<ShortArray>(), any(), any()) } returns -1
            block(recorder)
        } finally {
            recorder.cancel()
            unmockkConstructor(AudioRecord::class)
        }
    }

    @Test fun cancellationWaitsForTheFinishingCaptureBeforeReleasingItsRoute() = withHeadset { recorder ->
        val stopping = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        every { anyConstructed<AudioRecord>().stop() } answers {
            stopping.countDown()
            check(proceed.await(10, TimeUnit.SECONDS))
        }
        recorder.start()
        val finish = FutureTask { recorder.stop() }
        val cancel = FutureTask { recorder.cancel() }
        try {
            thread(isDaemon = true) { finish.run() }
            assertTrue(stopping.await(5, TimeUnit.SECONDS))
            val other = thread(isDaemon = true) { cancel.run() }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (other.isAlive && other.state != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                Thread.yield()
            }
            assertEquals(Thread.State.BLOCKED, other.state)
            verify(exactly = 0) { manager.clearCommunicationDevice() }
        } finally {
            proceed.countDown()
        }
        finish.get(5, TimeUnit.SECONDS)
        cancel.get(5, TimeUnit.SECONDS)
        verify(exactly = 1) { anyConstructed<AudioRecord>().release() }
        verify(exactly = 1) { manager.clearCommunicationDevice() }
    }

    @Test fun interruptedJoinReleasesOnceAndAnOverdueReadCannotChangeFinalizedBytes() = withHeadset { recorder ->
        val reading = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        lateinit var reader: Thread
        every { anyConstructed<AudioRecord>().read(any<ShortArray>(), any(), any()) } answers {
            reader = Thread.currentThread()
            reading.countDown()
            check(proceed.await(10, TimeUnit.SECONDS))
            firstArg<ShortArray>()[0] = 100
            1
        }
        recorder.start()
        try {
            assertTrue(reading.await(5, TimeUnit.SECONDS))
            val finish = FutureTask {
                Thread.currentThread().interrupt()
                val samples = recorder.stop()
                assertTrue(Thread.interrupted())
                samples
            }
            thread(isDaemon = true) { finish.run() }
            assertEquals(0, finish.get(5, TimeUnit.SECONDS).size)
            verify(exactly = 1) { manager.clearCommunicationDevice() }
            verify(exactly = 1) { anyConstructed<AudioRecord>().release() }
        } finally {
            proceed.countDown()
        }
        reader.join(5000)
        assertFalse(reader.isAlive)
        assertEquals(0, recorder.stop().size)
    }

    @Test fun replacementDeviceSurvivesCancellation() = withHeadset { recorder ->
        recorder.start()
        selected = mockk<AudioDeviceInfo> { every { id } returns 2 }
        recorder.cancel()
        verify(exactly = 0) { manager.clearCommunicationDevice() }
    }

    @Test fun existingHeadsetSelectionIsBorrowed() = withHeadset { recorder ->
        selected = headset
        recorder.start()
        recorder.stop()
        verify(exactly = 0) { manager.setCommunicationDevice(any()) }
        verify(exactly = 0) { manager.clearCommunicationDevice() }
    }

    @Config(sdk = [30])
    @Test fun legacyExistingScoIsBorrowed() = withHeadset { recorder ->
        every { manager.isBluetoothScoOn } returns true
        recorder.start()
        recorder.cancel()
        verify(exactly = 0) { manager.startBluetoothSco() }
        verify(exactly = 0) { manager.stopBluetoothSco() }
    }

    @Test fun releaseFailureCannotStrandASelectionOnStartupError() = withHeadset { recorder ->
        every { anyConstructed<AudioRecord>().startRecording() } throws IllegalStateException()
        every { anyConstructed<AudioRecord>().release() } throws IllegalStateException()
        assertThrows(SpeechRecognitionException::class.java) { recorder.start() }
        verify(exactly = 1) { manager.clearCommunicationDevice() }
    }

    @Test fun focusServiceFailuresDoNotDiscardDictationOrPreventCancellation() = withController { controller, session, _ ->
        every { manager.requestAudioFocus(any<android.media.AudioFocusRequest>()) } throws SecurityException()
        every { manager.abandonAudioFocusRequest(any()) } throws SecurityException()
        coEvery { session.finish() } returns "result"
        val config = SpeechRecognitionConfig(name = "test", type = SpeechEngineType.CLOUD)
        assertTrue(controller.startWithConfig("A", config, { _, _ -> }))
        var text = ""
        controller.finish("A") { _, value -> text = value }
        runCurrent()
        assertEquals("result", text)
        every { manager.requestAudioFocus(any<android.media.AudioFocusRequest>()) } returns AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        assertTrue(controller.startWithConfig("A", config, { _, _ -> }))
        controller.cancelAll()
        verify(exactly = 1) { session.cancel() }
        assertEquals(SpeechInputState.Idle, controller.state.value)
    }

    @Test fun lateLevelCannotLeakIntoNewCaptureForSameOwner() = withController { controller, _, levels ->
        val config = SpeechRecognitionConfig(name = "test", type = SpeechEngineType.SYSTEM)
        assertTrue(controller.startWithConfig("A", config, { _, _ -> }))
        controller.cancelAll()
        assertTrue(controller.startWithConfig("A", config, { _, _ -> }))
        levels.last()(0.25f)
        levels.first()(1f)
        advanceTimeBy(80)
        assertEquals(0.25f, controller.levels.value.samples.first())
    }

    private fun withController(
        test: TestScope.(SpeechInputController, SpeechCaptureSession, List<(Float) -> Unit>) -> Unit,
    ) = runTest {
        val store = mockk<SpeechRecognitionSettingsStore>()
        every { store.settings } returns flowOf(SpeechRecognitionSettings())
        val levels = mutableListOf<(Float) -> Unit>()
        val session = mockk<SpeechCaptureSession>(relaxed = true)
        mockkObject(SpeechCaptureSessions)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            every { SpeechCaptureSessions.create(any(), any(), any(), any(), any()) } answers {
                levels.add(lastArg())
                session
            }
            val controller = SpeechInputController(app, store, backgroundScope) {}
            try {
                test(controller, session, levels)
            } finally {
                controller.cancelAll()
            }
        } finally {
            Dispatchers.resetMain()
            unmockkObject(SpeechCaptureSessions)
        }
    }
}

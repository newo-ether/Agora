package com.newoether.agora.ui.chat.bottombar

import android.app.Application
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import com.newoether.agora.data.SpeechEngineType
import com.newoether.agora.data.SpeechRecognitionConfig
import com.newoether.agora.data.SpeechRecognitionSettings
import com.newoether.agora.data.SpeechRecognitionSettingsStore
import com.newoether.agora.speech.SpeechCaptureSession
import com.newoether.agora.speech.SpeechCaptureSessions
import com.newoether.agora.speech.SpeechInputService
import com.newoether.agora.viewmodel.SpeechInputController
import com.newoether.agora.viewmodel.SpeechInputState
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ComposerVoiceLifetimeTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val session = mockk<SpeechCaptureSession>(relaxed = true)
    private val transcription = CompletableDeferred<String>()
    private lateinit var controller: SpeechInputController
    private lateinit var start: android.content.Intent
    private val owner = mutableStateOf<String?>("A")
    private val field = mutableStateOf(TextFieldState("draft"))
    private var voice: ComposerVoice? = null
    private val sent = mutableListOf<String>()

    @Before fun setUp() {
        val store = mockk<SpeechRecognitionSettingsStore>()
        val config = SpeechRecognitionConfig(name = "Test", type = SpeechEngineType.SYSTEM)
        every { store.settings } returns flowOf(SpeechRecognitionSettings(true, listOf(config)))
        mockkObject(SpeechCaptureSessions)
        every { SpeechCaptureSessions.create(any(), any(), any(), any(), any()) } returns session
        coEvery { session.finish() } coAnswers { transcription.await() }
        val app = RuntimeEnvironment.getApplication()
        controller = SpeechInputController(app, store, scope) {}
        compose.setContent {
            CompositionLocalProvider(LocalSpeechInput provides controller) {
                voice = owner.value?.let { id ->
                    val input = field.value
                    rememberComposerVoice(id, true, input, emptyList(), true) {
                        sent.add("$id/${input.text}")
                    }
                }
            }
        }
        compose.runOnIdle { assertTrue(controller.start("A")) }
        start = shadowOf(app).nextStartedService
        assertEquals(SpeechInputService::class.java.name, start.component?.className)
    }

    @After fun tearDown() {
        controller.cancelAll()
        scope.cancel()
        unmockkObject(SpeechCaptureSessions)
    }

    @Test fun recordingAndPendingSendSurviveDisposalAndReturnToNewFieldExactlyOnce() {
        compose.runOnIdle { owner.value = null }
        compose.runOnIdle {
            assertTrue(controller.state.value is SpeechInputState.Recording)
            owner.value = "A"
        }
        compose.runOnIdle { voice!!.finishAndSend() }
        compose.runOnIdle {
            assertTrue(voice!!.sendPending)
            owner.value = "B"
            field.value = TextFieldState("other")
        }
        compose.runOnIdle { transcription.complete("hello") }
        compose.runOnIdle {
            assertEquals("other", field.value.text.toString())
            assertTrue(sent.isEmpty())
            assertFalse(controller.start("A"))
            field.value = TextFieldState("draft")
            owner.value = "A"
        }
        compose.runOnIdle {
            assertEquals(listOf("A/draft hello"), sent)
            assertNull(controller.takeTranscript("A"))
            verify(exactly = 0) { session.cancel() }
        }
    }

    @Test fun changedDraftGetsTextWithoutAutomaticSend() {
        compose.runOnIdle { voice!!.finishAndSend() }
        compose.runOnIdle { field.value = TextFieldState("changed") }
        compose.runOnIdle { transcription.complete("hello") }
        compose.runOnIdle {
            assertEquals("changed hello", field.value.text.toString())
            assertTrue(sent.isEmpty())
        }
    }

    @Test fun cancellationWhileTranscribingNeverDelivers() {
        compose.runOnIdle { voice!!.finishAndSend() }
        compose.runOnIdle {
            controller.cancel("B")
            assertTrue(voice!!.sendPending)
            controller.cancel("A")
            transcription.complete("hello")
        }
        compose.runOnIdle {
            assertEquals(SpeechInputState.Idle, controller.state.value)
            verify(exactly = 1) { session.cancel() }
            assertTrue(sent.isEmpty())
            assertEquals("draft", field.value.text.toString())
        }
    }

    @Test fun notificationStopsIntoDraftAndStaleCancelCannotInterruptTheNextRecording() {
        val lifecycle = Robolectric.buildService(SpeechInputService::class.java).create()
        val service = lifecycle.get()
        try {
            compose.runOnIdle {
                service.handleCommand(controller, start, 1)
                val actions = shadowOf(service).lastForegroundNotification.actions
                assertEquals(2, actions.size)
                service.handleCommand(controller, shadowOf(actions[0].actionIntent).savedIntent, 2)
                assertTrue(controller.state.value is SpeechInputState.Transcribing)
                transcription.complete("hello")
            }
            compose.runOnIdle {
                assertEquals("draft hello", field.value.text.toString())
                assertTrue(sent.isEmpty())
                assertTrue(controller.start("A"))
                service.handleCommand(controller, start.setAction("cancel"), 3)
                assertTrue(controller.state.value is SpeechInputState.Recording)
            }
        } finally {
            lifecycle.destroy()
        }
    }
}

package com.newoether.agora.ui.chat.bottombar

import android.app.Activity
import android.app.Application
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import com.newoether.agora.viewmodel.VoiceChatController
import com.newoether.agora.viewmodel.VoiceChatPhase
import com.newoether.agora.viewmodel.VoiceChatUiState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceVisionPermissionTest {
    @get:Rule val compose = createComposeRule()
    private val owner = mutableStateOf("original")
    private val state = MutableStateFlow(VoiceChatUiState(phase = VoiceChatPhase.LISTENING, callId = "first"))
    private val controller = mockk<VoiceChatController>(relaxed = true)
    private lateinit var actions: VoiceChatActionLaunchers
    private val pending = ArrayDeque<Int>()
    private val permissions = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?,
            ) {
                pending.addLast(requestCode)
            }
        }
    }

    @Before fun show() {
        every { controller.uiState } returns state
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides permissions) {
                actions = rememberVoiceChatLaunchers(controller, owner.value)
            }
        }
    }

    private fun deliver(result: Any) {
        assertTrue(permissions.activityResultRegistry.dispatchResult(pending.removeFirst(), result))
    }

    @Test fun grantAndDenialAreBoundToTheCallThatLaunchedTheCameraRequest() {
        compose.runOnIdle {
            actions.startLiveCamera()
            state.value = state.value.copy(callId = "second")
            deliver(true)
            actions.startLiveCamera()
            state.value = state.value.copy(callId = "third")
            deliver(false)
            verify(exactly = 0) { controller.enableLiveCamera(any()) }
            verify(exactly = 0) { controller.reportCameraPermissionDenied() }
            actions.startLiveCamera()
            deliver(true)
            verify(exactly = 1) { controller.enableLiveCamera(false) }
        }
    }

    @Test fun screenConsentCannotMoveToTheNextCall() {
        compose.runOnIdle {
            actions.startScreenShare()
            state.value = state.value.copy(callId = "next")
            deliver(ActivityResult(Activity.RESULT_OK, Intent()))
            verify(exactly = 0) { controller.startScreenShare(any(), any()) }
            val current = Intent()
            actions.startScreenShare()
            deliver(ActivityResult(Activity.RESULT_OK, current))
            verify(exactly = 1) { controller.startScreenShare(Activity.RESULT_OK, current) }
        }
    }

    @Test fun microphonePermissionCannotOpenACallInANewlySelectedConversation() {
        compose.runOnIdle {
            state.value = VoiceChatUiState()
            actions.startVoiceChat()
            owner.value = "new"
        }
        compose.runOnIdle {
            deliver(true)
            verify(exactly = 0) { controller.start(any()) }
            actions.startVoiceChat()
            deliver(true)
            verify(exactly = 1) { controller.start("new") }
        }
    }
}

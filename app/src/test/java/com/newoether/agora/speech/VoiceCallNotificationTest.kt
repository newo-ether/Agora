package com.newoether.agora.speech

import android.app.Application
import android.content.Intent
import com.newoether.agora.viewmodel.VoiceChatPhase
import com.newoether.agora.viewmodel.VoiceChatUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Fake call state and the real Android notification builder. No recorder or voice engine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VoiceCallNotificationTest {
    private val app = RuntimeEnvironment.getApplication()
    private val controller = Robolectric.buildService(VoiceCallService::class.java).create()
    private val service = controller.get()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ui = MutableStateFlow(open("first"))
    private var hungUp = 0
    private var toggled = 0

    private fun open(id: String) =
        VoiceChatUiState(phase = VoiceChatPhase.LISTENING, boundOwnerId = "same-owner", callId = id)

    private fun bindAndStart(): List<Intent> {
        VoiceCallService.bind(app, scope, ui, { hungUp++ }) {
            toggled++
            ui.value = ui.value.copy(isMuted = !ui.value.isMuted)
        }
        service.onStartCommand(shadowOf(app).nextStartedService, 0, 1)
        return shadowOf(service).lastForegroundNotification.actions.map { Intent(shadowOf(it.actionIntent).savedIntent) }
    }

    @After fun close() {
        scope.cancel()
        controller.destroy()
    }

    @Test fun oldNotificationCannotOperateAnImmediatelyReopenedCallForTheSameConversation() {
        val actions = bindAndStart()
        ui.value = VoiceChatUiState()
        ui.value = open("second")
        service.onStartCommand(actions[0], 0, 2)
        service.onStartCommand(actions[1], 0, 3)
        assertEquals(0, toggled)
        assertEquals(0, hungUp)
        assertTrue(VoiceCallService.isCallActive)
    }

    @Test fun repeatedMuteCannotUnmuteButHangUpStillBelongsToTheCall() {
        val actions = bindAndStart()
        service.onStartCommand(actions[0], 0, 2)
        service.onStartCommand(actions[0], 0, 3)
        assertEquals(1, toggled)
        assertTrue(ui.value.isMuted)
        service.onStartCommand(actions[1], 0, 4)
        assertEquals(1, hungUp)
    }

    @Test fun cancelledPreviousBindingCannotClearTheReplacementOrRedirectOldActions() {
        val oldScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val old = MutableStateFlow(open("old-controller"))
        try {
            VoiceCallService.bind(app, oldScope, old, { fail("old hang up") }, { fail("old mute") })
            service.onStartCommand(shadowOf(app).nextStartedService, 0, 1)
            val oldEnd = shadowOf(service).lastForegroundNotification.actions[1].actionIntent
            VoiceCallService.bind(app, scope, ui, { hungUp++ }, { toggled++ })
            old.value = VoiceChatUiState()
            oldScope.cancel()
            assertTrue(VoiceCallService.isCallActive)
            service.onStartCommand(shadowOf(oldEnd).savedIntent, 0, 2)
            assertEquals(0, hungUp)
            val current = app.getSystemService(android.app.NotificationManager::class.java)
                .activeNotifications.single { it.id == 49022 }.notification.actions[1].actionIntent
            service.onStartCommand(shadowOf(current).savedIntent, 0, 3)
            assertEquals(1, hungUp)
        } finally {
            oldScope.cancel()
        }
    }
}

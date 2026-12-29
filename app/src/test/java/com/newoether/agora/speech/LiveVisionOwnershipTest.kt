package com.newoether.agora.speech

import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import androidx.camera.core.ImageProxy
import com.newoether.agora.R
import com.newoether.agora.viewmodel.VoiceChatPhase
import com.newoether.agora.viewmodel.VoiceChatUiState
import com.newoether.agora.viewmodel.startVoiceVisionSync
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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

/** Synthetic pixels and service commands. No camera binding or platform projection is opened. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LiveVisionOwnershipTest {
    private val app = RuntimeEnvironment.getApplication()
    private val vision = LiveVisionController(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val call = VoiceChatUiState(phase = VoiceChatPhase.LISTENING, callId = "first", boundOwnerId = "same")
    private val state = MutableStateFlow(call)

    init {
        startVoiceVisionSync(scope, vision, state)
    }

    // combine() yields between source updates. Drain only the immediate UI queue.
    private fun projected(): VoiceChatUiState {
        shadowOf(Looper.getMainLooper()).idle()
        return state.value
    }

    @After fun close() {
        vision.stop()
        scope.cancel()
    }

    @Test fun pendingPermissionCannotOpenVisionOnAnotherCallInTheSameConversation() {
        assertTrue(call.ownsVisionPermission("first"))
        assertFalse(call.ownsVisionPermission(null))
        assertFalse(call.copy(phase = VoiceChatPhase.IDLE).ownsVisionPermission("first"))
        assertFalse(call.copy(callId = "second").ownsVisionPermission("first"))
    }

    @Test fun retiredAnalyzerClosesItsImagesWithoutTouchingTheNewLens() {
        vision.enableCamera()
        val rear = projected().cameraId
        assertNotNull(rear)
        vision.toggleCameraFacing()
        vision.toggleCameraFacing()
        assertFalse(projected().cameraFacingFront)
        assertNotEquals(rear, projected().cameraId)
        val late = mockk<ImageProxy>(relaxed = true)
        vision.updateCameraFrame(rear, late)
        verify(exactly = 0) { late.toBitmap() }
        verify(exactly = 1) { late.close() }
        assertNull(vision.captureLatestFrameJpeg())
    }

    @Test fun lensSwitchDuringConversionDropsTheOldFrameAndKeepsTheNextOne() {
        vision.enableCamera()
        val late = frame { vision.toggleCameraFacing() }
        vision.updateCameraFrame(projected().cameraId, late)
        verify(exactly = 1) { late.close() }
        assertTrue(projected().cameraFacingFront)
        assertNull(vision.captureLatestFrameJpeg())
        val live = frame {}
        vision.updateCameraFrame(projected().cameraId, live)
        verify(exactly = 1) { live.close() }
        assertTrue(vision.captureLatestFrameJpeg()?.isNotEmpty() == true)
        vision.stop()
        vision.enableCamera(front = true)
        assertNull(vision.captureLatestFrameJpeg())
    }

    private fun frame(beforeConversion: () -> Unit) = mockk<ImageProxy>(relaxed = true) {
        every { toBitmap() } answers {
            beforeConversion()
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        }
        every { imageInfo.rotationDegrees } returns 0
    }

    @Test fun queuedScreenGrantAndStopCannotCancelTheNextGrant() {
        val driver = Robolectric.buildService(VoiceScreenCaptureService::class.java).create()
        try {
            vision.startScreenShare(Activity.RESULT_OK, Intent())
            val old = checkNotNull(VoiceScreenCaptureService.requested.value)
            val grant = shadowOf(app).nextStartedService
            vision.stop()
            val stop = shadowOf(app).nextStartedService
            assertNull(VoiceScreenCaptureService.requested.value)
            vision.startScreenShare(Activity.RESULT_OK, Intent())
            val current = checkNotNull(VoiceScreenCaptureService.requested.value)
            assertNotEquals(old, current)
            val service = driver.get()
            service.onStartCommand(grant, 0, 1)
            service.onStartCommand(stop, 0, 2)
            VoiceScreenCaptureService.stop(app, old)
            assertEquals(current, VoiceScreenCaptureService.requested.value)
            assertEquals(LiveVisionMode.SCREEN, projected().liveVisionMode)
            assertNull(vision.captureLatestFrameJpeg())
            assertFalse(shadowOf(service).isStoppedBySelf)
            VoiceScreenCaptureService.stop(app, current)
            assertEquals(LiveVisionMode.OFF, projected().liveVisionMode)
        } finally {
            driver.destroy()
        }
    }

    @Test fun cancelledQueuedStartSettlesItsForegroundObligationWithoutOpeningAProjection() {
        val driver = Robolectric.buildService(VoiceScreenCaptureService::class.java).create()
        try {
            vision.startScreenShare(Activity.RESULT_OK, Intent())
            val grant = shadowOf(app).nextStartedService
            vision.stop()
            val service = driver.get()
            service.onStartCommand(grant, 0, 1)
            val channels = app.getSystemService(NotificationManager::class.java).notificationChannels
            assertTrue(channels.any { it.name == app.getString(R.string.voice_chat_screen_share_channel) })
            assertTrue(shadowOf(service).isForegroundStopped)
            assertTrue(shadowOf(service).isStoppedBySelf)
            assertNull(VoiceScreenCaptureService.requested.value)
            assertNull(vision.captureLatestFrameJpeg())
        } finally {
            driver.destroy()
        }
    }
}

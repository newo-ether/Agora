package com.newoether.agora.phone

import android.animation.ValueAnimator
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.WindowManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class PhoneControlWindowTest {
    private val view = View(RuntimeEnvironment.getApplication())
    private val params = WindowManager.LayoutParams().apply { alpha = 1f }
    private val card = View(RuntimeEnvironment.getApplication())
    private val cardParams = WindowManager.LayoutParams()
    private val manager = mockk<WindowManager>(relaxed = true)

    @Before fun pauseVsyncAutoAdvance() {
        // PAUSED loopers alone still let Robolectric auto-advance every requested vsync.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    private fun window() = PhoneControlWindow(view, params, manager, card, cardParams)
    private fun frames(millis: Long = 240) {
        repeat(((millis + 15) / 16).toInt()) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
    }
    @Test fun ordinaryOperationsKeepFullOpacityAndStopAvailable() = runTest {
        val window = window()
        view.layout(0, 0, 200, 60)
        repeat(2) {
            window.beforeOperation()
            assertTrue(window.readyToOperate)
            assertFalse(window.avoidGesture(200, 60))
            assertTrue(window.touchable)
            assertEquals(View.VISIBLE, view.visibility)
            assertEquals(1f, params.alpha)
            frames(80)
            assertEquals(1f, params.alpha)
            window.afterOperation()
            assertFalse(window.readyToOperate)
        }
        window.close()
    }

    @Test fun pendingLabelLayoutDoesNotHideTheStripForAnOutsideTapWithScreenshot() = runTest {
        val window = window()
        view.layout(0, 0, 200, 60)
        window.beforeOperation()
        view.requestLayout()
        assertFalse(window.avoidGesture(640, 320))
        window.beforeCapture()
        frames(80)
        assertEquals(View.VISIBLE, view.visibility)
        assertTrue(params.alpha > 0f && params.alpha < 1f)
        frames()
        window.awaitCaptureHidden()
        assertEquals(0f, params.alpha)
        window.capture(false)
        frames(80)
        assertEquals(View.VISIBLE, view.visibility)
        assertTrue(params.alpha > 0f && params.alpha < 1f)
        window.afterOperation()
        frames()
        assertEquals(1f, params.alpha)
        window.close()
    }

    @Test fun coveredGestureHidesOnlyUntilFinallyWithoutChangingAlpha() = runTest {
        val window = window()
        view.layout(0, 0, 200, 60)
        val failure = runCatching {
            try {
                window.beforeOperation()
                assertTrue(window.avoidGesture(30, 30))
                assertFalse(window.touchable)
                assertEquals(View.INVISIBLE, view.visibility)
                assertEquals(1f, params.alpha)
                error("device failed")
            } finally { window.afterOperation() }
        }.exceptionOrNull()
        assertEquals("device failed", failure?.message)
        assertEquals(View.VISIBLE, view.visibility)
        assertTrue(window.touchable)
        assertEquals(1f, params.alpha)
        window.close()
    }

    @Test fun pendingQuestionHasPriorityAndItsOutgoingFrameCannotBlockInput() = runTest {
        val window = window()
        window.showForUser(true)
        val waiting = async { window.beforeOperation() }
        runCurrent()
        assertFalse(waiting.isCompleted)
        assertEquals(View.VISIBLE, card.visibility)
        assertEquals(0, cardParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        window.showForUser(false)
        runCurrent()
        waiting.await()
        assertTrue(window.readyToOperate)
        assertEquals(View.INVISIBLE, card.visibility)
        assertEquals(1f, params.alpha)
        window.showForUser(true)
        assertFalse(window.readyToOperate)
        assertEquals(View.VISIBLE, card.visibility)
        window.afterOperation()
        window.showForUser(false)
        window.questionDisposed()
        assertEquals(View.INVISIBLE, card.visibility)
        window.close()
    }

    @Test fun cancellationDuringQuestionWaitReleasesOperation() = runTest {
        val window = window()
        window.showForUser(true)
        val waiting = async {
            try { window.beforeOperation() } finally { window.afterOperation() }
        }
        runCurrent()
        waiting.cancel()
        runCurrent()
        window.showForUser(false)
        assertTrue(window.touchable)
        assertFalse(window.readyToOperate)
        assertEquals(1f, params.alpha)
        window.close()
    }

    @Test fun questionDuringCaptureCannotInterceptOrAppearInBitmap() = runTest {
        val window = window()
        window.beforeOperation()
        window.capture(true)
        window.showForUser(true)
        frames()
        assertFalse(window.touchable)
        assertEquals(0f, params.alpha)
        assertEquals(0f, cardParams.alpha)
        assertTrue(cardParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE != 0)
        window.capture(false)
        assertTrue(window.touchable)
        frames()
        assertEquals(1f, params.alpha)
        assertEquals(1f, cardParams.alpha)
        window.showForUser(false)
        assertTrue(window.readyToOperate)
        window.afterOperation()
        window.close()
    }

    @Test fun captureWaitsForRealFadeOutAndRestoresFromZeroWithoutVisibilitySwitches() = runTest {
        val window = window()
        window.beforeCapture()
        val capture = async { window.awaitCaptureHidden() }
        runCurrent()
        assertFalse(window.readyToOperate)
        assertFalse(window.touchable)
        assertEquals(1f, params.alpha)
        assertFalse(capture.isCompleted)
        frames(80); runCurrent()
        assertTrue(params.alpha > 0f && params.alpha < 1f)
        assertFalse(capture.isCompleted)
        assertFalse(window.touchable)
        assertEquals(View.VISIBLE, view.visibility)
        frames(); runCurrent(); capture.await()
        assertEquals(0f, params.alpha)
        window.capture(false)
        assertTrue(window.touchable)
        assertFalse(window.readyToOperate)
        assertEquals(0f, params.alpha)
        frames(80)
        assertTrue(params.alpha > 0f && params.alpha < 1f)
        frames()
        assertEquals(1f, params.alpha)
        window.close()
    }

    @Test fun standaloneCaptureWaitsForQuestionThenHidesWithoutOperationAdmission() = runTest {
        val window = window()
        window.showForUser(true)
        val capture = async { window.beforeCapture(); window.awaitCaptureHidden() }
        runCurrent(); frames(); runCurrent()
        assertFalse(capture.isCompleted)
        assertTrue(window.touchable)
        assertEquals(1f, params.alpha)
        assertFalse(window.readyToOperate)
        window.showForUser(false)
        runCurrent()
        assertFalse(window.touchable)
        assertEquals(1f, params.alpha)
        frames(); runCurrent(); capture.await()
        assertEquals(0f, params.alpha)
        assertFalse(window.readyToOperate)
        window.showForUser(true)
        assertFalse(window.touchable)
        window.capture(false)
        assertTrue(window.touchable)
        frames()
        assertEquals(1f, params.alpha)
        window.close()
    }

    @Test fun closeWakesCaptureWaitingForQuestionWithoutLaterWrites() = runTest {
        val window = window()
        window.showForUser(true)
        val capture = async { runCatching { window.beforeCapture() }.exceptionOrNull() }
        runCurrent()
        assertFalse(capture.isCompleted)
        window.close()
        var writes = 0
        every { manager.updateViewLayout(any(), any()) } answers { writes++ }
        runCurrent()
        assertTrue(capture.await() is PhoneFailure)
        window.capture(false)
        frames()
        assertEquals(0, writes)
        assertFalse(window.touchable)
    }

    @Test fun cancellingCaptureWaitingForQuestionKeepsItOpaqueAndInteractive() = runTest {
        val window = window()
        window.showForUser(true)
        val capture = async { window.beforeCapture() }
        runCurrent()
        capture.cancel(); runCurrent(); capture.join()
        window.showForUser(false)
        frames()
        assertTrue(window.touchable)
        assertEquals(1f, params.alpha)
        assertFalse(window.readyToOperate)
        window.close()
    }

    @Test fun closingDuringCaptureFadeRejectsWaiterAndPreventsRestoreWrites() = runTest {
        val window = window()
        window.beforeOperation()
        window.capture(true)
        val capture = async { runCatching { window.awaitCaptureHidden() }.exceptionOrNull() }
        runCurrent(); frames(64)
        assertFalse(capture.isCompleted)
        window.close()
        runCurrent()
        assertTrue(capture.await() is PhoneFailure)
        var writes = 0
        every { manager.updateViewLayout(any(), any()) } answers { writes++ }
        window.capture(false)
        window.afterOperation()
        frames()
        assertEquals(0, writes)
        assertFalse(window.touchable)
    }

    @Test fun disabledSystemAnimationsSnapOnlyDuringCapture() = runTest {
        val durationScale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        durationScale.invoke(null, 0f)
        try {
            val window = window()
            window.beforeOperation()
            assertTrue(window.readyToOperate)
            assertEquals(1f, params.alpha)
            window.capture(true)
            window.awaitCaptureHidden()
            assertEquals(0f, params.alpha)
            assertFalse(window.touchable)
            window.capture(false)
            assertTrue(window.readyToOperate)
            assertEquals(1f, params.alpha)
            window.afterOperation()
            assertTrue(window.touchable)
            assertEquals(1f, params.alpha)
            window.close()
        } finally {
            durationScale.invoke(null, 1f)
        }
    }
}

package com.newoether.agora.phone

import android.app.Application
import android.view.accessibility.AccessibilityNodeInfo
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PhoneAccessibilityServiceTest {
    @Test fun enterPerformsTheImeActionOnTheFocusedInputAndRecyclesNodes() {
        val service = spyk(PhoneAccessibilityService())
        val focused = mockk<AccessibilityNodeInfo>(relaxed = true)
        val root = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { service.rootInActiveWindow } returns root
        every { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns focused
        every { focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) } returns true

        service.globalKey("enter")

        verify(exactly = 1) { focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) }
        verify(exactly = 1) { focused.recycle() }
        verify(exactly = 1) { root.recycle() }
    }

    @Test fun rejectedImeEnterReturnsKeyFailureAndStillRecyclesNodes() {
        val service = spyk(PhoneAccessibilityService())
        val focused = mockk<AccessibilityNodeInfo>(relaxed = true)
        val root = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { service.rootInActiveWindow } returns root
        every { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns focused
        every { focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) } returns false

        val failure = runCatching { service.globalKey("enter") }.exceptionOrNull() as PhoneFailure

        assertEquals("key_failed", failure.code)
        verify(exactly = 1) { focused.recycle() }
        verify(exactly = 1) { root.recycle() }
    }

    @Test
    @Config(sdk = [29])
    fun accessibilityEnterBeforeApi30FailsWithoutTouchingTheField() {
        val service = spyk(PhoneAccessibilityService())

        val failure = runCatching { service.globalKey("enter") }.exceptionOrNull() as PhoneFailure

        assertEquals("enter_requires_api_30", failure.code)
        verify(exactly = 0) { service.rootInActiveWindow }
    }
}

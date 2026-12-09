package com.newoether.agora.phone

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.DeadObjectException
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.slot
import io.mockk.spyk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class VirtualPhoneDeviceTest {
    private val context = mockk<Context>(relaxed = true)

    @Test fun setTextOnPhoneWindowsSkipsImePrefersFocusedAndFallsBackOnRejection() {
        val imeRoot = mockk<AccessibilityNodeInfo>(relaxed = true)
        val imeWindow = mockWindow(AccessibilityWindowInfo.TYPE_INPUT_METHOD, focused = true, root = imeRoot)

        val unfocusedNode = mockk<AccessibilityNodeInfo>(relaxed = true)
        val acceptedArgs = slot<Bundle>()
        every { unfocusedNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, capture(acceptedArgs)) } returns true
        val unfocusedRoot = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { unfocusedRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns unfocusedNode
        val unfocusedWindow = mockWindow(AccessibilityWindowInfo.TYPE_APPLICATION, focused = false, root = unfocusedRoot)

        val focusedRejectNode = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { focusedRejectNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, any()) } returns false
        val focusedRejectRoot = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { focusedRejectRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns focusedRejectNode
        val focusedWindow = mockWindow(AccessibilityWindowInfo.TYPE_APPLICATION, focused = true, root = focusedRejectRoot)

        assertTrue(setTextOnPhoneWindows(listOf(imeWindow, unfocusedWindow, focusedWindow), "hello"))
        assertEquals("hello", acceptedArgs.captured.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE))
        verify(exactly = 0) { imeRoot.findFocus(any()) }
        verify(exactly = 1) { focusedRejectNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, any()) }
        verify(exactly = 1) { focusedRejectNode.recycle() }
        verify(exactly = 1) { unfocusedNode.recycle() }
        verify(exactly = 1) { focusedRejectRoot.recycle() }
        verify(exactly = 1) { unfocusedRoot.recycle() }
    }

    @Test fun setTextOnPhoneWindowsReturnsFalseInsteadOfThrowingWhenFieldRejectsAction() {
        val rejectingNode = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { rejectingNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, any()) } returns false
        val root = mockk<AccessibilityNodeInfo>(relaxed = true)
        every { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } returns rejectingNode
        val window = mockWindow(AccessibilityWindowInfo.TYPE_APPLICATION, focused = true, root = root)

        assertFalse(setTextOnPhoneWindows(listOf(window), "你好"))
        verify(exactly = 1) { rejectingNode.recycle() }
        verify(exactly = 1) { root.recycle() }
    }

    @Test fun virtualTypeStopsAfterSuccessfulSetTextWithoutTouchingFallbacks() = runTest {
        val screen = mockk<PhoneVirtualScreen>()
        val privileged = mockk<PhonePrivilegedConnection>()
        coEvery { screen.ensureOpen() } returns 9
        coEvery { privileged.displaySetText("你好") } returns true

        VirtualPhoneDevice(context, screen, privileged).type("你好")

        coVerify(exactly = 1) { privileged.displaySetText("你好") }
        coVerify(exactly = 0) { privileged.displayPaste(any()) }
        coVerify(exactly = 0) { privileged.command(any(), any()) }
    }

    @Test fun virtualTypeFallsBackToDisplayKeyInputForAsciiWhenSetTextRejects() = runTest {
        val screen = mockk<PhoneVirtualScreen>()
        val privileged = mockk<PhonePrivilegedConnection>()
        coEvery { screen.ensureOpen() } returns 12
        coEvery { privileged.displaySetText("it's ok") } returns false
        coEvery { privileged.command("shizuku", any()) } returns byteArrayOf()

        VirtualPhoneDevice(context, screen, privileged).type("it's ok")

        coVerify(exactly = 1) { privileged.command("shizuku", "input -d 12 text 'it'\\''s%sok'") }
        coVerify(exactly = 0) { privileged.displayPaste(any()) }
    }

    @Test fun virtualTypeFallsBackToDisplayPasteForNonAsciiNewlinesAndPercentS() = runTest {
        val screen = mockk<PhoneVirtualScreen>()
        val privileged = mockk<PhonePrivilegedConnection>()
        coEvery { screen.ensureOpen() } returns 15
        coEvery { privileged.displaySetText(any()) } returns false
        coEvery { privileged.displayPaste(any()) } just runs

        val samples = listOf("你好世界", "line1\nline2", "100%s")
        val device = VirtualPhoneDevice(context, screen, privileged)
        for (sample in samples) {
            device.type(sample)
        }

        for (sample in samples) {
            coVerify(exactly = 1) { privileged.displayPaste(sample) }
        }
        coVerify(exactly = 0) { privileged.command(any(), any()) }
    }

    @Test fun virtualTypePropagatesDisplayMissingAndPermissionLossWithoutFallback() = runTest {
        val screen = mockk<PhoneVirtualScreen>()
        val privileged = mockk<PhonePrivilegedConnection>()
        coEvery { screen.ensureOpen() } returns 4

        for (expected in listOf(
            PhoneFailure("background_display_missing", "display_missing"),
            PhoneFailure("permission_lost:shizuku_binder_dead"),
        )) {
            coEvery { privileged.displaySetText("hello") } throws expected
            val thrown = runCatching { VirtualPhoneDevice(context, screen, privileged).type("hello") }.exceptionOrNull()
            assertSame(expected, thrown)
        }
        coVerify(exactly = 0) { privileged.displayPaste(any()) }
        coVerify(exactly = 0) { privileged.command(any(), any()) }
    }

    @Test fun displaySetTextMapsOnlyDisplayMissingAsMissingAndFallsBackOnOtherIllegalState() = runTest {
        val service = mockk<IPhoneUserService>()
        val connection = spyk(PhonePrivilegedConnection(context))
        coEvery { connection.service() } returns service

        every { service.displaySetText("hello") } throws IllegalStateException("text_input_failed")
        assertFalse(connection.displaySetText("hello"))

        every { service.displaySetText("hello") } throws IllegalStateException(PhoneVirtualDisplayHost.ERROR_DISPLAY_MISSING)
        val missing = runCatching { connection.displaySetText("hello") }.exceptionOrNull() as PhoneFailure
        assertEquals("background_display_missing", missing.code)

        every { service.displaySetText("hello") } throws DeadObjectException("dead")
        val dead = runCatching { connection.displaySetText("hello") }.exceptionOrNull() as PhoneFailure
        assertEquals("permission_lost:shizuku_binder_dead", dead.code)

        every { service.displaySetText("hello") } throws SecurityException("denied")
        val denied = runCatching { connection.displaySetText("hello") }.exceptionOrNull() as PhoneFailure
        assertEquals("permission_lost:shizuku_security_exception", denied.code)
    }

    @Test fun displayReadAndPastePreserveSpecificFailureCodes() = runTest {
        val service = mockk<IPhoneUserService>()
        val connection = spyk(PhonePrivilegedConnection(context))
        coEvery { connection.service() } returns service

        every { service.displayForeground() } throws IllegalStateException("UiAutomation not connected")
        val treeError = runCatching { connection.displayForeground() }.exceptionOrNull() as PhoneFailure
        assertEquals("ui_tree_unavailable", treeError.code)

        every { service.displayNodes() } throws IllegalStateException(PhoneVirtualDisplayHost.ERROR_DISPLAY_MISSING)
        val missing = runCatching { connection.displayNodes() }.exceptionOrNull() as PhoneFailure
        assertEquals("background_display_missing", missing.code)

        every { service.displayPaste("你好") } returns "ok"
        connection.displayPaste("你好")

        every { service.displayPaste("你好") } returns "SecurityException: clipboard denied"
        val pasteError = runCatching { connection.displayPaste("你好") }.exceptionOrNull() as PhoneFailure
        assertEquals("clipboard_input_failed", pasteError.code)
        assertEquals("SecurityException: clipboard denied", pasteError.message)

        every { service.displayPaste("你好") } throws IllegalStateException(PhoneVirtualDisplayHost.ERROR_DISPLAY_MISSING)
        val pasteMissing = runCatching { connection.displayPaste("你好") }.exceptionOrNull() as PhoneFailure
        assertEquals("background_display_missing", pasteMissing.code)
    }

    @Test fun virtualEnterTargetsTheBackgroundDisplay() = runTest {
        val screen = mockk<PhoneVirtualScreen>()
        val privileged = mockk<PhonePrivilegedConnection>()
        coEvery { screen.ensureOpen() } returns 7
        coEvery { privileged.command("shizuku", "input -d 7 keyevent 66") } returns byteArrayOf()

        VirtualPhoneDevice(context, screen, privileged).key("enter")

        coVerify(exactly = 1) { privileged.command("shizuku", "input -d 7 keyevent 66") }
    }

    @Test fun phonePasteKeyCommandTargetsDisplayOnlyForVirtualDisplays() {
        assertEquals(listOf("input", "keyevent", "279"), phonePasteKeyCommand(Display.DEFAULT_DISPLAY))
        assertEquals(listOf("input", "-d", "7", "keyevent", "279"), phonePasteKeyCommand(7))
    }

    private fun mockWindow(type: Int, focused: Boolean, root: AccessibilityNodeInfo?): AccessibilityWindowInfo =
        mockk<AccessibilityWindowInfo>().also { window ->
            every { window.type } returns type
            every { window.isFocused } returns focused
            every { window.root } returns root
        }
}

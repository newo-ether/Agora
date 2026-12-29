package com.newoether.agora.webui

import android.app.Application
import android.app.Service
import android.content.Intent
import android.os.Looper
import com.newoether.agora.AgoraApplication
import com.newoether.agora.di.AppContainer
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Real foreground notifications and service commands. No server, socket or app database. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WebUiServiceTest {
    private val ready = CompletableDeferred<AppContainer?>()
    private val enabled = MutableStateFlow(true)
    private val password = MutableStateFlow(true)
    private val events = mutableListOf<String>()
    private val controller = mockk<WebUiController> {
        every { enabled } returns this@WebUiServiceTest.enabled
        every { hasPassword } returns password
        every { status } returns MutableStateFlow(WebUiStatus.Starting)
        every { startServer() } answers { events += "start" }
        every { stopServer() } answers { events += "stop" }
        coEvery { setEnabled(false) } coAnswers {
            events += "disable"
            this@WebUiServiceTest.enabled.value = false
            true
        }
    }
    private val container = mockk<AppContainer> { every { webUi } returns controller }
    private val app = mockk<AgoraApplication> { coEvery { awaitContainer() } coAnswers { ready.await() } }

    private fun create() = Robolectric.buildService(WebUiService::class.java).apply {
        ReflectionHelpers.setField(get(), "mApplication", app)
        create()
    }

    private var driver = create()
    private val service get() = driver.get()

    private fun start(id: Int = 1) {
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(Intent(), 0, id))
    }

    private fun stopIntent() =
        Intent(shadowOf(shadowOf(service).lastForegroundNotification.actions.single().actionIntent).savedIntent)

    private fun resolve() {
        ready.complete(container)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After fun close() {
        driver.destroy()
    }

    @Test fun stopWhileWaitingForStartupDisablesOnceWithoutOpeningTheServer() {
        start()
        val stop = stopIntent()
        service.onStartCommand(stop, 0, 2)
        service.onStartCommand(stop, 0, 3)
        resolve()
        assertEquals(listOf("disable"), events)
        assertFalse(enabled.value)
    }

    @Test fun lateStopCannotActivateAServiceAfterDestructionOrDisableTheReplacement() {
        resolve()
        start()
        val old = stopIntent()
        driver.destroy()
        driver = create()
        service.onStartCommand(old, 0, 1)
        assertEquals(listOf("start", "stop"), events)
        assertTrue(enabled.value)
        driver.destroy()
        driver = create()
        start()
        start(2)
        service.onStartCommand(old, 0, 3)
        assertEquals(listOf("start", "stop", "start"), events)
        service.onStartCommand(stopIntent(), 0, 4)
        assertEquals(listOf("start", "stop", "start", "disable"), events)
    }

    @Test fun serviceRechecksDisabledStateOnDeliveryOfAnEarlierStart() {
        start()
        enabled.value = false
        resolve()
        assertTrue(events.isEmpty())
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun authorizedRestartRequiresACurrentPassword() {
        start()
        password.value = false
        resolve()
        assertTrue(events.isEmpty())
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun destroyedWaitingServiceCannotStartAfterItsSuccessor() {
        start()
        driver.destroy()
        driver = create()
        start()
        resolve()
        assertEquals(listOf("start"), events)
    }

    @Test fun repeatedSystemDeliveryStartsOnlyOnceWhenStillAuthorized() {
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
        resolve()
        start(2)
        assertEquals(listOf("start"), events)
    }

    @Test fun unavailableContainerCannotLeaveTheStartingNotificationRunning() {
        start()
        ready.complete(null)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(events.isEmpty())
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test fun disabledPreferenceWriteFailureStopsTheRunningInstance() {
        coEvery { controller.setEnabled(false) } throws java.io.IOException("test storage failure")
        start()
        resolve()
        service.onStartCommand(stopIntent(), 0, 2)
        assertTrue(shadowOf(service).isStoppedBySelf)
        driver.destroy()
        driver = create()
        assertEquals(listOf("start", "stop"), events)
    }

    @Test fun disableDuringPasswordLookupWinsBeforeTheServerIsAdmitted() {
        val passwordRead = CompletableDeferred<Boolean>()
        every { controller.hasPassword } returns flow { emit(passwordRead.await()) }
        start()
        resolve()
        assertTrue(events.isEmpty())
        enabled.value = false
        passwordRead.complete(true)
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(events.isEmpty())
        assertTrue(shadowOf(service).isStoppedBySelf)
    }
}

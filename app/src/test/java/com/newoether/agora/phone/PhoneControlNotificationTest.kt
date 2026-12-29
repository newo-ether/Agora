package com.newoether.agora.phone

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import com.newoether.agora.AgoraApplication
import com.newoether.agora.di.AppContainer
import com.newoether.agora.model.RunEffectIdentity
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Two in-memory owners start at the same epoch. No accessibility service or device is used. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PhoneControlNotificationTest {
    private class Instance : AutoCloseable {
        val lease = PhoneControlLease { 100L }
        val runtime = mockk<PhoneUseRuntime> {
            every { lease } returns this@Instance.lease
            every { settings.application.appLanguage } returns MutableStateFlow("system")
            every { actionName } returns MutableStateFlow(null)
            every { previewClosed } returns MutableStateFlow(true)
            every { reopenPreview() } just Runs
        }
        private val owner = mockk<AppContainer> { every { phoneUse } returns runtime }
        val app = mockk<AgoraApplication> { coEvery { awaitContainer() } returns owner }
        private val driver = Robolectric.buildService(PhoneControlService::class.java).apply {
            ReflectionHelpers.setField(get(), "mApplication", app)
            create()
        }
        val service get() = driver.get()

        fun start(): List<Intent> {
            lease.claim(RunEffectIdentity("same", 1, "run", 0, "batch"), "Test")
            deliver(Intent(), 1)
            val notifications = RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
            val active = notifications.activeNotifications.single { it.id == 1084 }
            return active.notification.actions.map { Intent(shadowOf(it.actionIntent).savedIntent) }
        }

        fun deliver(intent: Intent, id: Int) {
            service.onStartCommand(intent, 0, id)
            shadowOf(Looper.getMainLooper()).idle()
        }

        override fun close() {
            driver.destroy()
        }
    }

    @Test fun oldStopCannotRevokeANewLeaseAtTheSameEpochAndConversation() {
        val old = Instance().use { it.start().last() }
        Instance().use { next ->
            val stop = next.start().last()
            next.deliver(old, 2)
            assertNotNull(next.lease.held.value)
            next.deliver(stop, 3)
            assertNull(next.lease.held.value)
            assertEquals("released_by_user", next.lease.recentReleases().single().reason)
        }
    }

    @Test fun oldShowCannotReopenAReplacementPreview() {
        val old = Instance().use { it.start().first() }
        Instance().use { next ->
            val show = next.start().first()
            next.deliver(old, 2)
            verify(exactly = 0) { next.runtime.reopenPreview() }
            next.deliver(show, 3)
            verify(exactly = 1) { next.runtime.reopenPreview() }
        }
    }

    @Test fun retiredActionAloneCannotAttachToTheNextApplicationRuntime() {
        val old = Instance().use { it.start().last() }
        Instance().use { idle ->
            idle.deliver(old, 1)
            coVerify(exactly = 0) { idle.app.awaitContainer() }
            assertTrue(shadowOf(idle.service).isStoppedBySelf)
        }
    }
}

package com.newoether.agora.remote

import android.app.Application
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.dataStore
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.notificationOptions
import com.newoether.agora.data.saveNotification
import kotlinx.coroutines.*
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.flow.first
import android.app.Notification
import android.app.NotificationManager
import android.service.notification.StatusBarNotification
import com.newoether.agora.MainActivity
import com.newoether.agora.R
import com.newoether.agora.data.NotificationOptions
import com.newoether.agora.service.clearDisabledCompletions
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemoteNotificationSystemTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(NotificationManager::class.java)
    // DataStore's process delegate survives activity/service recreation, also between
    // Robolectric methods. Begin and end with the pre-upgrade preferences schema.
    @org.junit.Before @org.junit.After fun resetOptions() {
        runBlocking { context.dataStore.edit { values -> NotificationCategory.entries.forEach { values.remove(it.key) } } }
    }

    private fun active(): List<StatusBarNotification> = manager.activeNotifications.filter { it.id == ALERT_ID }

    @Test fun ordinaryLaunchWithoutRemoteTracksPermissionPairingPersistedTogglesAndUnpair() = runBlocking {
        val calls = Channel<String>(Channel.UNLIMITED)
        val activity = object : ContextWrapper(context) {
            override fun startForegroundService(service: Intent): ComponentName? {
                calls.trySend("start " + service.component?.className)
                return service.component
            }
            override fun stopService(name: Intent): Boolean {
                calls.trySend("stop " + name.component?.className)
                return true
            }
        }
        val connections = RemoteConnectionStore(context.filesDir.resolve("gate.json"),
            encrypt = { "enc:v1:" + it }, decrypt = { it.removePrefix("enc:v1:") })
        val desktop = RemoteConnection("A", "http://host:7435/", "cd".repeat(32))
        val settings = SettingsManager(context)
        val observer = launch(Dispatchers.Default) {
            RemoteMonitorBinding.observeOptions(activity, settings.notificationOptions, connections)
        }
        suspend fun expect(action: String) = assertEquals(action + " " + RemoteNotificationService::class.java.name,
            withTimeout(5_000) { calls.receive() })
        try {
            expect("stop")
            assertEquals(NotificationOptions(true, true, true), settings.notificationOptions.first())
            shadowOf(manager).setNotificationsEnabled(false)
            RemoteMonitorBinding.permissionChanged()
            expect("stop")
            connections.save(desktop)
            expect("stop")
            shadowOf(manager).setNotificationsEnabled(true)
            RemoteMonitorBinding.permissionChanged()
            expect("start")
            settings.saveNotification(NotificationCategory.LOCAL, false)
            settings.saveNotification(NotificationCategory.TASK, false)
            assertEquals(NotificationOptions(true, false, false), SettingsManager(context).notificationOptions.first())
            settings.saveNotification(NotificationCategory.REMOTE, false)
            expect("stop")
            assertEquals(NotificationOptions(false, false, false), SettingsManager(context).notificationOptions.first())
            settings.saveNotification(NotificationCategory.REMOTE, true)
            expect("start")
            connections.remove(desktop.address)
            expect("stop")
            assertEquals(NotificationOptions(true, false, false), settings.notificationOptions.first())
        } finally {
            observer.cancelAndJoin()
        }
    }

    @Test fun monitorDiscoversAndFinishesATurnWithoutOpeningRemote() = kotlinx.coroutines.test.runTest {
        shadowOf(manager).setNotificationsEnabled(true)
        val driver = Robolectric.buildService(RemoteNotificationService::class.java).create()
        val base = mockk<FiloClient>()
        val scoped = mockk<FiloClient>()
        val address = "http://fixture.invalid:7435/"
        val source = RemoteInteractionSource("agora-desktop", "native", emptyList())
        val target = alertTarget(address, source.id, source.nativeScopeId, "chat")
        every { base.address } returns address
        coEvery { base.interactions() } returns RemoteInteractionFeed(listOf(source))
        every { base.scoped(RemoteAccessPath(source.id, nativeScopeId = "native")) } returns scoped
        val access = RemoteSessionAccess("native", "canonical", "binding", RemoteCapabilities(history = true, live = true))
        val row = RemoteSession("chat", "Test", "", 1L, access = access)
        var status = RemoteSessionStatus("chat", "active", activeTurnId = "turn", completedTurnId = "past")
        coEvery { scoped.sessions(any()) } coAnswers { RemoteSessionPage(listOf(row), null, listOf(status)) }
        val ledger = RemoteAlertPublisher(context).ledger { "Desktop" }
        val job = launch { driver.get().monitor(base, ledger, Semaphore(1)) { true } }
        fun completions() = manager.activeNotifications.filter { it.id == COMPLETED_ID }
        try {
            delay(100)
            assertTrue(completions().isEmpty())
            status = RemoteSessionStatus("chat", "idle", completedTurnId = "turn")
            delay(5_000)
            assertEquals(listOf(target), completions().map { it.tag })
            manager.cancel(target, COMPLETED_ID)
            delay(5_000)
            assertTrue(completions().isEmpty())
        } finally {
            job.cancelAndJoin()
            driver.destroy()
        }
    }

    @Test fun completionRequiresCurrentScopeAndPairingAndDoesNotRepeatViewedOrPendingTurns() =
        kotlinx.coroutines.test.runTest {
            shadowOf(manager).setNotificationsEnabled(true)
            val base = mockk<FiloClient>()
            val scoped = mockk<FiloClient>()
            val address = "http://fixture.invalid:7435/"
            val source = RemoteInteractionSource("agora-desktop", "native", emptyList())
            every { base.address } returns address
            every { base.scoped(any()) } returns scoped
            var eligible = true
            val turns = RemoteTurnNotifications(context, base, Semaphore(1)) { eligible }
            val access = RemoteSessionAccess("native", "canonical", "binding", RemoteCapabilities(history = true, live = true))
            val row = RemoteSession("chat", "Test", "", 1L, access = access)
            val target = alertTarget(address, source.id, "native", row.id)
            val running = RemoteSessionStatus(row.id, "active", activeTurnId = "turn")
            val done = RemoteSessionStatus(row.id, "idle", completedTurnId = "turn")
            var response = done
            var revoke = false
            coEvery { scoped.sessions(any()) } coAnswers {
                if (revoke) eligible = false
                RemoteSessionPage(listOf(row), null, listOf(response))
            }
            suspend fun sample(entry: RemoteInteractionSource = source) {
                turns.refresh(RemoteInteractionFeed(listOf(entry)))
                delay(1)
                assertTrue(manager.activeNotifications.none { it.id == COMPLETED_ID })
            }
            turns.presented(target, running)
            turns.presented(target, done)
            sample()
            turns.presented(target, running)
            sample(source.copy(pending = listOf(RemotePendingAlert(row.id, "prompt"))))
            sample()
            turns.presented(target, running)
            sample(source.copy(nativeScopeId = "other"))
            sample()
            response = running
            sample()
            response = done
            revoke = true
            sample()
            turns.clear()
        }

    @Test fun pairedMonitoringUsesASilentServiceAndAnExplicitPauseAction() {
        val driver = Robolectric.buildService(RemoteNotificationService::class.java).create()
        try {
            val note = shadowOf(driver.get()).lastForegroundNotification
            assertTrue(note.flags and Notification.FLAG_ONGOING_EVENT != 0)
            val channel = manager.getNotificationChannel(note.channelId)
            assertTrue(channel.importance <= NotificationManager.IMPORTANCE_LOW)
            assertNull(channel.sound)
            assertFalse(channel.shouldVibrate())
            assertEquals(context.getString(R.string.pause), note.actions.single().title)
            val pause = shadowOf(note.actions.single().actionIntent).savedIntent
            assertEquals(RemoteNotificationService::class.java.name, pause.component?.className)
        } finally { driver.destroy() }
    }

    @Test fun statusPausePersistsOnlyTheRemoteToggle() = runBlocking {
        val driver = Robolectric.buildService(RemoteNotificationService::class.java).create()
        val settings = SettingsManager(context)
        try {
            settings.saveNotification(NotificationCategory.LOCAL, false)
            val note = shadowOf(driver.get()).lastForegroundNotification
            val pause = shadowOf(note.actions.single().actionIntent).savedIntent
            assertEquals(android.app.Service.START_NOT_STICKY, driver.get().onStartCommand(pause, 0, 1))
            val persisted = async(Dispatchers.IO) { settings.notificationOptions.first { !it.remote } }
            withTimeout(5_000) {
                while (!persisted.isCompleted) {
                    shadowOf(android.os.Looper.getMainLooper()).idle()
                    delay(10)
                }
            }
            assertEquals(NotificationOptions(false, false, true), persisted.await())
            shadowOf(android.os.Looper.getMainLooper()).idle()
        } finally { driver.destroy() }
    }

    @Test fun distinctQuestionsPublishPrivatelyAndAreDismissedIndependently() {
        val publisher = RemoteAlertPublisher(context)
        val ledger = publisher.ledger { "Desktop" }
        val a = RemotePendingAlert("unpublished-session", "event", true)
        val b = a.copy(sessionId = "other", approval = false)
        fun feed(vararg items: RemotePendingAlert) = RemoteInteractionFeed(
            listOf(RemoteInteractionSource("agora-desktop", "native", items.toList())))
        val device = "https://server.test/"
        val approval = alertTarget(device, "agora-desktop", "native", a.sessionId)
        ledger.apply(device, feed(a, b), null)
        assertEquals(2, active().size)
        val titles = active().map { it.notification.extras.getString(Notification.EXTRA_TITLE) }.toSet()
        assertEquals(setOf(context.getString(R.string.alerts_remote_approval),
            context.getString(R.string.alerts_remote_question)), titles)
        for (item in active()) {
            assertEquals(Notification.VISIBILITY_PRIVATE, item.notification.visibility)
            assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(item.notification.channelId).importance)
            val intent = shadowOf(item.notification.contentIntent).savedIntent
            assertEquals(MainActivity::class.java.name, intent.component?.className)
            val target = intent.getStringExtra(MainActivity.EXTRA_CONVERSATION_ID)!!
            assertEquals(item.tag, target)
            assertFalse(target.contains(a.sessionId))
            assertFalse(target.contains(device))
        }
        ledger.apply(device, feed(a), null)
        assertEquals(approval, active().single().tag)
        RemoteAlertPublisher(context).retainDevices(listOf(device))
        assertEquals(1, active().size)
        RemoteAlertPublisher(context).retainDevices(emptyList())
        assertTrue(active().isEmpty())
        publisher.ledger { "Desktop" }.apply(device, feed(a), null)
        clearDisabledCompletions(context, NotificationOptions(local = false, task = false))
        assertEquals(1, active().size)
        clearDisabledCompletions(context, NotificationOptions(remote = false))
        assertTrue(active().isEmpty())
    }

    @Test fun retiredPauseCannotTurnOffTheReplacementMonitor() = runBlocking {
        val old = Robolectric.buildService(RemoteNotificationService::class.java).create()
        val prior = try {
            shadowOf(old.get()).lastForegroundNotification.actions.single().actionIntent
        } finally {
            old.destroy()
        }
        val replacement = Robolectric.buildService(RemoteNotificationService::class.java).create()
        try {
            val live = replacement.get()
            val current = shadowOf(live).lastForegroundNotification.actions.single().actionIntent
            assertNotEquals(prior, current)
            live.onStartCommand(shadowOf(prior).savedIntent, 0, 3)
            assertEquals(3, shadowOf(live).stopSelfResultId)
            assertTrue(SettingsManager(context).notificationOptions.first().remote)
        } finally {
            replacement.destroy()
        }
    }

    @Test fun revokedOldCredentialCannotDismissAnAlertForTheSameRepairedAddress() = runBlocking {
        shadowOf(manager).setNotificationsEnabled(true)
        val driver = Robolectric.buildService(RemoteNotificationService::class.java).create()
        val address = "http://fixture.invalid:7435/"
        val item = REMOTE_TARGET + remoteAlertHash(address) + "/session"
        val cancelled = mutableListOf<String>()
        val ledger = RemoteAlertLedger({ _, _, _, _ -> true }, { cancelled += it }, mapOf(item to "event"))
        val client = mockk<FiloClient>()
        every { client.address } returns address
        try {
            for (status in listOf(401, 403)) {
                var current = true
                coEvery { client.interactions() } coAnswers {
                    current = false
                    throw FiloHttpException(status)
                }
                withTimeout(2_000) { driver.get().monitor(client, ledger, Semaphore(1)) { current } }
                assertFalse(current)
                assertTrue(cancelled.isEmpty())
            }
            coEvery { client.interactions() } throws FiloHttpException(403)
            val poll = launch(start = CoroutineStart.UNDISPATCHED) {
                driver.get().monitor(client, ledger, Semaphore(1)) { true }
            }
            try {
                assertEquals(listOf(item), cancelled)
            } finally {
                poll.cancelAndJoin()
            }
        } finally {
            driver.destroy()
        }
    }
}

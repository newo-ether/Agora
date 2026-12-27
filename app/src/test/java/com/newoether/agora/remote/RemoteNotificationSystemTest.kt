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
import kotlinx.coroutines.channels.Channel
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
}

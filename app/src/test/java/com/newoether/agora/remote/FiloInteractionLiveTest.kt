package com.newoether.agora.remote

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import com.newoether.agora.R
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Read-only, opt-in check against a real paired gateway with a pre-seeded disposable prompt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FiloInteractionLiveTest {
    @Test fun coldEncryptedMonitorPublishesAnActualPendingRequestAndAdmitsTheSession() = runBlocking {
        assumeTrue(System.getenv("FILO_TEST_NATIVE_DISPOSABLE") == "1" &&
            System.getenv("FILO_TEST_INTERACTIONS") == "1")
        val address = requireNotNull(System.getenv("FILO_TEST_URL"))
        val token = File(requireNotNull(System.getenv("FILO_TEST_TOKEN_FILE"))).readText().trim()
        val thread = File(requireNotNull(System.getenv("FILO_TEST_THREAD_FILE"))).readText().trim()
        val source = requireNotNull(System.getenv("FILO_TEST_NATIVE_SOURCE"))
        val kind = requireNotNull(System.getenv("FILO_TEST_INTERACTION_TYPE"))
        val client = FiloClient(address, token)
        val reader = RemoteInteractionReader(client)
        val context = RuntimeEnvironment.getApplication()
        val manager = context.getSystemService(NotificationManager::class.java)
        val publisher = RemoteAlertPublisher(context)
        val ledger = publisher.ledger { "Lab" }
        assertNull(client.adapters)
        val feed = reader.next()
        val found = feed.sources.single { it.id == source }
        assertFalse(found.partial)
        val item = found.pending.singleOrNull { it.sessionId == thread }
        if (kind == "clear") {
            assertNull(item)
        } else {
            require(kind == "approval" || kind == "question")
            assertNotNull(item)
            assertEquals(kind == "approval", item!!.approval)
            val target = alertTarget(client.address, source, found.nativeScopeId, thread)
            ledger.apply(client.address, feed, null)
            val notification = manager.activeNotifications.single { it.tag == target }.notification
            val label = if (item.approval) R.string.alerts_remote_approval else R.string.alerts_remote_question
            assertEquals(context.getString(label), notification.extras.getString(Notification.EXTRA_TITLE))
            assertFalse(notification.extras.toString().contains(thread))
            assertFalse(notification.extras.toString().contains(token))
            val refreshed = reader.next().sources.single { it.id == source }
            assertTrue(refreshed.pending.contains(item))
            client.connect()
            val adapter = client.adapters!!.single { it.id == source }
            assertEquals(found.nativeScopeId, adapter.nativeScopeId)
            val scoped = client.scoped(RemoteAccessPath(source, nativeScopeId = found.nativeScopeId))
            val prompt = scoped.conversation(thread).runtime?.question
            assertNotNull(prompt)
            assertEquals(item.approval, !prompt?.approval.isNullOrEmpty())
            ledger.visible(target)
            assertTrue(manager.activeNotifications.none { it.tag == target })
        }
    }
}

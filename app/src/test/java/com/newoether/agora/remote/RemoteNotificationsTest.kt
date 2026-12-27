package com.newoether.agora.remote

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.newoether.agora.data.NotificationCategory
import com.newoether.agora.data.NotificationOptions
import com.newoether.agora.service.NotificationOrigins
import com.newoether.agora.viewmodel.AskUserController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class RemoteNotificationsTest {
    private val source = "agora-desktop"
    private val address = "https://desktop.test/"
    private val token = "c".repeat(64)
    private val scope = "home_native"
    private val session = "session-A"
    private val alert = RemotePendingAlert(session, "event-1", true)
    private val target = alertTarget(address, source, scope, session)
    private fun feed(vararg alerts: RemotePendingAlert, partial: Boolean = false) =
        RemoteInteractionFeed(listOf(RemoteInteractionSource(source, scope, alerts.toList(), partial)))

    @Test fun defaultsAreIndependentAndRequirePermissionAndPairing() {
        val initial = NotificationOptions.read(emptyPreferences())
        for (category in NotificationCategory.entries) {
            assertTrue(initial[category])
            val off = NotificationOptions.read(preferencesOf(category.key to false))
            NotificationCategory.entries.forEach { assertEquals(it != category, off[it]) }
        }
        for (i in 0..7) assertEquals(i == 7, shouldMonitor(i.and(4) != 0, i.and(2) != 0, i.and(1) != 0))
    }

    @Test fun taskAndLoopQuestionsKeepTheirOriginAfterReturningToOrdinaryChat() = runBlocking {
        val controller = AskUserController()
        val taskOnly = NotificationOptions(local = false)
        for (kind in listOf("task", "loop")) {
            val request = NotificationOrigins.during(session, kind) {
                assertTrue(taskOnly[NotificationOrigins.category(session)])
                assertFalse(taskOnly[NotificationOrigins.category("another")])
                controller.open(session, "Color?", listOf("Blue"), false, false)
            }
            assertTrue(taskOnly[request.notificationCategory])
            assertFalse(taskOnly[NotificationOrigins.category(session)])
        }
        runCatching { NotificationOrigins.during(session, "task") { error("abandoned") } }
        assertEquals(NotificationCategory.LOCAL, NotificationOrigins.category(session))
        assertEquals(NotificationCategory.LOCAL, NotificationOrigins.category(null))
    }

    @Test fun coldStartForegroundBackgroundDeduplicationResolutionAndRemoval() {
        val posts = mutableListOf<String>()
        val cancellations = mutableListOf<String>()
        val ledger = RemoteAlertLedger({ key, _, _, _ -> posts.add(key) }, cancellations::add)
        ledger.apply(address, feed(alert), target)
        assertTrue(posts.isEmpty())
        ledger.apply(address, feed(alert), null)
        ledger.apply(address, feed(alert), "other-conversation")
        assertEquals(listOf(target), posts)
        ledger.apply(address, feed(partial = true), null)
        assertTrue(cancellations.isEmpty())
        ledger.apply(address, feed(alert.copy(eventId = "another", approval = false)), null)
        assertEquals(listOf(target, target), posts)
        assertEquals(listOf(target), cancellations)
        ledger.visible(target)
        ledger.apply(address, feed(alert.copy(eventId = "another")), null)
        assertEquals(2, posts.size)
        ledger.apply(address, feed(), null)
        ledger.apply(address, feed(alert), null)
        ledger.apply("https://other/", feed(alert), null)
        ledger.retainDevices(listOf(address))
        assertEquals(4, posts.size)
        assertEquals(posts.last(), cancellations.last())
        ledger.retainDevices(emptyList())
        assertEquals(target, cancellations.last())
        assertFalse(target.contains(session))
        assertFalse(target.contains(address))
        assertNotEquals(target, alertTarget(address, source, "other-scope", session))
    }

    @Test fun stickyRestartDoesNotReAlertAndFailedDeliveryCanRetry() {
        val cancelled = mutableListOf<String>()
        var tries = 0
        val ledger = RemoteAlertLedger({ _, _, _, _ -> ++tries > 1 }, cancelled::add,
            mapOf(target to alert.eventId))
        ledger.apply(address, feed(alert), null)
        assertEquals(0, tries)
        ledger.apply(address, feed(), null)
        assertEquals(listOf(target), cancelled)
        repeat(4) { ledger.apply(address, feed(alert), null) }
        assertEquals(2, tries)
    }

    @Test fun legacyGatewayChecksMoreThanOneBatchAndDoesNotRequireAnActiveTurn() = runBlocking {
        val sessions = (0..30).map { RemoteSession(it.toString(), "", "", 1, "active") }
        val page = RemoteSessionPage(sessions, null, listOf(RemoteSessionStatus("0", requestId = "no-turn")))
        val calls = mutableListOf<Int>()
        val items = legacyPending(page) { batch ->
            calls += batch.size
            listOf(RemoteSessionStatus(batch.last(), requestId = "found", approval = true))
        }
        assertEquals(listOf(12, 12, 6), calls)
        assertEquals(listOf("0", "12", "24", "30"), items.map { it.sessionId })
        assertFalse(items[0].approval)
        assertTrue(items.last().approval)
    }

    @Test fun legacyGatewayLoadsDeferredQuestionsBeyondTheFirstPage() = runBlocking {
        val row = RemoteSession(session, "", "", 1, "idle")
        val adapter = RemoteInteractionSource(source, "home", emptyList())
        val pages = listOf(RemoteSessionPage(emptyList(), "older"),
            RemoteSessionPage(listOf(row), null, listOf(RemoteSessionStatus(session, requestId = "q"))))
        val result = legacyRoster(adapter, { pages[if (it == null) 0 else 1] }, { error("unexpected request") })
        assertFalse(result.partial)
        assertEquals(session, result.pending.single().sessionId)
        val loop = legacyRoster(adapter, { pages.last().copy(nextCursor = "repeat") }, { error("unexpected request") })
        assertTrue(loop.partial)
        assertEquals(1, loop.pending.size)
    }

    @Test fun invalidSourceAndSessionCannotCreateNavigationInput() {
        for (bad in listOf("", "../anything", "a\\b", ".", "..", "\n")) {
            assertThrows(IllegalArgumentException::class.java) { feed(alert.copy(sessionId = bad)).validated() }
        }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteInteractionFeed(listOf(RemoteInteractionSource("../../other", "s", listOf(alert)))).validated()
        }
        assertThrows(IllegalArgumentException::class.java) { feed(alert, alert).validated() }
        assertThrows(IllegalArgumentException::class.java) {
            RemoteInteractionFeed(listOf(RemoteInteractionSource(source, "", listOf(alert)))).validated()
        }
    }

    private fun client(handler: (String) -> String): FiloClient {
        val calls = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            check(req.method == "GET")
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(handler(req.url.encodedPath).toResponseBody()).build()
        }.build()
        return applicationFixtureClient(address, token, calls)
    }

    @Test fun coldTapDiscoversAnotherDeviceAndSourceWhileRejectingChangedAuthority() = runBlocking {
        val paths = mutableListOf<String>()
        val client = client { path ->
            paths += path
            when (path) {
                "/v1/interactions" -> """{"sources":[{"id":"agora-desktop","nativeScopeId":"home_native",
                    "pending":[{"sessionId":"session-A","eventId":"confirmed"}]}]}"""
                "/v1/info" -> """{"protocolVersion":2,"extensions":{"multiAdapter":1,"sourceCatalog":2},
                    "adapters":[],"sources":[{"id":"agora-desktop","family":"agora","origin":"desktop",
                    "state":"connected","nativeScopeId":"home_native","capabilities":{"live":true,"history":true}}]}"""
                "/v1/adapters/agora-desktop/sessions" -> """{"sessions":[],"nextCursor":null}"""
                else -> error("unexpected request")
            }
        }
        val pending = RemoteInteractionReader(client).next()
        assertEquals(session, pending.sources.single().pending.single().sessionId)
        assertEquals(listOf("/v1/interactions"), paths)
        val state = MutableStateFlow(RemoteState(
            devices = listOf(RemoteDevice(address, "Home", address)),
            deviceId = "other", restoring = false,
        ))
        val navigator = RemoteNotificationNavigator(state, { client }, { 0L }, { _, base, _ ->
            state.value = state.value.copy(devices = listOf(state.value.devices.single().copy(
                adapters = base.adapters!!, multiAdapter = true)))
        }, { state.value = state.value.copy(deviceId = it) },
            { state.value = state.value.copy(adapterSelections = mapOf(address to it)) },
            { state.value = state.value.copy(session = it) })
        assertFalse(navigator.open(alertTarget(address, source, "revoked", session)))
        assertEquals("other", state.value.deviceId)
        assertTrue(navigator.open(target))
        assertEquals(address, state.value.deviceId)
        assertEquals(source, state.value.selectedAdapter.id)
        assertEquals(session, state.value.session?.id)
        assertFalse(state.value.verifiedSessionAccess)
    }
}

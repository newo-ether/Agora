package com.newoether.agora.remote

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RemoteTerminalCatalogTest {
    private val capabilities = RemoteCapabilities(history = true, live = true, rename = true)
    private val user = RemoteAdapter("opencode", "opencode", "cli", "connected",
        nativeScopeId = "user-scope", capabilities = capabilities.copy(uploads = true))
    private val elevated = user.copy(id = "opencode-admin", nativeScopeId = "sshd-scope", capabilities = capabilities)
    private val device = RemoteDevice("pc", "Desktop", "http://localhost", multiAdapter = true, adapters = listOf(user, elevated))
    private val state = RemoteState(deviceId = device.id, devices = listOf(device),
        adapterSelections = mapOf(device.id to user.id))

    private fun row(source: RemoteAdapter): RemoteSession = RemoteSession(
        "same-session", source.id, "", if (source == elevated) 2 else 1,
        access = RemoteSessionAccess(source.nativeScopeId, "same-reference", source.id + "-binding", source.capabilities))

    @Test fun mergedListKeepsBindingsStatusesAndTransfersSeparateEvenForEqualIds() = runBlocking {
        val reads = ConcurrentLinkedQueue<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path
            reads.add(path)
            val source = if (path.contains("/opencode-admin/")) elevated else user
            val status = if (source == elevated) "active" else "idle"
            val bytes = Json.encodeToString(RemoteSessionPage.serializer(),
                RemoteSessionPage(listOf(row(source)), null, listOf(RemoteSessionStatus("same-session", status)))).toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val client = applicationFixtureClient("http://127.0.0.1:${server.address.port}/", "a".repeat(64))
            val merged = requireNotNull(state.readTerminalSections(client) { state })
            val rows = merged.catalogSessions()
            assertEquals(listOf(elevated.id, user.id), rows.map { it.title })
            assertEquals(setOf("/v1/adapters/opencode/sessions", "/v1/adapters/opencode-admin/sessions"), reads.toSet())
            val admin = requireNotNull(merged.forCatalogRow(rows.first()))
            val ordinary = requireNotNull(admin.forCatalogRow(rows.last()))
            assertEquals(elevated.id, admin.selectedAdapter.id)
            assertEquals(user.id, ordinary.selectedAdapter.id)
            assertEquals("opencode-admin-binding", admin.copy(session = rows.first()).accessPath?.binding)
            assertEquals("opencode-binding", ordinary.copy(session = rows.last()).accessPath?.binding)
            assertFalse(admin.capabilitiesFor(rows.first()).uploads)
            assertTrue(ordinary.capabilitiesFor(rows.last()).uploads)
            assertEquals("idle", merged.sessionStatuses[ordinary.sessionKey("same-session")]?.status)
            assertEquals("active", merged.sessionStatuses[admin.sessionKey("same-session")]?.status)
            assertEquals(rows, admin.catalogSessions())
            val disconnected = merged.copy(devices = listOf(device.copy(adapters = listOf(user, elevated.copy(state = "disconnected")))))
            assertNull(disconnected.forCatalogRow(rows.first()))
            assertNull(merged.forCatalogRow(rows.first().copy(access = rows.last().access)))
            assertNull(state.readTerminalSections(client) { disconnected })
            assertEquals(listOf(user.id), disconnected.catalogSessions().map { it.title })
            val fresh = requireNotNull(disconnected.readTerminalSections(client) { disconnected })
            assertTrue(fresh.otherTerminals!!.sessions.isEmpty())
            assertNull(fresh.forCatalogRow(rows.first()))
            assertNull(merged.copy(deviceId = "different").forCatalogRow(rows.first()))
        } finally { server.stop(0) }
    }
}

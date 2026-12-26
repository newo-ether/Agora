package com.newoether.agora.remote

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Real Filo encrypted HTTP, using an explicitly selected seeded session. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FiloNativeClientLiveTest {
    @Test fun discoverReadAndSubscribe() = runBlocking {
        val file = System.getenv("FILO_TEST_INTEROP_FILE")
        val owner = System.getenv("FILO_TEST_NATIVE_SOURCE")
        val id = System.getenv("FILO_TEST_NATIVE_SESSION")
        assumeTrue(!file.isNullOrBlank() && !id.isNullOrBlank() && !owner.isNullOrBlank())
        val (address, key) = File(file!!).readLines()
        require(address.startsWith("http://127.0.0.1:"))
        val root = FiloClient(address, key)
        root.connect()
        val info = root.adapters.orEmpty().single { it.id == owner }
        assertEquals(RemoteDeviceStatus.CONNECTED, info.status)
        val client = root.scoped(RemoteAccessPath(info.id, nativeScopeId = info.nativeScopeId))
        val row = client.sessions().sessions.single { it.id == id }
        assertTrue(row.updatedAt in 1..10_000_000_000)
        val access = requireNotNull(row.access)
        val chat = root.scoped(RemoteAccessPath(info.id, access.binding, access.nativeScopeId))
        if (access.capabilities.models) assertTrue(client.models().isNotEmpty())
        if (info.origin == "cli") assertFalse(access.capabilities.create)
        val page = chat.conversation(row.id)
        assertFalse(page.nodes.isEmpty())
        assertEquals(page.nodes.size, page.nodes.map { it.id }.toSet().size)
        assertNotNull(page.runtime)
        val want = System.getenv("FILO_TEST_NATIVE_TEXT").orEmpty()
        if (want.isNotEmpty()) assertTrue(page.messages.any { it.role == "assistant" && want in it.text })
        page.nodes.firstOrNull { it.activity?.type == "tool" }?.let { node ->
            val tool = chat.toolPayload(row.id, node.id, node.revision)
            assertFalse(tool.toolName.isNullOrBlank())
        }
        page.nextCursor?.let { cursor ->
            val more = chat.conversation(row.id, cursor)
            assertNotEquals(cursor, more.nextCursor)
        }
        if (access.capabilities.live) {
            val initial = withTimeout(25000L) { chat.events(row.id).first() }
            assertEquals(access.binding, initial.access?.binding)
            assertTrue(initial.nodes.isNotEmpty())
        }
    }
}

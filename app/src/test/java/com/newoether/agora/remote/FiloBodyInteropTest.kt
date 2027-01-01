package com.newoether.agora.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Only the opt-in encrypted Go test fixture on loopback. No saved connections. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FiloBodyInteropTest {
    @Test fun encryptedBodyHistoryAndInteractiveTimelineStayIndependent() = runBlocking {
        val endpoint = System.getenv("FILO_BODY_FIXTURE_URL").orEmpty()
        assumeTrue("Opt-in isolated Go Filo fixture", endpoint.isNotEmpty())
        require(endpoint.matches(Regex("http://127[.]0[.]0[.]1:[0-9]+/")))
        val root = FiloClient(endpoint, "a".repeat(64))
        root.connect()
        val adapter = root.adapters!!.single()
        assertTrue(adapter.bodyHistory)
        val client = root.scoped(RemoteAccessPath(adapter.id, null, adapter.nativeScopeId))
        val id = "11111111-1111-4111-8111-111111111111"
        val first = client.historyBodies(id, null, "user", 8)
        assertTrue(first.page.access!!.capabilities.history)
        assertEquals(1700000000123L, first.page.messages.single().timestamp)
        assertEquals(4000, first.page.messages.single().text.length)
        assertNull(first.page.nextCursor)
        val token = first.fields.textCursors.getValue("long")
        val last = client.historyBodies(id, token, "user", 1)
        assertEquals("needle", last.page.messages.single().text)
        assertTrue(last.fields.textCursors.isEmpty())
        assertTrue(client.searchBodies(id, null, "user", 2, "NEEDLE").page.messages.single().text.endsWith("needle"))
        assertTrue(client.historyBodies(id, null, "assistant", 2).page.messages.isEmpty())
        assertEquals("thought", client.conversation(id).messages.single().activity?.type)
    }
}

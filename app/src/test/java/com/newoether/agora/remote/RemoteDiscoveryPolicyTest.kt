package com.newoether.agora.remote

import org.junit.Assert.*
import org.junit.Test

class RemoteDiscoveryPolicyTest {
    private val online = RemoteDeviceStatus.CONNECTED
    private val legacy = RemoteAdapter.legacy(online)
    private val sources = RemoteSource.entries.map { RemoteAdapter(it.id, it.family, it.origin, "connected") }

    @Test fun onlyNegotiatedDesktopUsesTurnScopedGrants() {
        val candidates = sources + legacy + legacy.copy(id = "unknown")
        assertEquals(listOf("codex-desktop"), candidates.filter { it.usesDesktopTurnGrant }.map { it.id })
    }

    @Test fun discoverySeparatesAbsentAndExplicitlyEmptyCatalogs() {
        val device = RemoteDevice("id", "Computer", "address", adapters = sources, multiAdapter = true)
        for (admit in listOf(false, true)) {
            val empty = device.withDiscovery(online, emptyList(), admit)
            assertTrue(empty.multiAdapter)
            assertTrue(empty.adapters.isEmpty())
            val old = device.withDiscovery(online, listOf(legacy), admit)
            assertFalse(old.multiAdapter)
            assertTrue(old.adapters.isEmpty())
            val absent = device.withDiscovery(online, null, admit)
            assertFalse(absent.multiAdapter)
            assertEquals(if (admit) emptyList() else sources, absent.adapters)
            val full = old.withDiscovery(online, sources, admit)
            assertEquals(sources, full.adapters)
            assertTrue(full.multiAdapter)
            assertEquals(if (admit) online else device.status, full.status)
        }
    }

    @Test fun pendingProgressDoesNotInventAModelName() {
        val user = RemoteMessage("u", "turn", null, "user", "hello", 1)
        val active = RemoteRuntime("active", "turn", activeTurnHasUserMessage = true)
        val page = bodyPage(listOf(user), null, emptyList())
        val stub = projectRemoteTopology(page.nodes, active).last().stub
        assertEquals("remote-active-turn", stub.id)
        assertNull(stub.modelName)
        for (source in sources) {
            val tail = projectRemoteMessages(listOf(user), active, source.id).last()
            assertEquals(stub.id, tail.id)
            assertNull(tail.modelName)
        }
    }
}

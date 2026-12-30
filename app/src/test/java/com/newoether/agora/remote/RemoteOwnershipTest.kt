package com.newoether.agora.remote

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class RemoteOwnershipTest {
    @Test fun invalidationFencesCancellationWithoutChangingSelection() = runTest {
        val reads = RemoteReadLifetime(this)
        reads.changeSelection()
        assertTrue(reads.changeVisibility(true))
        assertFalse(reads.changeVisibility(true))
        val generation = reads.generation
        val selected = reads.selection
        var generationAtExit: Long? = null
        reads.poll {
            try {
                awaitCancellation()
            } finally {
                generationAtExit = reads.generation
            }
        }
        yield()
        reads.invalidate()
        yield()
        assertEquals(generation + 1, generationAtExit)
        assertEquals(selected, reads.selection)
        assertTrue(reads.visible)
    }

    @Test fun evictedRouteKeepsOriginUntilNativeScopeOrConnectionChanges() {
        val address = "http://127.0.0.1/"
        fun client() = FiloClient(address, "a".repeat(64))
        var base: FiloClient? = client()
        val adapter = RemoteAdapter("desktop", "codex", "desktop", "connected", nativeScopeId = "first")
        val device = RemoteDevice(address, "device", address, adapters = listOf(adapter), multiAdapter = true)
        val snapshot = RemoteState(devices = listOf(device), deviceId = address)
        val state = MutableStateFlow(snapshot)
        val routes = RemoteClientScope(state) { base?.takeIf { connected -> connected.address == it } }
        val captured = requireNotNull(routes.clientFor(snapshot))
        assertSame(captured, routes.clientFor(snapshot))
        routes.forgetDevice(address)
        assertNotSame(captured, routes.clientFor(snapshot))
        assertTrue(routes.sameSource(snapshot, captured))
        val second = device.copy(adapters = listOf(adapter.copy(nativeScopeId = "second")))
        state.value = snapshot.copy(devices = listOf(second))
        assertFalse(routes.sameSource(snapshot, captured))
        assertTrue(routes.sameConnection(address, captured))
        state.value = snapshot
        base = client()
        assertFalse(routes.sameConnection(address, captured))
        assertFalse(routes.sameSource(snapshot, captured))
        base = null
        assertNull(routes.clientFor(snapshot))
    }

    @Test fun legacyClientCannotOutliveUpgradeToNamedAdapters() {
        val base = FiloClient("http://127.0.0.1/", "a".repeat(64))
        val device = RemoteDevice(base.address, "device", base.address)
        val legacy = RemoteState(devices = listOf(device), deviceId = device.id)
        val state = MutableStateFlow(legacy)
        val routes = RemoteClientScope(state) { base }
        assertSame(base, routes.clientFor(legacy))
        assertTrue(routes.sameSource(legacy, base))
        state.value = legacy.copy(devices = listOf(device.copy(multiAdapter = true)))
        assertFalse(routes.sameSource(legacy, base))
    }

    @Test fun classifiedNoticeRetainsItsOriginalSelectionAfterNewSelectionAndClose() = runTest {
        var selection = 1L
        val notices = RemoteNoticeSink({ selection }, { 0 })
        val error = java.io.IOException("no response")
        val failure = requireNotNull(notices.trace("read_failed", error, notify = false))
        val original = RemoteNotice("read_failed", failure, selection)
        selection++
        notices.send(original)
        notices.trace("page_failed", error)
        notices.close()
        val received = notices.notices.toList()
        assertEquals(2, received.size)
        assertSame(original, received.first())
        assertEquals(selection, received.last().selection)
    }
}

package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteCliCatalogTest {
    private val caps = RemoteCapabilities(history = true, liveTerminalCatalog = true)
    private val terminal = RemoteAdapter("codex-cli", "codex", "cli", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val access = RemoteSessionAccess("scope", "canonical", "binding", caps)
    private val waiting = RemoteSession("id", "", "", 1, status = "idle", access = access)
    private val named = waiting.copy(id = "real", title = "New Chat checklist", access = null)

    private fun listing(source: RemoteAdapter = terminal, rows: List<RemoteSession> = emptyList()) =
        RemoteState(deviceId = "device", restoring = false, sessions = rows,
            devices = listOf(RemoteDevice("device", "Host", "test", RemoteDeviceStatus.CONNECTED,
                adapters = listOf(source), multiAdapter = true)))

    @Test fun historicalAliasesRequireAnExplicitLiveCatalogEvenIfTheRowClaimsLiveAccess() {
        for ((id, family) in listOf("deepseek-harness" to "deepseek", "opencode" to "opencode")) {
            for (flag in listOf(null, false, true)) {
                val optional = if (flag == null) "" else ""","liveTerminalCatalog":$flag"""
                val descriptor = Json.decodeFromString(RemoteAdapter.serializer(), """
                    {"id":"$id","family":"$family","origin":"cli","state":"connected",
                     "nativeScopeId":"scope","capabilities":{"history":true,"live":true$optional}}
                """)
                val state = listing(descriptor, listOf(waiting.copy(status = "running"), named))
                assertEquals(flag == true, descriptor.isTerminalRoster)
                val expected = if (flag == true) listOf("id", "real") else listOf("real")
                assertEquals(expected, state.catalogSessions().map { it.id })
                assertFalse(state.capabilitiesFor(waiting).idleSend)
                assertFalse(state.capabilitiesFor(waiting).liveTerminalCatalog)
            }
        }
    }

    @Test fun originFamilyScopeAndReadGrantMustMatchAndTurnStatusNeverCountsAsAnOwner() {
        val active = waiting.copy(status = "active")
        for (source in listOf(
            terminal.copy(id = "deepseek-desktop", family = "deepseek", origin = "desktop"),
            terminal.copy(id = "deepseek-service", family = "deepseek", origin = "service"),
            terminal.copy(id = "deepseek-harness", family = "deepseek", origin = "desktop"),
            terminal.copy(family = "other"), terminal.copy(origin = "desktop"), terminal.copy(id = "unknown"),
            terminal.copy(nativeScopeId = "other"), terminal.copy(state = "disconnected"),
            terminal.copy(capabilities = caps.copy(history = false)),
        )) {
            assertTrue(source.id, listing(source, listOf(active)).catalogSessions().isEmpty())
        }
        for (title in listOf("", "\t\u200b", " id ", " \u200eneW\u00a0 CHAT ", " 新会话 ")) {
            val original = waiting.copy(title = title)
            val row = listing(terminal.copy(capabilities = RemoteCapabilities(history = true)),
                listOf(original)).catalogSessions(setOf("新会话")).single()
            assertEquals(original, row)
            assertEquals("Localized", row.catalogDisplayTitle("Localized", setOf("新会话")))
        }
        assertEquals(named.title, named.catalogDisplayTitle("Localized", emptySet()))
    }

    private fun TestScope.watch(state: MutableStateFlow<RemoteState>, client: FiloClient) =
        RemoteCatalogObserver(backgroundScope, state, { true }, { 1L }, { client }, { client }, {}) { e, _ -> throw e }
            .also { it.start() }

    @Test fun emptyRosterRediscoversIdleTerminalAndReplacesItOnResumeOrExitWithoutViewport() = runTest {
        val state = MutableStateFlow(listing())
        val client = mockk<FiloClient>()
        val resumed = waiting.copy(id = "resumed", title = "New Chat", status = null)
        coEvery { client.sessions(null) } returnsMany listOf(waiting, resumed, null, waiting).map {
            RemoteSessionPage(listOfNotNull(it), null)
        }
        val observer = watch(state, client)
        try {
            for ((index, row) in listOf(waiting, resumed, null, waiting).withIndex()) {
                advanceTimeBy(1500)
                observer.observe("device", state.value.confirmationPath, state.value.sessions.map { it.id })
                advanceTimeBy(1500)
                runCurrent()
                assertEquals(listOfNotNull(row), state.value.catalogSessions())
                coVerify(exactly = index + 1) { client.sessions(null) }
            }
        } finally { observer.cancel() }
        advanceTimeBy(6000)
        runCurrent()
        coVerify(exactly = 4) { client.sessions(null) }
    }

    @Test fun refreshCountsContributingPagesWithFreshCursorsAndDoesNotOverwriteConcurrentPagination() = runTest {
        val previous = listOf(waiting, named.copy(listCursor = "old"))
        val state = MutableStateFlow(listing(rows = previous).copy(sessionCursor = "stale"))
        val client = mockk<FiloClient>()
        val second = named.copy(listCursor = "new")
        val next = CompletableDeferred<RemoteSessionPage>()
        coEvery { client.sessions(null) } returns RemoteSessionPage(listOf(waiting), "gap")
        coEvery { client.sessions("gap") } returns RemoteSessionPage(emptyList(), "duplicate")
        coEvery { client.sessions("duplicate") } returns RemoteSessionPage(listOf(waiting), "new")
        coEvery { client.sessions("new") } returns RemoteSessionPage(listOf(second), "more")
        val observer = watch(state, client)
        try {
            advanceTimeBy(3000)
            runCurrent()
            assertEquals(listOf(waiting, second), state.value.catalogSessions())
            assertEquals("more", state.value.sessionCursor)
            coVerify(exactly = 0) { client.sessions("old") }
            coEvery { client.sessions(null) } coAnswers { next.await() }
            advanceTimeBy(3000)
            runCurrent()
            val expanded = state.value.sessions + named.copy(id = "third", listCursor = "more")
            state.value = state.value.copy(sessions = expanded, sessionCursor = null)
            next.complete(RemoteSessionPage(emptyList(), null))
            runCurrent()
            assertEquals(expanded, state.value.sessions)
            assertNull(state.value.sessionCursor)
        } finally { observer.cancel() }
    }

    @Test fun nonCooperativeReadAfterLeavingAndReturningToSameRouteCannotRestoreOldRoster() = runTest {
        val state = MutableStateFlow(listing())
        val client = mockk<FiloClient>()
        val gate = CompletableDeferred<Unit>()
        coEvery { client.sessions(null) } coAnswers {
            withContext(NonCancellable) { gate.await() }
            RemoteSessionPage(listOf(waiting), null)
        }
        val observer = watch(state, client)
        advanceTimeBy(3000)
        runCurrent()
        coVerify(exactly = 1) { client.sessions(null) }
        observer.cancel()
        state.value = listing(terminal.copy(nativeScopeId = "other"))
        state.value = listing(rows = listOf(named))
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(named), state.value.catalogSessions())
    }
}

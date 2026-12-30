package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.every
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteContextSamplesTest : RemoteViewModelFixture() {
    private val caps = RemoteCapabilities(history = true, live = true, idleSend = true, models = true,
        controls = RemoteControls(compact = true))
    private val source = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val chat = session.copy(access = RemoteSessionAccess("scope", "first", "one", caps))
    private val other = session.copy(id = "other", access = RemoteSessionAccess("scope", "second", "two", caps))
    private val events = MutableSharedFlow<RemoteConversationPage>()
    private val otherEvents = MutableSharedFlow<RemoteConversationPage>()
    private val running = Json.decodeFromString<RemoteRuntime>("""
        {"status":"active","activeTurnId":"run","model":"model","contextTokens":3072,"contextWindow":4096,
         "contextBreakdown":{"systemTokens":256,"toolTokens":128,"messageTokens":2688,
           "compactEnabled":true,"compactThresholdPercent":80}}
    """.trimIndent())
    private val reduced = RemoteRuntime("idle", model = "model", completedTurnId = "compact",
        contextTokens = 512, contextWindow = 4096,
        contextBreakdown = RemoteContextBreakdown(256, 128, 128, true, 80))

    private fun page(sample: RemoteRuntime, owner: RemoteSession = chat, cursor: String? = null) =
        bodyPage(listOf(RemoteMessage("row", "run", null, "user", "x", 2)), cursor, emptyList(), sample)
            .copy(access = owner.access)

    private fun TestScope.open(): RemoteViewModel {
        every { client.adapters } returns listOf(source)
        every { client.scoped(any()) } returns client
        coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(chat, other), null)
        every { client.events(chat.id) } returns events
        every { client.events(other.id) } returns otherEvents
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true)
        runCurrent()
        vm.selectSession(chat)
        runCurrent()
        return vm
    }

    @Test fun sameTurnAndUnchangedBodyAcceptFreshBreakdownThenSmallerCompletedCompact() = runTest(dispatcher) {
        val vm = open()
        try {
            suspend fun publish(sample: RemoteRuntime) {
                events.emit(page(sample))
                runCurrent()
                val current = requireNotNull(vm.state.value.runtime)
                assertEquals(sample, current)
                assertEquals(sample.contextBreakdown, current.breakdown())
            }
            publish(running)
            val original = vm.state.value.nodes
            val larger = running.copy(contextTokens = 3328,
                contextBreakdown = running.contextBreakdown!!.copy(messageTokens = 2944))
            publish(larger)
            publish(larger.copy(contextBreakdown = RemoteContextBreakdown(288, 96, 2944, false, 90)))
            assertEquals(original, vm.state.value.nodes)
            publish(larger.copy(activeTurnId = "compact", compacting = true))
            publish(reduced)
            publish(reduced.copy(contextTokens = 256, contextBreakdown = null))
            publish(reduced.copy(contextTokens = null, contextBreakdown = null))
            publish(reduced)
        } finally { vm.setVisible(false) }
    }

    @Test fun lateHistoryCarriesRowsOnlyWhileTheLiveStreamOwnsTheEstimate() = runTest(dispatcher) {
        val history = CompletableDeferred<RemoteConversationPage>()
        coEvery { client.conversation(chat.id, "older") } coAnswers { history.await() }
        val vm = open()
        try {
            events.emit(page(running, cursor = "older"))
            runCurrent()
            vm.loadMore()
            runCurrent()
            assertTrue(vm.state.value.loadingMore)
            events.emit(page(reduced, cursor = "older"))
            runCurrent()
            assertEquals(reduced, vm.state.value.runtime)
            history.complete(bodyPage(listOf(RemoteMessage("old", "before", null, "user", "y", 1)),
                null, emptyList(), running).copy(access = chat.access))
            runCurrent()
            assertEquals(listOf("old", "row"), vm.state.value.nodes.map { it.id })
            assertEquals(reduced, vm.state.value.runtime)
            assertFalse(vm.state.value.loadingMore)
        } finally { vm.setVisible(false) }
    }

    @Test fun latePacketCannotRestoreOldUsageAfterSwitchAndReopenOfTheSameId() = runTest(dispatcher) {
        val history = CompletableDeferred<RemoteConversationPage>()
        coEvery { client.conversation(chat.id, "older") } coAnswers { withContext(NonCancellable) { history.await() } }
        val vm = open()
        try {
            events.emit(page(running, cursor = "older"))
            runCurrent()
            vm.loadMore()
            runCurrent()
            assertTrue(vm.state.value.loadingMore)
            vm.selectSession(other)
            runCurrent()
            assertNull(vm.state.value.runtime)
            val otherSample = reduced.copy(contextWindow = 8192)
            otherEvents.emit(page(otherSample, other))
            runCurrent()
            assertEquals(otherSample, vm.state.value.runtime)
            vm.selectSession(chat)
            runCurrent()
            assertNull(vm.state.value.runtime)
            events.emit(page(reduced))
            runCurrent()
            history.complete(page(running))
            runCurrent()
            assertEquals(reduced, vm.state.value.runtime)
            assertEquals(reduced.contextBreakdown, vm.state.value.runtime?.breakdown())
        } finally {
            history.cancel()
            vm.setVisible(false)
        }
    }
}

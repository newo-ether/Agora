package com.newoether.agora.remote

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
internal class RemoteComposerTest : RemoteViewModelFixture() {
    private val caps = RemoteCapabilities(history = true, live = true, idleSend = true, create = true, models = true,
        settings = listOf("model", "effort", "serviceTier"), controls = RemoteControls(composer = true))
    private val source = RemoteAdapter("agora-desktop", "agora", "desktop", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val chat = session.copy(access = RemoteSessionAccess("scope", "canonical", "binding", caps))
    private val reset = RemoteGenerationParameters(null, null, null, null, null, null)
    private val values = RemoteComposer(
        canDisable = true, thinkingEnabled = true, level = "high", efforts = listOf("low", "high"),
        webSearch = true, shell = false, nativeSearch = false, searchProvider = "openai",
        tier = "fast", systemPromptId = "", parameters = reset, defaults = reset.copy(temperature = 1f),
    )
    private val model = RemoteModel("configured", "Configured", true, listOf("none", "low", "high"), "high",
        listOf(RemoteServiceTier("fast", "Fast"), RemoteServiceTier("default", "Default")), composer = values)
    private val other = RemoteModel("other", "Other", composer = values.copy(searchProvider = "deepseek", tier = null))
    private var runtime = RemoteRuntime("idle", model = model.id, composer = values,
        contextTokens = 250, contextWindow = 8192, serviceTierKnown = true, effort = "high",
        contextBreakdown = RemoteContextBreakdown(100, 50, 100, false, 80))
    private val patch = RemoteComposerPatch(model.id)
    private val events = Channel<RemoteRuntime>(Channel.UNLIMITED)
    private fun page(current: RemoteRuntime) = bodyPage(emptyList(), null, emptyList(), current).copy(access = chat.access)

    private fun TestScope.open(): RemoteViewModel {
        every { client.adapters } returns listOf(source)
        every { client.scoped(any()) } returns client
        coEvery { client.sessions(any()) } returns RemoteSessionPage(listOf(chat), null)
        coEvery { client.models() } returns listOf(model, other)
        coEvery { client.conversation(any(), any()) } answers { page(runtime) }
        every { client.events(any()) } answers { flow {
            emit(page(runtime))
            for (incoming in events) emit(page(incoming))
        } }
        val vm = RemoteViewModel(connections, projectionDispatcher = dispatcher) { _, _ -> client }
        runCurrent()
        saveAndSelect(vm)
        vm.setVisible(true)
        runCurrent()
        vm.selectSession(chat)
        runCurrent()
        assertEquals(values, vm.state.value.composer)
        return vm
    }

    @Test fun coalescedEditsRetainConfirmedContextAndRollbackRejectedSwitch() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val writes = mutableListOf<RemoteSettings>()
        coEvery { client.updateSettings(chat.id, any()) } coAnswers {
            val change = secondArg<RemoteSettings>()
            writes += change
            gate.await()
            val next = checkNotNull(change.composer)
            if (next.groups["memory"] == false) throw IOException("denied")
            runtime = runtime.copy(composer = next.project(runtime.composer!!),
                serviceTier = if (change.updateServiceTier) change.serviceTier else runtime.serviceTier)
        }
        val vm = open()
        try {
            val owner = vm.state.value.accessOwner!!
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(shell = true)))
            runCurrent()
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(webSearch = false)))
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(groups = mapOf("todo" to false))))
            vm.updateComposer(owner, RemoteSettings(serviceTier = "default",
                updateServiceTier = true, composer = patch))
            assertEquals("default", vm.state.value.selectedServiceTier)
            assertEquals(true, vm.state.value.composer?.shell)
            assertEquals(false, vm.state.value.composer?.webSearch)
            assertEquals(listOf("todo"), vm.state.value.composer?.disabledGroups)
            assertEquals(1, writes.size)
            val old = RemoteContextBreakdown(20, 20, 10, true, 40)
            events.send(runtime.copy(contextTokens = 50, contextWindow = 4096, contextBreakdown = old,
                composer = values.copy(tier = null), title = "observed"))
            runCurrent()
            val during = vm.state.value
            assertEquals("observed", during.runtime?.title)
            assertEquals(8192, during.runtime?.contextWindow)
            assertEquals(runtime.contextBreakdown, during.runtime?.breakdown())
            assertEquals("fast", during.composer?.tier)
            gate.complete(Unit)
            runCurrent()
            assertEquals(2, writes.size)
            assertEquals(patch.copy(webSearch = false, groups = mapOf("todo" to false)), writes.last().composer)
            assertFalse(vm.state.value.settingsPending)
            assertEquals("default", vm.state.value.selectedServiceTier)
            assertEquals(null, vm.state.value.failure)
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(groups = mapOf("memory" to false))))
            assertEquals(listOf("todo", "memory"), vm.state.value.composer?.disabledGroups)
            runCurrent()
            assertEquals(listOf("todo"), vm.state.value.composer?.disabledGroups)
            assertFalse(vm.state.value.settingsPending)
            assertEquals(3, writes.size)
        } finally { vm.setVisible(false) }
    }

    @Test fun staleOwnerUnsupportedControlAndRevocationCannotWriteOrAdmitLateTools() = runTest(dispatcher) {
        val gate = CompletableDeferred<RemoteComposerTools>()
        coEvery { client.composerTools(chat.id, model.id) } coAnswers { gate.await() }
        val vm = open()
        try {
            val owner = vm.state.value.accessOwner!!
            val edit = RemoteSettings(composer = patch.copy(shell = true))
            vm.updateComposer("other", edit)
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(expectedModel = other.id, webSearch = true)))
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(googleSearch = true)))
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(budgetTokens = 4096)))
            assertNull(vm.state.value.copy(session = chat.copy(access = chat.access!!.copy(
                capabilities = caps.copy(controls = RemoteControls())))).composer)
            events.send(runtime.copy(status = "active"))
            runCurrent()
            vm.updateComposer(owner, RemoteSettings(composer = patch.copy(parameters = reset)))
            val late = async { runCatching { vm.composerTools(owner, model.id) } }
            runCurrent()
            vm.selectSession(null)
            vm.updateComposer(owner, edit)
            gate.complete(RemoteComposerTools(model.id, 0, emptyList()))
            runCurrent()
            assertTrue(late.await().isFailure)
            coVerify(exactly = 0) { client.updateSettings(any(), any()) }
            coVerify(exactly = 1) { client.composerTools(chat.id, model.id) }
        } finally { vm.setVisible(false) }
    }

    @Test fun draftEditsRemainLocalAndOnlySharedChoicesSurviveModelSwitch() = runTest(dispatcher) {
        val vm = open()
        try {
            vm.newSession()
            runCurrent()
            val owner = vm.state.value.accessOwner!!
            assertTrue(vm.state.value.isDraft)
            val draft = patch.copy(webSearch = false, nativeSearch = true, parameters = reset.copy(topP = 0.6f))
            vm.updateComposer(owner, RemoteSettings(serviceTier = "fast", updateServiceTier = true, composer = draft))
            assertEquals(true, vm.state.value.composer?.nativeSearch)
            vm.setModel(other.id)
            runCurrent()
            val selected = vm.state.value
            assertEquals(draft.copy(expectedModel = other.id, nativeSearch = null), selected.draftSettings.composer)
            assertNull(selected.selectedServiceTier)
            assertEquals(false, selected.composer?.webSearch)
            assertEquals(false, selected.composer?.nativeSearch)
            coVerify(exactly = 0) { client.updateSettings(any(), any()) }
        } finally { vm.setVisible(false) }
    }

    @Test fun draftPreviewTracksLocalEditsAndIgnoresLateInventoryAfterChangingThePrompt() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val preview = RemoteComposerPreview(model.id, listOf(RemoteSystemPrompt("p", "Review")), "p",
            8192, 32, RemoteContextBreakdown(12, 20, 0, true, 80))
        coEvery { client.composerPreview(null, any()) } coAnswers { gate.await(); preview }
        val vm = open()
        try {
            vm.newSession()
            runCurrent()
            val owner = vm.state.value.accessOwner!!
            val stale = async { runCatching { vm.composerPreview(owner, model.id) } }
            runCurrent()
            val edit = patch.copy(systemPromptId = "p")
            vm.updateComposer(owner, RemoteSettings(composer = edit))
            gate.complete(Unit)
            assertTrue(stale.await().exceptionOrNull() is IllegalStateException)
            assertEquals("p", vm.state.value.composer?.systemPromptId)
            assertEquals(32, vm.composerPreview(owner, model.id).sample()?.contextTokens)
            coVerify { client.composerPreview(null, RemoteSettings(model = model.id, composer = edit)) }
            vm.setModel(other.id)
            runCurrent()
            assertEquals("p", vm.state.value.composer?.systemPromptId)
            val reset = RemoteComposerPatch(other.id, systemPromptId = "")
            vm.updateComposer(owner, RemoteSettings(composer = reset))
            assertEquals("", vm.state.value.composer?.systemPromptId)
            assertTrue(RemoteSettings(composer = reset).body().contains("\"systemPromptId\":\"\""))
            coVerify(exactly = 0) { client.updateSettings(any(), any()) }
        } finally { vm.setVisible(false) }
    }

    @Test fun previewRejectsDuplicatePromptsWrongOwnerModelOrInconsistentTotals() {
        val prompt = RemoteSystemPrompt("id", "Review")
        val preview = RemoteComposerPreview(model.id, listOf(prompt), null,
            8192, 0, RemoteContextBreakdown(0, 0, 0, true, 80))
        assertEquals(0, preview.validated(model.id, true).sample()?.contextTokens)
        assertThrows(IllegalArgumentException::class.java) { preview.validated(model.id, false) }
        assertThrows(IllegalArgumentException::class.java) { preview.validated(other.id, true) }
        assertThrows(IllegalArgumentException::class.java) { preview.copy(contextTokens = 1).validated(model.id, true) }
        assertThrows(IllegalArgumentException::class.java) {
            preview.copy(prompts = listOf(prompt, prompt)).validated(model.id, true)
        }
        assertFalse(patch.copy(systemPromptId = "id").confirmedBy(runtime))
        assertFalse(patch.copy(systemPromptId = "").confirmedBy(runtime.copy(composer = values.copy(systemPromptId = "id"))))
    }

    @Test fun resetMustTransmitAllNullableKeysAndNoGlobalSettings() {
        val materialized = RemoteSettings(composer = patch.copy(shell = false, parameters = reset))
        val body = Json.parseToJsonElement(materialized.body()).jsonObject
        assertEquals(setOf("composer"), body.keys)
        val changes = body.getValue("composer").jsonObject
        assertEquals(setOf("shell", "expectedModel", "parameters"), changes.keys)
        assertFalse(changes.getValue("shell").jsonPrimitive.boolean)
        val parameters = changes.getValue("parameters").jsonObject
        assertEquals(6, parameters.size)
        assertTrue(parameters.values.all { it === JsonNull })
        assertEquals(reset, reset.settings().remoteParameters())
        assertNull(runtime.copy(contextBreakdown = runtime.contextBreakdown!!.copy(toolTokens = -1)).breakdown())
        assertNull(runtime.copy(contextBreakdown = runtime.contextBreakdown!!.copy(compactThresholdPercent = 101)).breakdown())
    }
}

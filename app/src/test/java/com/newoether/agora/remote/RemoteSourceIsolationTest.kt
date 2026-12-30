package com.newoether.agora.remote

import com.newoether.agora.model.ToolImageAttachment
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteSourceIsolationTest {
    private val caps = RemoteCapabilities.legacy
    private val desktop = RemoteAdapter("codex-desktop", "codex", "desktop", "connected",
        nativeScopeId = "scope", capabilities = caps)
    private val cli = desktop.copy(id = "codex-cli", origin = "cli")
    private val model = RemoteModel("model", "Model", true, listOf("low", "high", "ultra"), "low")
    private fun snapshot(source: RemoteAdapter = desktop, binding: String = "binding-a"): RemoteState = RemoteState(
        devices = listOf(RemoteDevice("device", "Computer", "address", RemoteDeviceStatus.CONNECTED,
            adapters = listOf(desktop, cli), multiAdapter = true)), deviceId = "device",
        adapterSelections = mapOf("device" to source.id), restoring = false,
        session = RemoteSession("session", "Task", "", 1, access = RemoteSessionAccess("scope", "canonical", binding, caps)),
        runtime = RemoteRuntime("active", "turn", "model", effort = "low"), models = listOf(model), hydrationEnabled = true,
    )

    @Test fun rejectedPageIdentityCannotGrantControlsOrShareTheCanonicalDraft() {
        val original = snapshot()
        val session = requireNotNull(original.session)
        val grant = requireNotNull(session.access)
        val canonical = original.owner
        assertTrue(original.verifiedSessionAccess)
        for (invalid in listOf(grant.copy(nativeScopeId = ""), grant.copy(nativeScopeId = "other"),
            grant.copy(canonicalSessionRef = " "), grant.copy(binding = " "))) {
            val stale = original.copy(session = session.copy(access = invalid))
            assertFalse(stale.verifiedSessionAccess)
            assertNotEquals(canonical, stale.owner)
            assertEquals(stale.sessionKey(session.id), stale.owner)
            assertEquals(RemoteCapabilities(history = true), stale.capabilities)
            assertFalse(stale.canSend)
            assertThrows(IllegalArgumentException::class.java) { original.withPageAccess(invalid) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            original.withPageAccess(grant.copy(canonicalSessionRef = "another"))
        }
        val renewed = original.withPageAccess(grant.copy(binding = "renewed"))
        assertTrue(renewed.verifiedSessionAccess)
        assertEquals(canonical, renewed.owner)
        assertNotEquals(original.accessOwner, renewed.accessOwner)
    }

    @Test fun onlyOriginalRoutesReceiveImplicitControlsAndExplicitRevocationAlwaysWins() {
        val implicit = caps.copy(codexControls = true)
        val empty = RemoteControls()
        val revoked = implicit.copy(controls = empty)
        for (id in RemoteSource.entries.map { it.id } + listOf(RemoteAdapter.LEGACY_DESKTOP, "unknown")) {
            val expected = when (id) {
                "codex-desktop", "codex-cli" -> RemoteControls(compact = true, permission = true, answer = true)
                "claude-desktop" -> RemoteControls(restore = true)
                else -> empty
            }
            assertEquals(id, expected, implicit.controlsFor(id))
            assertEquals(id, empty, revoked.intersect(implicit).controlsFor(id))
            assertEquals(id, empty, implicit.intersect(revoked).controlsFor(id))
        }
        assertEquals(empty, implicit.copy(live = false).controlsFor("codex-cli"))
        assertEquals(empty, implicit.copy(archive = false).controlsFor("claude-desktop"))
    }

    @Test fun explicitControlsRequireBothGrantsAndDoNotRequireSteering() {
        val all = caps.copy(activeSend = "unsupported", controls = RemoteControls(true, true, true))
        val source = RemoteAdapter("agora-desktop", "agora", "desktop", "connected", nativeScopeId = "scope", capabilities = all)
        val state = snapshot(source)
        val session = state.session!!
        val access = session.access!!
        val current = state.copy(devices = listOf(state.devices.single().copy(adapters = listOf(source))),
            session = session.copy(access = access.copy(capabilities = all.copy(controls = RemoteControls(answer = true)))))
        assertTrue(current.canReplyToPrompt)
        val later = RemoteQuestion("set", "ask-set", listOf(RemoteQuestion.Item("q0", question = "Pick", allowMultiple = true)),
            async = true)
        fun accepts(prompt: RemoteQuestion) = current.copy(runtime = RemoteRuntime("idle", question = prompt)).canReplyToPrompt
        assertTrue(accepts(later))
        assertFalse(accepts(later.copy(async = false)))
        assertFalse(accepts(later.copy(approval = "commandExecution")))
        assertFalse(accepts(later.copy(turnId = "")))
        assertEquals(listOf("A", "B"), later.reply(mapOf(1L to listOf("A", "B"))).answers["q0"])
        assertFalse(current.canSend)
        assertFalse(current.canEditPermission)
        assertFalse(current.copy(runtime = RemoteRuntime("idle", null, "model")).canCompact)
        assertFalse(current.copy(session = session).canReplyToPrompt)
    }

    @Test fun sharedCliControlsRequireBothGrantsAndNeverApplyToChildrenOrClaude() {
        val state = snapshot(cli)
        assertFalse(state.controls.permission)
        val granted = caps.copy(codexControls = true)
        val configured = state.copy(devices = listOf(state.devices.single().copy(
            adapters = listOf(cli.copy(capabilities = granted)))))
        assertFalse(configured.controls.permission)
        val session = requireNotNull(state.session)
        val admitted = configured.copy(session = session.copy(access = session.access!!.copy(capabilities = granted)))
        assertTrue(admitted.canEditPermission)
        assertTrue(admitted.canReplyToPrompt)
        assertFalse(admitted.canCompact)
        assertTrue(admitted.copy(runtime = RemoteRuntime("idle", null, "model")).canCompact)
        assertFalse(admitted.copy(session = admitted.session!!.copy(parentId = "root")).canEditPermission)
        val claude = cli.copy(id = "claude-code", family = "claude", capabilities = granted)
        assertFalse(admitted.copy(devices = listOf(state.devices.single().copy(adapters = listOf(claude))),
            adapterSelections = mapOf("device" to claude.id)).controls.permission)
    }

    @Test fun cliAndClaudeQueueOnlyForTheExactSettingsOwner() {
        for (adapter in listOf(cli, cli.copy(id = "claude-code", family = "claude"),
            cli.copy(id = "claude-desktop", family = "claude", origin = "desktop"))) {
            val base = snapshot(cli)
            val state = base.copy(devices = listOf(base.devices.single().copy(adapters = listOf(adapter))),
                adapterSelections = mapOf("device" to adapter.id))
            assertFalse(state.canQueueBehindSettings)
            val pending = state.copy(optimisticSettings = mapOf(state.settingsKey!! to RemoteSettings(effort = "high")))
            assertTrue(pending.canQueueBehindSettings)
            val session = pending.session!!
            assertFalse(pending.copy(session = session.copy(access = session.access!!.copy(binding = "other"))).canQueueBehindSettings)
        }
    }

    @Test fun restoredRowDropsArchivedGrantAndKeepsDraftUntilRefresh() = runTest {
        val base = snapshot()
        val row = base.session!!.copy(status = "archived")
        val owner = base.draftOwner(row)
        val state = base.copy(session = null, sessions = listOf(row), drafts = mapOf(owner to "keep"))
        val client = mockk<FiloClient>()
        coEvery { client.unarchiveSession(row.id) } returns Unit
        val result = state.afterManagement(row, client.changeArchive(row, restore = true))
        assertNull(result.sessions.single().status)
        assertNull(result.sessions.single().access)
        assertEquals("keep", result.drafts[owner])
        coVerify(exactly = 0) { client.archiveSession(any()) }
    }

    @Test fun familyStatusReadsAreBatchedAndCannotOverwriteAnotherSelection() = runTest {
        val state = MutableStateFlow(snapshot())
        val client = mockk<FiloClient>()
        val ids = List(14) { "worker-$it" }
        val calls = mutableListOf<List<String>>()
        val gate = CompletableDeferred<Unit>()
        coEvery { client.statuses(any()) } coAnswers {
            val requested = firstArg<List<String>>()
            calls += requested
            if (calls.size == 2) gate.await()
            requested.map { RemoteSessionStatus(it, "active", "turn") }
        }
        val job = backgroundScope.async {
            watchRemoteAgentStatuses(state, state.value.accessOwner!!, ids + "session", { client })
        }
        runCurrent()
        assertEquals(ids.chunked(12), calls)
        assertEquals("active", state.value.sessionStatuses[state.value.sessionKey(ids.first())]?.status)
        state.value = snapshot(binding = "changed")
        gate.complete(Unit)
        job.await()
        assertTrue(state.value.sessionStatuses.isEmpty())
    }

    @Test fun childPermissionsAreReadOnlyEvenWithAFullDesktopGrant() = runTest {
        val root = snapshot()
        val child = root.session!!.copy(id = "worker", parentId = "session")
        val state = MutableStateFlow(root.copy(session = child, runtime = root.runtime!!.copy(permission = "ask")))
        val client = mockk<FiloClient>()
        val mutation = RemoteSettingsMutation(backgroundScope, state, { client }, { client }, { _, _ -> true },
            { 1 }, { 1 }, { _, _, _, _ -> error("unexpected update") }, {}, { null })
        assertTrue(root.canEditPermission)
        assertFalse(state.value.canEditPermission)
        mutation.setPermission("full")
        runCurrent()
        assertEquals("ask", state.value.selectedPermission)
        assertFalse(state.value.settingsPending)
        coVerify(exactly = 0) { client.desktopControl(any(), any()) }
    }

    @Test fun permissionAndEffortStayEditableAndOnlyTheFinalChoiceReleasesSend() = runTest {
        val state = MutableStateFlow(snapshot())
        val client = mockk<FiloClient>()
        val gate = CompletableDeferred<Unit>()
        var runtime = state.value.runtime!!.copy(permission = "ask")
        val modes = mutableListOf<String>()
        coEvery { client.desktopControl(any(), any()) } coAnswers {
            modes += secondArg<String>()
            gate.await()
            runtime = runtime.copy(permission = secondArg())
        }
        coEvery { client.updateSettings(any(), any()) } coAnswers {
            runtime = runtime.copy(effort = secondArg<RemoteSettings>().effort)
        }
        coEvery { client.conversation(any(), any()) } answers { bodyPage(emptyList(), null, emptyList(), runtime) }
        val mutation = RemoteSettingsMutation(backgroundScope, state, { client }, { client }, { _, _ -> true },
            { 1 }, { 1 }, { _, _, _, page -> state.value = state.value.copy(runtime = page.runtime) }, {}, { null })
        mutation.setPermission("guardian")
        assertEquals("guardian", state.value.selectedPermission)
        runCurrent()
        mutation.setPermission("full")
        mutation.setThinkingLevel("high")
        mutation.setPermission("ask")
        assertEquals("ask", state.value.selectedPermission)
        assertEquals("high", state.value.selectedEffort)
        assertTrue(state.value.canChooseModel && state.value.canEditPermission && state.value.canEditSettings)
        assertFalse(state.value.controlling)
        var fired = 0
        repeat(2) { mutation.afterSettings { fired++ } }
        assertEquals(0, fired)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("guardian", "ask"), modes)
        assertEquals(1, fired)
        assertFalse(state.value.settingsPending)
        assertEquals("ask", state.value.runtime?.permission)
        assertEquals("high", state.value.runtime?.effort)
        coEvery { client.desktopControl(any(), any()) } throws java.io.IOException("not applied")
        mutation.setPermission("guardian")
        mutation.afterSettings { fired++ }
        runCurrent()
        assertEquals(1, fired)
        assertEquals("ask", state.value.selectedPermission)
    }

    @Test fun settingsMergeOnlyOnOneBindingAndRejectOtherCanonicalAccessWhilePending() = runTest {
        val state = MutableStateFlow(snapshot())
        val connection = mockk<FiloClient>()
        val native = mockk<FiloClient>()
        val gate = CompletableDeferred<Unit>()
        val writes = mutableListOf<RemoteSettings>()
        var runtime = state.value.runtime!!
        coEvery { native.updateSettings(any(), any()) } coAnswers {
            val settings = secondArg<RemoteSettings>()
            writes += settings
            if (writes.size == 1) gate.await()
            runtime = runtime.copy(effort = settings.effort)
        }
        coEvery { native.conversation(any(), any()) } answers {
            bodyPage(emptyList(), null, emptyList(), runtime)
        }
        val mutations = RemoteSettingsMutation(backgroundScope, state, { native }, { connection }, { _, _ -> true },
            { 1 }, { 1 }, { _, _, _, _ -> }, {}, { null })
        mutations.setThinkingLevel("high")
        runCurrent()
        mutations.setThinkingLevel("ultra")
        assertEquals("ultra", state.value.selectedEffort)
        val admitted = state.value
        state.value = admitted.copy(adapterSelections = mapOf("device" to cli.id))
        assertTrue(mutations.hasConflict(state.value))
        mutations.setThinkingLevel("high")
        assertNull(state.value.optimisticSettings[state.value.settingsKey])
        val admittedSession = requireNotNull(admitted.session)
        state.value = admitted.copy(session = admittedSession.copy(
            access = requireNotNull(admittedSession.access).copy(binding = "binding-b")))
        assertTrue(mutations.hasConflict(state.value))
        mutations.setThinkingLevel("high")
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("high", "ultra"), writes.map { it.effort })
        assertTrue(state.value.optimisticSettings.isEmpty())
        assertFalse(mutations.hasConflict(state.value))
        coVerify(exactly = 2) { native.updateSettings("session", any()) }
    }

    @Test fun stoppedCanonicalTaskKeepsBarrierUntilOriginalSourceReportsEndEvenAfterNavigation() = runTest {
        val state = MutableStateFlow(snapshot())
        val client = mockk<FiloClient>()
        var selected = 1L
        var stopCalls = 0
        val control = RemoteControl(backgroundScope, state, { client }, { _, _ -> true }, { false }, { selected }, { null })
        control.run(stoppingTurnId = "turn") { stopCalls++ }
        runCurrent()
        assertEquals(1, stopCalls)
        assertTrue(state.value.controlPending)
        val admitted = state.value
        selected++
        state.value = admitted.copy(adapterSelections = mapOf("device" to cli.id), controlling = false,
            stoppingOwner = null, stoppingTurnId = null)
        control.settle(RemoteRuntime("idle", completedTurnId = "turn"))
        assertTrue(state.value.controlPending)
        control.run { fail("An alternate path must not bypass the pending Stop") }
        state.value = state.value.copy(adapterSelections = mapOf("device" to desktop.id))
        control.settle(RemoteRuntime("active", "turn"))
        assertTrue(state.value.isStopping)
        control.settle(RemoteRuntime("idle", completedTurnId = "turn"))
        assertFalse(state.value.controlPending)
        assertFalse(state.value.isStopping)
    }

    @Test fun sharedCanonicalTextCacheNeverReturnsAnotherSourcesBodyAndLateImageIsCancelled() = runTest {
        val node = RemoteMessageNode("answer", "turn", null, "assistant", 1, "revision", 4, groupId = "group")
        val groups = projectRemoteTopology(listOf(node), RemoteRuntime("idle"))
        val state = MutableStateFlow(snapshot().copy(messageGroups = groups))
        val image = CompletableDeferred<ToolImageAttachment>()
        val hydration = RemoteMessageHydration(state, { _, _ -> error("Unexpected read") }, { throw it },
            { _, _ -> image.await() }, projectionDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(testScheduler))
        val owner = state.value.owner
        val original = state.value.payloadOwner!!
        val page = RemoteConversationPage(listOf(RemoteMessage("answer", "turn", null, "assistant", "body", 1,
            groupId = "group")), null, emptyList(), nodes = listOf(node))
        hydration.accept(original, page, groups, live = false)
        assertEquals("body", hydration.cachedMessage(original, groups.single())?.text)
        state.value = state.value.copy(adapterSelections = mapOf("device" to cli.id))
        assertEquals(owner, state.value.owner)
        assertNotEquals(original, state.value.payloadOwner)
        assertNull(hydration.cachedMessage(original, groups.single()))
        assertNull(hydration.cachedMessage(state.value.payloadOwner!!, groups.single()))
        val imageNode = node.copy(activity = RemoteNodeActivity("tool", hasImage = true))
        state.value = snapshot().copy(messageGroups = projectRemoteTopology(listOf(imageNode), RemoteRuntime("idle")))
        val loading = async { hydration.loadToolImage(original, "answer", "revision") }
        runCurrent()
        state.value = state.value.copy(adapterSelections = mapOf("device" to cli.id))
        image.complete(ToolImageAttachment("unused", "image/png", 1, 1, 1))
        runCurrent()
        assertTrue(loading.isCancelled)
    }

    @Test fun wrappedBindingAndClaudeRunningRemainValidWithoutGrantingUnsupportedSteer() {
        RemoteAccessPath("claude-code", "x".repeat(5000), "scope")
        val state = snapshot().copy(runtime = RemoteRuntime("running", "native-turn"))
        assertTrue(state.runtime!!.isRunning)
        assertTrue(state.canStop)
        val readonly = state.copy(devices = listOf(state.devices.single().copy(adapters = listOf(
            desktop.copy(capabilities = RemoteCapabilities(history = true))))))
        assertFalse(readonly.canSend)
        assertFalse(readonly.canStop)
        assertFalse(readonly.canChooseModel)
    }

    @Test fun familyReadRejectsLateResultsAfterRevocationOrNonCooperativeCancellation() = runTest {
        for (revoke in listOf(true, false)) {
            val state = MutableStateFlow(snapshot())
            val client = mockk<FiloClient>()
            val gate = CompletableDeferred<Unit>()
            coEvery { client.statuses(listOf("worker")) } coAnswers {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
                listOf(RemoteSessionStatus("worker", "active", "turn"))
            }
            val job = backgroundScope.async {
                watchRemoteAgentStatuses(state, state.value.accessOwner!!, listOf("worker"), { client })
            }
            try {
                runCurrent()
                coVerify(exactly = 1) { client.statuses(listOf("worker")) }
                if (revoke) {
                    val row = requireNotNull(state.value.session)
                    state.value = state.value.copy(session = row.copy(access = row.access!!.copy(
                        capabilities = caps.copy(live = false),
                    )))
                } else job.cancel()
                gate.complete(Unit)
                runCurrent()
                assertTrue(state.value.sessionStatuses.isEmpty())
                assertTrue(job.isCompleted)
            } finally {
                job.cancel()
                gate.complete(Unit)
                runCurrent()
            }
        }
    }

    @Test fun historyCatalogRequiresAViewportFromTheCurrentSourceEvenForTheSameSessionId() = runTest {
        val row = requireNotNull(snapshot().session)
        val catalog = snapshot().copy(session = null, sessions = listOf(row))
        val state = MutableStateFlow(catalog)
        val base = mockk<FiloClient>()
        val first = mockk<FiloClient>()
        val second = mockk<FiloClient>()
        var selection = 1L
        val gate = CompletableDeferred<Unit>()
        coEvery { first.sessions(null) } coAnswers {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
            RemoteSessionPage(listOf(row.copy(title = "stale")), null)
        }
        coEvery { second.sessions(null) } returns RemoteSessionPage(listOf(row.copy(title = "fresh")), null)
        val observer = RemoteCatalogObserver(
            backgroundScope, state, { true }, { selection }, { base },
            { if (it.selectedAdapter.id == desktop.id) first else second }, {},
        ) { error, _ -> throw error }
        try {
            observer.observe("device", catalog.confirmationPath, listOf(row.id))
            advanceTimeBy(3000)
            runCurrent()
            coVerify(exactly = 1) { first.sessions(null) }
            selection++
            observer.cancel()
            val other = desktop.copy(id = "claude-desktop", family = "claude")
            state.value = catalog.copy(
                devices = catalog.devices.map { it.copy(adapters = listOf(desktop, other)) },
                adapterSelections = mapOf("device" to other.id),
            )
            observer.start()
            observer.observe("device", catalog.confirmationPath, listOf(row.id))
            gate.complete(Unit)
            advanceTimeBy(3000)
            runCurrent()
            assertEquals(row.title, state.value.sessions.single().title)
            coVerify(exactly = 0) { second.sessions(any()) }
            observer.observe("device", state.value.confirmationPath, listOf(row.id))
            observer.start() // Same selection refresh keeps its laid-out rows and one delayed reader.
            advanceTimeBy(3000)
            runCurrent()
            assertEquals("fresh", state.value.sessions.single().title)
            observer.cancel()
            advanceTimeBy(9000)
            runCurrent()
            coVerify(exactly = 1) { second.sessions(null) }
        } finally {
            observer.cancel()
            gate.complete(Unit)
            runCurrent()
        }
    }
}

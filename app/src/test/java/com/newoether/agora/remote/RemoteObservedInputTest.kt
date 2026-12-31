package com.newoether.agora.remote

import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteObservedInputTest {
    private fun initial(): RemoteState {
        val caps = RemoteCapabilities.legacy
        val source = RemoteAdapter("claude-code", "claude", "cli", "connected",
            nativeScopeId = "scope", capabilities = caps)
        val state = RemoteState(devices = listOf(RemoteDevice("device", "Computer", "address",
            RemoteDeviceStatus.CONNECTED, adapters = listOf(source), multiAdapter = true)),
            deviceId = "device", adapterSelections = mapOf("device" to source.id), restoring = false,
            session = RemoteSession("session", "Task", "", 1,
                access = RemoteSessionAccess("scope", "canonical", "binding", caps)),
            runtime = RemoteRuntime("idle", model = "model"),
            models = listOf(RemoteModel("model", "Model", true, listOf("low", "high"), "high")))
        return state.copy(drafts = mapOf(requireNotNull(state.owner) to "original input"))
    }

    @Test fun desktopCompactionKeepsDraftAndConflictRefreshesWithoutReplaying() = runTest {
        val base = initial()
        val source = base.selectedAdapter.copy(id = "codex-desktop", family = "codex", origin = "desktop")
        val state = MutableStateFlow(base.copy(
            devices = listOf(base.devices.single().copy(adapters = listOf(source))),
            adapterSelections = mapOf("device" to source.id),
            runtime = RemoteRuntime("active", activeTurnId = "compact", compacting = true),
        ))
        val client = mockk<FiloClient>()
        val owner = requireNotNull(state.value.owner)
        var refreshes = 0
        val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
            { true }, { refreshes++ }, null, ScrollRequestCoordinator(), { _, _, _ -> RemoteFailure.SERVICE }, {}, { false })
        assertFalse(state.value.canSend)
        assertFalse(state.value.canCompact)
        assertTrue(state.value.canAnswer)
        assertTrue(state.value.canStop)
        submission.send()
        state.value = state.value.copy(runtime = null, loading = true)
        submission.send()
        runCurrent()
        assertTrue(state.value.attempts.isEmpty())
        assertEquals("original input", state.value.drafts[owner])
        state.value = state.value.copy(runtime = RemoteRuntime("active", activeTurnId = "next"), loading = false)
        assertTrue(state.value.canSend)
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws
            FiloHttpException(409, detail = "Native access binding changed")
        submission.send()
        runCurrent()
        assertEquals(1, refreshes)
        assertEquals(RemoteDelivery.REJECTED, state.value.attempts[owner]?.delivery)
        assertEquals("original input", state.value.drafts[owner])
        state.value = state.value.copy(runtime = RemoteRuntime("idle"))
        runCurrent()
        assertTrue(state.value.canSend)
        coVerify(exactly = 1) { client.sendReceipt("session", "original input", any(), emptyList()) }
    }

    @Test fun grantedSendWithUnknownRuntimeDispatchesOnceAndPreservesNativeState() = runTest {
        for (runtime in listOf(null, RemoteRuntime("unknown"), RemoteRuntime("notLoaded"), RemoteRuntime("disconnected"))) {
            val state = MutableStateFlow(initial().copy(runtime = runtime, failure = RemoteFailure.NETWORK))
            val client = mockk<FiloClient>()
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                RemoteSendReceipt(clientId = thirdArg(), kind = "submitted_observed", state = "submitted")
            }
            val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
                { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> null }, {}, { false })
            val owner = state.value.owner!!
            assertTrue(state.value.canSend)
            submission.send()
            submission.send()
            runCurrent()
            coVerify(exactly = 1) { client.sendReceipt("session", "original input", any(), emptyList()) }
            assertEquals(RemoteDelivery.ACCEPTED, state.value.attempts[owner]?.delivery)
            assertEquals("original input", state.value.drafts[owner])
            assertEquals(runtime, state.value.runtime)
        }
    }

    @Test fun unknownRuntimeNeverGrantsSendWithoutExactNativeAccessAndCapability() = runTest {
        val initial = initial().copy(runtime = RemoteRuntime("unknown"))
        val session = initial.session!!
        val access = session.access!!
        for (grant in listOf(null, access.copy(binding = ""), access.copy(nativeScopeId = "other"),
            access.copy(capabilities = RemoteCapabilities(history = true)))) {
            val state = MutableStateFlow(initial.copy(session = session.copy(access = grant)))
            val client = mockk<FiloClient>()
            val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
                { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> null }, {}, { false })
            assertFalse(state.value.canSend)
            submission.send()
            runCurrent()
            coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
            assertTrue(state.value.attempts.isEmpty())
            // Invalid access changes the derived owner; every existing owner's draft must remain intact.
            assertEquals(initial.drafts, state.value.drafts)
        }
    }

    @Test fun idleDeliveryWaitExpiresOrClearsOnExitAndReceiptReplayCannotReviveIt() = runTest {
        for (exit in listOf(false, true)) {
            val state = MutableStateFlow(initial())
            val owner = state.value.owner!!
            val submission = RemoteSubmission(backgroundScope, state, { null }, { _, _ -> true }, { 1 },
                { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> null }, {}, { false })
            val attempt = RemoteAttempt("client", "original input", RemoteDelivery.ACCEPTED,
                accessKey = state.value.confirmationPath, scrollSelection = 1)
            val user = RemoteMessageNode("native", "", null, "user", 2, "r2", 9)
            val rows = listOf(user)
            val page = state.value.copy(attempts = mapOf(owner to attempt), nodes = rows,
                messageGroups = state.value.projectRemoteSnapshot(rows, state.value.runtime))
            val receipts = listOf(RemoteInputReceipt("client", "", user.id, "submitted_observed", "observed"))
            submission.publishPage(page, receipts)
            assertEquals(2, state.value.messageGroups.size)
            if (exit) submission.resetPresentation() else testScheduler.advanceTimeBy(8_001)
            assertEquals(page.messageGroups, state.value.messageGroups)
            submission.publishPage(state.value, receipts)
            assertEquals(page.messageGroups, state.value.messageGroups)
            assertEquals(RemoteDelivery.DELIVERED, state.value.attempts.getValue(owner).delivery)
        }
    }

    @Test fun everySourceShowsTheDotWithDeliveredInputBeforeTheRunningSnapshot() = runTest {
        for (source in RemoteSource.entries) {
            val base = initial()
            val adapter = base.selectedAdapter.copy(id = source.id, family = source.family, origin = source.origin)
            val state = MutableStateFlow(base.copy(
                devices = listOf(base.devices.single().copy(adapters = listOf(adapter))),
                adapterSelections = mapOf("device" to adapter.id)))
            val client = mockk<FiloClient>()
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                RemoteSendReceipt(clientId = thirdArg(), kind = "submitted_observed", state = "submitted")
            }
            val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
                { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> null }, {}, { false })
            val owner = state.value.owner!!
            submission.send()
            runCurrent()
            val attempt = state.value.attempts.getValue(owner)
            assertTrue(state.value.messageGroups.isEmpty())
            val turn = if (source.usesClaudeMod) "" else "new-turn"
            val user = RemoteMessageNode("native", turn, null, "user", 2, "r2", 9, displayPageId = "page")
            val observed = RemoteInputReceipt(attempt.clientId, turn, user.id, "submitted_observed", "observed")
            fun publish(runtime: RemoteRuntime?, nodes: List<RemoteMessageNode> = listOf(user)) {
                submission.publishPage(state.value.copy(nodes = nodes, runtime = runtime,
                    messageGroups = state.value.projectRemoteSnapshot(nodes, runtime)), listOf(observed))
            }
            val idle = RemoteRuntime("idle", completedTurnId = "older")
            publish(idle)
            val sent = state.value
            assertEquals(source.id, RemoteDelivery.DELIVERED, sent.attempts.getValue(owner).delivery)
            assertEquals(source.id, 2, sent.messageGroups.size)
            val dot = sent.messageGroups.last()
            assertEquals(user.id, dot.stub.parentId)
            assertEquals("page", dot.stub.displayPageId)
            assertTrue(dot.nodes.isEmpty())
            assertEquals(com.newoether.agora.model.MessageStatus.SENDING, dot.stub.status)
            assertEquals(idle, sent.runtime)
            assertFalse(sent.canStop)
            publish(null)
            assertEquals(source.id, dot.stub.id, state.value.messageGroups.last().stub.id)
            val active = RemoteRuntime("active", "new-turn", activeTurnHasUserMessage = true)
            publish(active)
            testScheduler.advanceTimeBy(8_001)
            assertEquals(source.id, 2, state.value.messageGroups.size)
            assertEquals("remote-active-new-turn", state.value.messageGroups.last().stub.id)
            val assistant = user.copy(id = "reply", role = "assistant", turnId = "new-turn", textLength = 4)
            publish(active, listOf(user, assistant))
            assertEquals(listOf(user.id, "reply"), state.value.messageGroups.map { it.stub.id })
            publish(idle.copy(completedTurnId = "new-turn"))
            assertEquals(1, state.value.messageGroups.size)
        }
    }

    @Test fun sendMotionWaitsForTheProjectedUserAcrossEverySourceAndNeverReplays() = runTest {
        val old = RemoteMessageNode("previous", "old", null, "assistant", 1, "r1", 1)
        for (source in RemoteSource.entries) {
            val base = initial()
            val adapter = base.selectedAdapter.copy(id = source.id, family = source.family, origin = source.origin)
            val state = MutableStateFlow(base.copy(
                devices = listOf(base.devices.single().copy(adapters = listOf(adapter))),
                adapterSelections = mapOf("device" to adapter.id), nodes = listOf(old),
                messageGroups = projectRemoteTopology(listOf(old), null)))
            val client = mockk<FiloClient>()
            val queued = source.family in setOf("claude", "deepseek", "opencode")
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                if (queued) RemoteSendReceipt("old", thirdArg(), "submitted_observed", "submitted", "previous")
                else RemoteSendReceipt("new", thirdArg(), messageId = "native")
            }
            val scroll = ScrollRequestCoordinator()
            val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
                { true }, {}, null, scroll, { _, _, _ -> null }, {}, { false })
            val owner = state.value.owner!!
            submission.send()
            runCurrent()
            val attempt = state.value.attempts.getValue(owner)
            assertEquals(source.id, RemoteDelivery.ACCEPTED, attempt.delivery)
            assertEquals("original input", state.value.drafts[owner])
            submission.send()
            runCurrent()
            coVerify(exactly = 1) { client.sendReceipt(any(), any(), any(), any()) }
            assertNull(source.id, scroll.request.value)
            state.value = state.value.copy(drafts = mapOf(owner to "later"))
            val observed = RemoteInputReceipt(attempt.clientId, "new", "native", "submitted_observed", "observed")
            val running = RemoteRuntime("active", "new", activeTurnHasUserMessage = true)
            val early = state.value.copy(runtime = running, historyCursor = "older",
                messageGroups = projectRemoteTopology(listOf(old), running))
            submission.publishPage(early, if (queued) listOf(observed) else emptyList())
            assertEquals(source.id, listOf("previous"), state.value.messageGroups.map { it.stub.id })
            assertEquals(source.id, RemoteDelivery.ACCEPTED, state.value.attempts[owner]?.delivery)
            assertNull(source.id, scroll.request.value)
            val nodes = listOf(old, RemoteMessageNode("packet", "new", null, "user", 2, "r2", 9,
                nativeId = "native", displayGroupId = "rendered"))
            submission.publishPage(state.value.copy(nodes = nodes, messageGroups = projectRemoteTopology(nodes, running)), emptyList())
            val visible = state.value.messageGroups.map { it.stub }
            assertEquals(source.id, listOf("previous", "rendered", "remote-active-new"), visible.map { it.id })
            assertEquals(source.id, "rendered", visible.last().parentId)
            assertEquals(source.id, RemoteDelivery.DELIVERED, state.value.attempts[owner]?.delivery)
            val request = requireNotNull(scroll.request.value) { source.id }
            assertEquals("rendered", request.targetMessageId)
            assertEquals(owner, request.conversationId)
            assertEquals("later", state.value.drafts[owner])
            scroll.complete(request.id)
            submission.publishPage(state.value, listOf(observed))
            assertNull(source.id, scroll.request.value)
        }
    }

    @Test fun busyCannotReassignTheIdleUserTailToTheNewSend() = runTest {
        val old = RemoteMessageNode("prior-user", "old", null, "user", 1, "r1", 1)
        val state = MutableStateFlow(initial().copy(nodes = listOf(old), messageGroups = projectRemoteTopology(listOf(old), null)))
        val client = mockk<FiloClient>()
        val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
            { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> null }, {}, { false })
        submission.send()
        val busy = RemoteRuntime("active", "new", activeTurnHasUserMessage = true)
        val retagged = listOf(old.copy(turnId = "new"))
        assertEquals("prior-user", state.value.projectRemoteSnapshot(retagged, busy).single().stub.id)
        val current = old.copy(id = "current-user", turnId = "new")
        assertEquals("current-user", state.value.projectRemoteSnapshot(retagged + current, busy).last().stub.parentId)
    }

    @Test fun onlyNewAgoraRepliesUseTheNativeAskUserMarker() {
        val base = initial()
        val adapter = base.selectedAdapter.copy(id = "agora-desktop", family = "agora", origin = "desktop")
        val before = base.copy(devices = listOf(base.devices.single().copy(adapters = listOf(adapter))),
            adapterSelections = mapOf("device" to adapter.id), hydrationEnabled = true)
        val node = RemoteMessageNode("reply", "turn", null, "user", 1, "r1", 8)
        val scroll = ScrollRequestCoordinator()
        val hydration = mockk<RemoteMessageHydration>()
        val plain = before.copy(messageGroups = projectRemoteTopology(listOf(node), null))
        scroll.followRemoteQuestionReply(before, plain, hydration)
        assertNull(scroll.request.value)
        val reply = before.copy(messageGroups = projectRemoteTopology(listOf(node.copy(askUserReply = true)), null))
        scroll.followRemoteQuestionReply(before, reply, hydration)
        val request = requireNotNull(scroll.request.value)
        assertEquals("reply", request.targetMessageId)
        scroll.complete(request.id)
        scroll.followRemoteQuestionReply(reply, reply, hydration)
        assertNull(scroll.request.value)
    }

    @Test fun navigationCancelsDelayedSendMotionEvenWhenReturningToSameOwner() = runTest {
        val state = MutableStateFlow(initial())
        val client = mockk<FiloClient>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
            RemoteSendReceipt(clientId = thirdArg(), kind = "submitted_observed", state = "submitted")
        }
        val scroll = ScrollRequestCoordinator()
        var selection = 1L
        val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { selection },
            { true }, {}, null, scroll, { _, _, _ -> null }, {}, { false })
        val owner = state.value.owner!!
        submission.send()
        runCurrent()
        val attempt = state.value.attempts.getValue(owner)
        selection += 2
        val nodes = listOf(RemoteMessageNode("absorbed", "turn", attempt.clientId, "user", 2, "r2", 9))
        state.value = state.value.copy(nodes = nodes, messageGroups = projectRemoteTopology(nodes, null))
        submission.publishPage(state.value, emptyList())
        assertNull(scroll.request.value)
        assertEquals(RemoteDelivery.DELIVERED, state.value.attempts.getValue(owner).delivery)
    }

    @Test fun onlyProjectedObservationClearsTheUnchangedDraft() = runTest {
        for (editDraft in listOf(false, true)) {
            val state = MutableStateFlow(initial())
            val client = mockk<FiloClient>()
            coEvery { client.sendReceipt(any(), any(), any(), any()) } coAnswers {
                RemoteSendReceipt(clientId = thirdArg(), kind = "submitted_observed", state = "submitted")
            }
            val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
                { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> null }, {}, { false })
            val owner = state.value.owner!!
            submission.send()
            runCurrent()
            val queued = state.value.attempts[owner]!!
            assertEquals(RemoteDelivery.ACCEPTED, queued.delivery)
            if (editDraft) state.value = state.value.copy(drafts = mapOf(owner to "later edit"))
            submission.publishPage(state.value, listOf(RemoteInputReceipt(queued.clientId,
                messageId = "native-user", kind = "submitted_observed", state = "observed")))
            assertEquals(RemoteDelivery.ACCEPTED, state.value.attempts[owner]?.delivery)
            assertEquals(if (editDraft) "later edit" else "original input", state.value.drafts[owner])
            val nodes = listOf(RemoteMessageNode("native-user", "turn", null, "user", 1, "revision", 14))
            submission.publishPage(state.value.copy(nodes = nodes, messageGroups = projectRemoteTopology(nodes, null)), emptyList())
            assertEquals(RemoteDelivery.DELIVERED, state.value.attempts[owner]?.delivery)
            assertEquals(if (editDraft) "later edit" else null, state.value.drafts[owner])
            val settled = state.value
            submission.publishPage(state.value, listOf(RemoteInputReceipt(queued.clientId,
                kind = "submitted_observed", state = "unconfirmed")))
            assertEquals(settled, state.value)
        }
    }

    @Test fun unknownTransportErrorKeepsDraftAndAllowsAnExplicitFreshSend() = runTest {
        val state = MutableStateFlow(initial())
        val client = mockk<FiloClient>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws IOException("response lost")
        val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
            { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> RemoteFailure.NETWORK }, {}, { false })
        val owner = state.value.owner!!
        submission.send()
        runCurrent()
        val unknown = state.value.attempts[owner]!!
        assertEquals(RemoteDelivery.UNKNOWN, unknown.delivery)
        assertEquals("submitted_observed", unknown.receiptKind)
        assertEquals("original input", state.value.drafts[owner])
        // An uncertain send never blocks the next explicit user send; each one
        // carries its own fresh client identity and nothing replays automatically.
        submission.send()
        runCurrent()
        coVerify(exactly = 2) { client.sendReceipt(any(), any(), any(), any()) }
        assertEquals(RemoteDelivery.UNKNOWN, state.value.attempts[owner]?.delivery)
        assertEquals("original input", state.value.drafts[owner])
        // A late receipt proving the first prompt entered the native queue no
        // longer matches the newer attempt, so it cannot rewrite the composer.
        val settled = state.value
        submission.publishPage(state.value, listOf(RemoteInputReceipt(unknown.clientId,
            turnId = "native-turn", kind = "submitted_observed", state = "observed")))
        assertEquals(settled, state.value)
    }

    @Test fun lateNativeQueueReceiptKeepsDraftThroughUnconfirmedOutcome() = runTest {
        val state = MutableStateFlow(initial())
        val client = mockk<FiloClient>()
        coEvery { client.sendReceipt(any(), any(), any(), any()) } throws IOException("response lost")
        val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
            { true }, {}, null, ScrollRequestCoordinator(), { _, _, _ -> RemoteFailure.NETWORK }, {}, { false })
        val owner = state.value.owner!!
        submission.send()
        runCurrent()
        val unknown = state.value.attempts[owner]!!
        assertEquals(RemoteDelivery.UNKNOWN, unknown.delivery)
        submission.publishPage(state.value, listOf(RemoteInputReceipt(unknown.clientId,
            kind = "submitted_observed", state = "submitted")))
        assertEquals(RemoteDelivery.ACCEPTED, state.value.attempts[owner]?.delivery)
        assertEquals("original input", state.value.drafts[owner])
        submission.publishPage(state.value, listOf(RemoteInputReceipt(unknown.clientId,
            kind = "submitted_observed", state = "unconfirmed")))
        assertEquals(RemoteDelivery.UNKNOWN, state.value.attempts[owner]?.delivery)
        assertEquals("original input", state.value.drafts[owner])
    }

    @Test fun encryptedTransportErrorsKeepSubmissionUnknownAndNeverResendOnTheirOwn() = runTest {
        for (error in listOf(com.newoether.agora.util.ConchAuthenticationException("token"),
            com.newoether.agora.util.ConchServiceException("gateway"))) {
            val state = MutableStateFlow(initial())
            val client = mockk<FiloClient>()
            val notices = mutableListOf<RemoteNotice>()
            coEvery { client.sendReceipt(any(), any(), any(), any()) } throws error
            val submission = RemoteSubmission(backgroundScope, state, { client }, { _, _ -> true }, { 1 },
                { true }, {}, null, ScrollRequestCoordinator(), { _, failure, _ -> classifyRemoteFailure(failure) },
                { notices += it }, { false })
            val owner = state.value.owner!!
            submission.send()
            runCurrent()
            assertEquals(RemoteDelivery.UNKNOWN, state.value.attempts[owner]?.delivery)
            assertEquals("original input", state.value.drafts[owner])
            assertEquals(classifyRemoteFailure(error), notices.single().failure)
            assertEquals("delivery_unconfirmed", notices.single().code)
            // Nothing retries on its own; only the next explicit send re-dispatches.
            runCurrent()
            assertEquals(1, notices.size)
            submission.send()
            runCurrent()
            coVerify(exactly = 2) { client.sendReceipt(any(), any(), any(), any()) }
            assertEquals(RemoteDelivery.UNKNOWN, state.value.attempts[owner]?.delivery)
            assertEquals("original input", state.value.drafts[owner])
        }
    }

    @Test fun claudeResolvedModelKeepsEffortWritableWithoutGuessingAnAliasOrClaimingApplied() = runTest {
        for ((id, origin) in listOf("claude-code" to "cli", "claude-desktop" to "desktop")) {
            val initial = initial()
            val caps = RemoteCapabilities(history = true, live = true, idleSend = true,
                activeSend = "native-steer", stop = true, settings = listOf("effort"))
            val source = initial.selectedAdapter.copy(id = id, origin = origin, capabilities = caps)
            val state = MutableStateFlow(initial.copy(
                devices = initial.devices.map { it.copy(adapters = listOf(source)) },
                adapterSelections = mapOf("device" to id),
                session = initial.session!!.copy(access = initial.session.access!!.copy(capabilities = caps)),
                models = emptyList(),
                runtime = RemoteRuntime("active", "native-turn", "deepseek-v4-pro[1m]", effort = "high"),
            ))
            val client = mockk<FiloClient>()
            val pending = RemoteSettingsChange("change", "pending", RemoteSettings(effort = "low"))
            coEvery { client.updateSettings(any(), any()) } returns Unit
            coEvery { client.conversation(any(), any()) } returns RemoteConversationPage(emptyList(), null,
                emptyList(), runtime = state.value.runtime!!.copy(settingsChange = pending))
            val mutation = RemoteSettingsMutation(backgroundScope, state, { client }, { client }, { _, _ -> true },
                { 1 }, { 1 }, { _, _, _, page -> state.value = state.value.copy(runtime = page.runtime) }, {},
                { fail("Valid pending effort must not report failure"); null })
            assertNull(state.value.settingsModel)
            assertTrue(state.value.canEditSettings)
            mutation.setThinkingLevel("none")
            mutation.setThinkingLevel("invented")
            mutation.setServiceTier("fast")
            runCurrent()
            coVerify(exactly = 0) { client.updateSettings(any(), any()) }
            mutation.setThinkingLevel("low")
            runCurrent()
            coVerify(exactly = 1) { client.updateSettings("session", RemoteSettings(effort = "low")) }
            assertEquals("deepseek-v4-pro[1m]", state.value.selectedModel)
            assertEquals("low", state.value.selectedEffort)
            assertEquals("high", state.value.runtime?.effort)
            assertEquals("native-turn", state.value.runtime?.activeTurnId)
            assertEquals(pending, state.value.runtime?.settingsChange)
            assertFalse(state.value.settingsPending)
            assertTrue(state.value.canSend)
            coVerify(exactly = 0) { client.sendReceipt(any(), any(), any(), any()) }
        }
    }

    @Test fun resolvedModelEffortFallbackRequiresClaudeAndExactSessionGrantButNoCatalog() {
        val initial = initial()
        val state = initial.copy(runtime = RemoteRuntime("active", "turn", "resolved-provider-model"))
        assertEquals(listOf("low", "high"), state.effortChoices)
        assertTrue(state.canEditSettings)
        val codex = state.copy(devices = state.devices.map { device ->
            device.copy(adapters = device.adapters.map { it.copy(family = "codex") })
        })
        assertTrue(codex.effortChoices.isEmpty())
        assertFalse(codex.canEditSettings)
        val withoutCatalog = state.copy(models = emptyList())
        assertTrue(withoutCatalog.canEditSettings)
        assertEquals(listOf("low", "medium", "high", "xhigh", "max"), withoutCatalog.effortChoices)
        val catalogMatch = state.copy(runtime = state.runtime!!.copy(model = "model"),
            models = state.models + RemoteModel("other", "Other", reasoningEfforts = listOf("max")))
        assertEquals(listOf("low", "high"), catalogMatch.effortChoices)
        val ungranted = state.copy(session = state.session!!.copy(access = state.session.access!!.copy(
            capabilities = RemoteCapabilities(history = true))))
        assertTrue(ungranted.effortChoices.isEmpty())
        assertFalse(ungranted.canEditSettings)
        val mismatched = state.copy(session = state.session!!.copy(access = state.session.access!!.copy(binding = "")))
        assertTrue(mismatched.effortChoices.isEmpty())
        assertFalse(mismatched.canEditSettings)
    }

    @Test fun claudeEffortCanBeChosenBeforeAnObservedTurnWithoutInventingRuntime() = runTest {
        for ((id, origin) in listOf("claude-code" to "cli", "claude-desktop" to "desktop")) {
            val initial = initial()
            val caps = RemoteCapabilities(history = true, live = true, settings = listOf("effort"))
            val source = initial.selectedAdapter.copy(id = id, origin = origin, capabilities = caps)
            val unknown = initial.copy(
                devices = initial.devices.map { it.copy(adapters = listOf(source)) },
                adapterSelections = mapOf("device" to id),
                session = initial.session!!.copy(access = initial.session.access!!.copy(capabilities = caps)),
                models = emptyList(), runtime = RemoteRuntime("unknown"),
            )
            assertTrue(unknown.canEditSettings)
            assertNull(unknown.selectedEffort)
            val state = MutableStateFlow(unknown)
            val client = mockk<FiloClient>()
            val pending = RemoteSettingsChange("change", "pending", RemoteSettings(effort = "high"))
            coEvery { client.updateSettings(any(), any()) } returns Unit
            coEvery { client.conversation(any(), any()) } returns RemoteConversationPage(emptyList(), null,
                emptyList(), runtime = RemoteRuntime("unknown", settingsChange = pending))
            val mutation = RemoteSettingsMutation(backgroundScope, state, { client }, { client }, { _, _ -> true },
                { 1 }, { 1 }, { _, _, _, page -> state.value = state.value.copy(runtime = page.runtime) }, {},
                { fail("An exact Claude request-effort grant does not require a known active turn"); null })
            mutation.setThinkingLevel("high")
            runCurrent()
            coVerify(exactly = 1) { client.updateSettings("session", RemoteSettings(effort = "high")) }
            assertEquals("high", state.value.selectedEffort)
            assertEquals("unknown", state.value.runtime?.status)
            assertNull(state.value.runtime?.effort)
            assertNull(state.value.runtime?.activeTurnId)
            assertTrue(state.value.canEditSettings)
            assertFalse(state.value.settingsPending)
            val ungranted = unknown.copy(session = unknown.session!!.copy(access =
                unknown.session.access!!.copy(capabilities = RemoteCapabilities(history = true))))
            val stale = unknown.copy(session = unknown.session.copy(access = unknown.session.access!!.copy(binding = "")))
            val codex = unknown.copy(devices = unknown.devices.map { device ->
                device.copy(adapters = device.adapters.map { it.copy(family = "codex") })
            })
            assertFalse(ungranted.canEditSettings)
            assertFalse(stale.canEditSettings)
            assertFalse(codex.canEditSettings)
            assertFalse(unknown.copy(runtime = null).canEditSettings)
            assertFalse(unknown.copy(runtime = RemoteRuntime("disconnected")).canEditSettings)
        }
    }

    @Test fun pendingClaudeChoiceSettlesToActualEffortAndRequiresTheExactGrant() {
        val initial = initial()
        val pending = RemoteSettingsChange("change", "pending", RemoteSettings(effort = "low"))
        val state = initial.copy(runtime = initial.runtime!!.copy(effort = "high", settingsChange = pending))
        assertEquals("low", state.selectedEffort)
        assertEquals("high", state.runtime?.effort)
        assertEquals("high", state.copy(runtime = state.runtime!!.copy(settingsChange = pending.copy(state = "failed"))).selectedEffort)
        assertEquals("low", state.copy(runtime = state.runtime!!.copy(effort = "low",
            settingsChange = pending.copy(state = "confirmed"))).selectedEffort)
        val stale = state.copy(session = state.session!!.copy(access = state.session.access!!.copy(binding = "")))
        assertEquals("high", stale.selectedEffort)
        val codex = state.copy(devices = state.devices.map { device ->
            device.copy(adapters = device.adapters.map { it.copy(family = "codex") })
        })
        assertEquals("high", codex.selectedEffort)
        val nativeCodex = state.selectedAdapter.copy(id = "codex-cli", family = "codex")
        val immediate = state.copy(devices = state.devices.map { it.copy(adapters = listOf(nativeCodex)) },
            adapterSelections = mapOf("device" to nativeCodex.id))
        assertEquals("high", immediate.selectedEffort)
    }

    @Test fun pendingSettingsReleasesSendBarrierWithoutClaimingAppliedValues() = runTest {
        val state = MutableStateFlow(initial())
        val client = mockk<FiloClient>()
        val pending = RemoteSettingsChange("change", "pending", RemoteSettings(effort = "low"))
        coEvery { client.updateSettings(any(), any()) } returns Unit
        coEvery { client.conversation(any(), any()) } returns RemoteConversationPage(emptyList(), null,
            emptyList(), runtime = state.value.runtime!!.copy(settingsChange = pending))
        val mutation = RemoteSettingsMutation(backgroundScope, state, { client }, { client }, { _, _ -> true },
            { 1 }, { 1 }, { _, _, _, page -> state.value = state.value.copy(runtime = page.runtime) }, {},
            { fail("Pending native request must not report failure"); null })
        mutation.setThinkingLevel("low")
        runCurrent()
        assertEquals(pending, state.value.runtime?.settingsChange)
        assertEquals("high", state.value.runtime?.effort ?: state.value.settingsModel?.defaultReasoningEffort)
        assertFalse(state.value.settingsPending)
        assertTrue(state.value.canSend)
        coVerify(exactly = 1) { client.updateSettings("session", RemoteSettings(effort = "low")) }
    }
}

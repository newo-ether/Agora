package com.newoether.agora.viewmodel

import com.newoether.agora.tool.TodoToolProvider
import com.newoether.agora.tool.WebSearchToolProvider
import com.newoether.agora.tool.ShellToolProvider
import com.newoether.agora.tool.ToolProjection
import com.newoether.agora.tool.AutomationScope
import com.newoether.agora.tool.MemoryAccess
import com.newoether.agora.tool.SkillAccess
import com.newoether.agora.tool.SubagentGrant
import com.newoether.agora.tool.WebSearchAccess
import com.newoether.agora.tool.HistorySearchAccess
import com.newoether.agora.tool.AskUserGrant
import com.newoether.agora.tool.ImageGenerationSettings
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.model.MessageSource
import com.newoether.agora.model.RunEffectIdentity
import org.junit.Assert.*
import org.junit.Test
import io.mockk.mockk

class QueuedGuidancePermissionsTest {
    private fun context(allowed: Boolean = true) = ToolAdmission(
        conversationId = "child",
        actions = InteractiveToolGrants(
            subagents = SubagentGrant(subagentToolsEnabled = allowed),
            ask = AskUserGrant(askUserEnabled = allowed),
            automationScope = if (allowed) AutomationScope.FULL else AutomationScope.NONE,
            mcpToolsEnabled = allowed,
        ),
        plans = PlanAccess(todoEnabled = allowed),
        memory = MemoryAccess(allowed, allowed),
        skills = SkillAccess(allowed, allowed),
        history = HistorySearchAccess("child", accessPastConversations = allowed),
        web = WebSearchAccess(webSearchEnabled = allowed),
        image = if (allowed) ImageGenerationSettings() else null,
        shell = ShellGrant(shellEnabled = allowed, sandboxEnabled = allowed, sandboxSharedStorageEnabled = allowed),
    )

    private fun snapshot(
        model: String,
        context: ToolAdmission = context(),
        compactContext: ToolAdmission = context,
        transcription: ImageTranscription = ImageTranscription(imageTranscriptionEnabled = true),
    ): GenerationAdmissionSnapshot {
        val snapshot = testGenerationAdmissionSnapshot("child", "run-$model", model)
        return snapshot.copy(
            context = context,
            transcription = transcription,
            automaticCompact = snapshot.automaticCompact.copy(
                generationContext = compactContext, transcription = transcription,
            ),
        )
    }

    private fun queued(id: String, snapshot: GenerationAdmissionSnapshot?, source: MessageSource? = null) = QueuedSend(
        id = id, text = "Message $id", modelId = snapshot?.selectedModelId ?: "UI:model",
        attachments = emptyList(), runId = "queued-$id", generationSnapshot = snapshot, source = source,
    )

    private fun permissions(context: ToolAdmission) = listOf(
        context.actions.subagents.subagentToolsEnabled, context.plans.todoEnabled, context.memory.accessSavedMemories, context.memory.accessActiveMemory,
        context.skills.skillReadAccess, context.skills.skillModifyAccess, context.history.accessPastConversations, context.web.webSearchEnabled,
        context.imageEnabled, context.actions.ask.askUserEnabled, context.actions.automationToolsEnabled, context.shell.shellEnabled,
        context.actions.mcpToolsEnabled, context.shell.sandboxEnabled, context.shell.sandboxSharedStorageEnabled,
    )

    @Test fun onlyDirectLoopTurnsCanUseSelfControls() {
        val ordinary = snapshot("model")
        assertSame(ordinary, scopeScheduledTurn(ordinary, "chat"))
        val loop = scopeScheduledTurn(ordinary, "loop")
        for (tools in listOf(loop.context, loop.automaticCompact.generationContext)) {
            val access = ToolProjection.automation.select(tools, null, null)
            assertEquals(AutomationScope.LOOP_ONLY, access.scope)
            assertNull(tools.actions.remoteRevision)
        }
        assertFalse(scopeScheduledTurn(ordinary, "task").context.actions.automationToolsEnabled)
        assertFalse(scopeScheduledTurn(snapshot("off", context(false)), "loop").context.actions.automationToolsEnabled)
        val replay = narrowQueuedGuidancePermissions(listOf(queued("timer", loop)), ordinary)
        assertFalse(replay.context.actions.automationToolsEnabled)
        val child = ChildAdmission(loop.context, loop.transcription).applyTo(ordinary)
        assertFalse(child.context.actions.automationToolsEnabled)
    }

    @Test fun parentDeniedPermissionsSurviveLaterTypedSnapshotWithoutChangingSelectedConfiguration() {
        val parent = snapshot("Parent:old", context(false), transcription = ImageTranscription())
        val transcription = ImageTranscription(imageTranscriptionEnabled = true, transcriptionApiKey = "chosen key")
        val chosen = snapshot("UI:last", context().copy(
            image = ImageGenerationSettings(imageGenApiKey = "chosen image key", imageGenModel = "chosen image model"),
            web = WebSearchAccess(true, webSearchProvider = "kagi", apiKey = "chosen search key",
                webSearchBaseUrl = "chosen search endpoint"),
            toolTimeoutMs = 123L,
        ), transcription = transcription).copy(managedExternally = true)
        val result = narrowQueuedGuidancePermissions(listOf(queued("parent", parent), queued("typed", chosen)), chosen)
        assertTrue(permissions(result.context).none { it })
        assertTrue(permissions(result.automaticCompact.generationContext).none { it })
        assertEquals(transcription.copy(imageTranscriptionEnabled = false), result.transcription)
        assertEquals(result.transcription, result.automaticCompact.transcription)
        assertTrue(result.managedExternally)
        assertEquals(123L, result.context.toolTimeoutMs)
        assertSame(chosen.context.image, result.context.image)
        assertEquals("chosen search key", result.context.web.apiKey)
        assertEquals("chosen search endpoint", result.context.web.webSearchBaseUrl)
        assertSame(chosen.config, result.config)
        assertSame(chosen.providerInstances, result.providerInstances)
        assertSame(chosen.context.web.apiKey, result.context.web.apiKey)
        assertSame(chosen.automaticCompact.generationConfig, result.automaticCompact.generationConfig)
        assertTrue(permissions(chosen.context).all { it })
    }

    @Test fun laterUncapturedAskUserInputStillHonorsEarlierParentRestrictionsWithDrainTimeCapture() {
        val parent = snapshot("Parent:model", context().let { source ->
            source.copy(
                shell = source.shell.copy(shellEnabled = false),
                plans = source.plans.copy(todoEnabled = false),
                history = source.history.copy(accessPastConversations = false),
                actions = source.actions.copy(
                    subagents = source.actions.subagents.copy(subagentToolsEnabled = false),
                ),
            )
        })
        val chosen = snapshot("Drain:last")
        val batch = listOf(queued("parent", parent), queued("ask-user", null,
            MessageSource.askUser(listOf(MessageSource.AskUserItem("Next action?", "Continue")))))
        val result = narrowQueuedGuidancePermissions(batch, chosen)
        assertFalse(result.context.shell.shellEnabled)
        assertFalse(result.context.plans.todoEnabled)
        assertFalse(result.context.history.accessPastConversations)
        assertFalse(result.context.actions.subagents.subagentToolsEnabled)
        assertTrue(result.context.web.webSearchEnabled)
        assertEquals("Drain:last", result.selectedModelId)
        assertEquals(chosen.runId, result.runId)
    }

    @Test fun differentParentSnapshotsIntersectPermissionsRegardlessOfBatchOrder() {
        val first = snapshot("First:model", context().let { source ->
            source.copy(
                skills = source.skills.copy(skillModifyAccess = false),
                shell = source.shell.copy(sandboxEnabled = false),
                actions = source.actions.copy(
                    subagents = source.actions.subagents.copy(subagentToolsEnabled = false),
                ),
            )
        })
        val second = snapshot("Second:model", context().let { source ->
            source.copy(
                web = source.web.copy(webSearchEnabled = false),
                actions = source.actions.copy(ask = source.actions.ask.copy(askUserEnabled = false)),
                history = source.history.copy(accessPastConversations = false),
            )
        })
        val chosen = snapshot("UI:last")
        val batch = listOf(queued("first", first), queued("second", second), queued("typed", chosen))
        val result = narrowQueuedGuidancePermissions(batch, chosen)
        assertEquals(result, narrowQueuedGuidancePermissions(batch.reversed(), chosen))
        assertFalse(result.context.skills.skillModifyAccess)
        assertFalse(result.context.shell.sandboxEnabled)
        assertFalse(result.context.actions.subagents.subagentToolsEnabled)
        assertFalse(result.context.web.webSearchEnabled)
        assertFalse(result.context.actions.ask.askUserEnabled)
        assertFalse(result.context.history.accessPastConversations)
        assertTrue(result.context.plans.todoEnabled)
        assertTrue(result.context.shell.shellEnabled)
        assertEquals(chosen.context.copy(
            skills = chosen.context.skills.copy(skillModifyAccess = false),
            shell = chosen.context.shell.copy(sandboxEnabled = false),
            actions = chosen.context.actions.copy(
                subagents = chosen.context.actions.subagents.copy(subagentToolsEnabled = false),
                ask = chosen.context.actions.ask.copy(askUserEnabled = false),
            ),
            web = chosen.context.web.copy(webSearchEnabled = false),
            history = chosen.context.history.copy(accessPastConversations = false),
        ), result.context)
        assertEquals(chosen.selectedModelId, result.selectedModelId)
        assertSame(chosen.config, result.config)
    }

    @Test fun ordinaryTypedBatchesWithTheSamePermissionsReturnTheChosenSnapshotUnchanged() {
        val first = snapshot("UI:older")
        val chosen = snapshot("UI:last")
        val batch = listOf(queued("first", first), queued("last", chosen))
        assertSame(chosen, narrowQueuedGuidancePermissions(batch, chosen))
        assertSame(chosen, narrowQueuedGuidancePermissions(listOf(queued("legacy", null)), chosen))
        assertSame(chosen, narrowQueuedGuidancePermissions(emptyList(), chosen))
    }

    @Test fun chosenRestrictionsAndCompactSpecificRestrictionsCanNeverBeEnabledByAnEarlierSnapshot() {
        val chosen = snapshot("UI:last", context(false), context().copy(plans = context().plans.copy(todoEnabled = false)))
        val earlier = snapshot("Parent:model")
        val result = narrowQueuedGuidancePermissions(listOf(queued("earlier", earlier), queued("last", chosen)), chosen)
        assertTrue(permissions(result.context).none { it })
        assertTrue(permissions(result.automaticCompact.generationContext).none { it })
        val drainCaptured = narrowQueuedGuidancePermissions(listOf(queued("legacy", null)), chosen)
        assertTrue(permissions(drainCaptured.context).none { it })
        assertTrue(permissions(drainCaptured.automaticCompact.generationContext).none { it })
        val ordinary = snapshot("UI:ordinary", context(), context(false))
        assertSame(ordinary, narrowQueuedGuidancePermissions(listOf(queued("last", ordinary)), ordinary))
    }

    @Test fun shellCapabilitiesAreAnIntersectionOfTargetsAndKeepOnlyChosenConnectionObjects() {
        val a = ShellDeviceConfig(id = "a", name = "A", serverUrl = "a-endpoint", apiKey = "chosen-a")
        val b = ShellDeviceConfig(id = "b", name = "B", serverUrl = "b-endpoint", apiKey = "chosen-b")
        val c = ShellDeviceConfig(id = "c", name = "C", serverUrl = "c-endpoint", apiKey = "chosen-c")
        val d = ShellDeviceConfig(id = "d", name = "D", serverUrl = "d-endpoint")
        val first = snapshot("Parent:first", context().copy(shell = context().shell.copy(shellDevices = listOf(
            a.copy(apiKey = "earlier-a"), b.copy(apiKey = "earlier-b"), d,
        ))))
        val second = snapshot("Parent:second", context().copy(shell = context().shell.copy(shellDevices = listOf(
            b.copy(name = "Renamed B", apiKey = "other-b"), c,
        ))))
        val chosen = snapshot("UI:last", context().copy(shell = context().shell.copy(shellDevices = listOf(c, b, a))))
        val result = narrowQueuedGuidancePermissions(listOf(
            queued("first", first), queued("second", second), queued("last", chosen),
        ), chosen)
        assertEquals(listOf(b), result.context.shell.enabledShellDevices)
        assertSame(b, result.context.shell.enabledShellDevices.single())
        assertEquals(listOf(b), result.automaticCompact.generationContext.shell.enabledShellDevices)
        assertEquals("chosen-b", result.context.shell.enabledShellDevices.single().apiKey)
        assertEquals(listOf(c, b, a), chosen.context.shell.enabledShellDevices)
    }

    @Test fun sameDeviceIdDoesNotAuthorizeAChangedServerTargetOrSshAccount() {
        val base = ShellDeviceConfig(id = "shared", name = "Server", serverUrl = "admitted-endpoint",
            conchPublicKey = "admitted-key")
        val ssh = ShellDeviceConfig(id = "ssh", name = "SSH", type = "ssh", sshHost = "admitted-host",
            sshPort = 22, sshUser = "admitted-user", sshHostKey = "admitted-host-key")
        val parent = snapshot("Parent:model", context().copy(shell = context().shell.copy(shellDevices = listOf(base, ssh))))
        val changedTargets = listOf(
            base.copy(serverUrl = "different-endpoint"), base.copy(conchPublicKey = "different-key"),
            base.copy(type = "ssh"), ssh.copy(sshHost = "different-host"), ssh.copy(sshPort = 23),
            ssh.copy(sshUser = "different-user"), ssh.copy(sshHostKey = "different-host-key"),
        )
        changedTargets.forEach { target ->
            val chosen = snapshot("UI:last", context().copy(shell = context().shell.copy(shellDevices = listOf(target))))
            val result = narrowQueuedGuidancePermissions(listOf(queued("parent", parent), queued("last", chosen)), chosen)
            assertTrue(result.context.shell.enabledShellDevices.isEmpty())
        }
    }

    @Test fun sshCredentialChangesKeepTargetIntersectionAndOnlyChosenCredentials() {
        val admitted = ShellDeviceConfig(
            id = "ssh", name = "SSH", type = "ssh", sshHost = "host", sshUser = "user",
            sshHostKey = "pin", sshPassword = "old password",
        )
        val chosenDevice = admitted.copy(
            sshAuthMode = com.newoether.agora.data.SSH_AUTH_PRIVATE_KEY,
            sshPassword = "", sshPrivateKey = "chosen key", sshKeyPassphrase = "chosen passphrase",
        )
        val parent = snapshot("Parent:model", context().copy(shell = context().shell.copy(shellDevices = listOf(admitted))))
        val chosen = snapshot("UI:last", context().copy(shell = context().shell.copy(shellDevices = listOf(chosenDevice))))
        val result = narrowQueuedGuidancePermissions(listOf(queued("parent", parent)), chosen)
        assertSame(chosenDevice, result.context.shell.enabledShellDevices.single())
        assertEquals("chosen key", result.context.shell.enabledShellDevices.single().sshPrivateKey)
        assertEquals("chosen passphrase", result.context.shell.enabledShellDevices.single().sshKeyPassphrase)
    }

    @Test fun webConfigurationsAndCredentialsAreNeverMixedAcrossModels() {
        val parent = snapshot("Parent:model", context().copy(
            web = WebSearchAccess(true, webSearchProvider = "brave", apiKey = "parent key", webSearchBaseUrl = "parent endpoint"),
            image = ImageGenerationSettings(imageGenApiKey = "parent image key"),
        ))
        val chosen = snapshot("UI:last", context().copy(
            web = WebSearchAccess(true, webSearchProvider = "kagi", apiKey = "chosen key", webSearchBaseUrl = "chosen endpoint"),
            image = ImageGenerationSettings(imageGenApiKey = "chosen image key", imageGenModel = "chosen image model"),
        ))
        assertSame(chosen, narrowQueuedGuidancePermissions(listOf(queued("parent", parent), queued("last", chosen)), chosen))
        val deniedParent = parent.copy(context = parent.context.copy(web = parent.context.web.copy(webSearchEnabled = false)))
        val result = narrowQueuedGuidancePermissions(listOf(queued("parent", deniedParent), queued("last", chosen)), chosen)
        assertFalse(result.context.web.webSearchEnabled)
        assertEquals("kagi", result.context.web.webSearchProvider)
        assertSame(chosen.context.web.apiKey, result.context.web.apiKey)
        assertEquals("chosen endpoint", result.context.web.webSearchBaseUrl)
        assertEquals("chosen image key", result.context.image!!.imageGenApiKey)
        assertEquals("chosen image model", result.context.image.imageGenModel)
    }

    @Test fun compactNarrowingPreservesItsOwnConnectionAndProviderConfiguration() {
        val device = ShellDeviceConfig(id = "a", name = "A", serverUrl = "endpoint", apiKey = "ordinary key")
        val parent = snapshot("Parent:model", context().copy(
            shell = context().shell.copy(shellDevices = listOf(device.copy(apiKey = "parent key"))),
            skills = context().skills.copy(skillModifyAccess = false),
        ))
        val ordinaryContext = context().copy(shell = context().shell.copy(shellDevices = listOf(device)))
        val compactContext = ordinaryContext.copy(
            shell = ordinaryContext.shell.copy(shellDevices = listOf(device.copy(apiKey = "compact key"))),
            web = ordinaryContext.web.copy(webSearchEnabled = false),
            plans = ordinaryContext.plans.copy(todoEnabled = false),
            actions = ordinaryContext.actions.copy(
                subagents = ordinaryContext.actions.subagents.copy(subagentToolsEnabled = false),
            ),
            image = ordinaryContext.image!!.copy(imageGenModel = "compact image model", imageGenApiKey = "compact image key"),
            toolTimeoutMs = 456L,
        )
        val chosen = snapshot("UI:last", ordinaryContext, compactContext)
        val result = narrowQueuedGuidancePermissions(listOf(queued("parent", parent), queued("last", chosen)), chosen)
        assertFalse(result.context.skills.skillModifyAccess)
        assertFalse(result.automaticCompact.generationContext.skills.skillModifyAccess)
        assertFalse(result.automaticCompact.generationContext.web.webSearchEnabled)
        assertFalse(result.automaticCompact.generationContext.plans.todoEnabled)
        assertFalse(result.automaticCompact.generationContext.actions.subagents.subagentToolsEnabled)
        assertEquals("ordinary key", result.context.shell.enabledShellDevices.single().apiKey)
        assertEquals("compact key", result.automaticCompact.generationContext.shell.enabledShellDevices.single().apiKey)
        assertEquals("compact image model", result.automaticCompact.generationContext.image!!.imageGenModel)
        assertEquals(456L, result.automaticCompact.generationContext.toolTimeoutMs)
        assertEquals(chosen.automaticCompact.copy(
            generationContext = compactContext.copy(skills = compactContext.skills.copy(skillModifyAccess = false)),
        ), result.automaticCompact)
    }

    @Test fun queuedPhonePermissionsIntersectModeReadinessAndAutomationLineage() {
        val allowed = context().let { source ->
            source.copy(
                actions = source.actions.copy(
                    phone = source.actions.phone.copy(phoneEnabled = true, phoneReady = true, phoneAllowAutomation = true),
                ),
            )
        }
        val chosen = snapshot("last", allowed)
        val automated = snapshot("task", allowed.copy(
            actions = allowed.actions.copy(
                phone = allowed.actions.phone.copy(automationCaller = true, phoneAllowAutomation = false),
            ),
        ))
        val narrowed = narrowQueuedGuidancePermissions(listOf(queued("task", automated), queued("typed", chosen)), chosen)
        assertTrue(narrowed.context.actions.phone.automationCaller)
        assertFalse(narrowed.context.actions.phone.phoneAllowAutomation)
        assertTrue(com.newoether.agora.phone.phoneDefinitions(narrowed.context.actions.phone).isEmpty())
        val differentMode = snapshot("parent", allowed.copy(
            actions = allowed.actions.copy(phone = allowed.actions.phone.copy(phoneMode = "root")),
        ))
        assertFalse(narrowQueuedGuidancePermissions(listOf(queued("parent", differentMode)), chosen).context.actions.phone.phoneEnabled)
        val notReady = snapshot("parent", allowed.copy(
            actions = allowed.actions.copy(phone = allowed.actions.phone.copy(phoneReady = false)),
        ))
        assertFalse(narrowQueuedGuidancePermissions(listOf(queued("parent", notReady)), chosen).context.actions.phone.phoneReady)
    }

    @Test fun uncapturedAutomationInputsCannotAcquireInteractivePhoneAdmissionAtDrain() {
        val chosen = snapshot("typed", context().let { source ->
            source.copy(
                actions = source.actions.copy(
                    phone = source.actions.phone.copy(phoneEnabled = true, phoneReady = true),
                ),
            )
        })
        for (source in listOf(MessageSource.TASK, MessageSource.LOOP)) {
            val result = narrowQueuedGuidancePermissions(listOf(queued("legacy", null, source)), chosen)
            assertTrue(result.context.actions.phone.automationCaller)
            assertTrue(result.automaticCompact.generationContext.actions.phone.automationCaller)
            assertTrue(com.newoether.agora.phone.phoneDefinitions(result.context.actions.phone).isEmpty())
        }
    }

    @Test fun restrictionsNeverReplaceChosenConversationOrEffectIdentity() {
        val parent = snapshot("Parent:model", context(false))
        val stale = RunEffectIdentity("child", 1L, "parent-run", 1, "old-effect")
        assertSame(stale, ToolProjection.subagent.select(parent.context, stale, null).toolEffectIdentity)
        val chosen = snapshot("UI:last")
        val result = narrowQueuedGuidancePermissions(listOf(queued("parent", parent), queued("last", chosen)), chosen)
        assertEquals("child", result.context.conversationId)
        assertNull(ToolProjection.subagent.select(result.context, null, null).toolEffectIdentity)
        assertEquals(chosen.runId, result.runId)
        assertEquals(chosen.conversationId, result.conversationId)
    }

    @Test fun scheduledGuidanceKeepsOnlyMatchingRemoteAdmissions() {
        fun admitted(revision: String?) = snapshot("model", context().let {
            it.copy(actions = it.actions.copy(remoteRevision = revision))
        })
        val current = admitted("current")
        for (source in listOf(MessageSource.TASK, MessageSource.LOOP)) {
            fun merge(earlier: GenerationAdmissionSnapshot?) = narrowQueuedGuidancePermissions(
                listOf(queued("first", earlier, source), queued("second", current)), current,
            )
            val same = merge(current)
            assertEquals("current", same.context.actions.remoteRevision)
            assertEquals("current", same.automaticCompact.generationContext.actions.remoteRevision)
            assertFalse(same.context.actions.automationToolsEnabled)
            for (row in listOf(null, admitted(null), admitted("old"))) {
                val result = merge(row)
                assertNull(result.context.actions.remoteRevision)
                assertNull(result.automaticCompact.generationContext.actions.remoteRevision)
            }
        }
    }

    @Test fun earlierGroupDenialCannotBeRestoredByLaterInputOrCompact() {
        val earlier = snapshot("before", context().copy(
            disabledToolGroups = setOf("todo", "web", "terminal", "unknown-before"),
        ))
        val later = snapshot("after", context().copy(disabledToolGroups = setOf("unknown-after")))
        val rows = listOf(queued("a", earlier), queued("b", later))
        val result = narrowQueuedGuidancePermissions(rows, later)
        assertEquals(result, narrowQueuedGuidancePermissions(rows.reversed(), later))
        val executor = GenerationToolExecutor.forTest(
            listOf(TodoToolProvider(mockk()), WebSearchToolProvider(), ShellToolProvider()),
        )
        assertTrue(executor.definitions(later.context).any { it.function.name == "todo_update" })
        for (tools in listOf(result.context, result.automaticCompact.generationContext)) {
            assertEquals(setOf("todo", "unknown-after"), tools.disabledToolGroups)
            val names = executor.definitions(tools).map { it.function.name }
            assertFalse("todo_update" in names)
            assertTrue("web_search" in names)
            assertTrue("shell_exec" in names)
        }
    }

    @Test fun spawnCandidatesIntersectWithoutChangingMainModelOrBorrowingHintsAndCredentials() {
        fun restricted(ids: List<String>?, hint: String? = null) = context().let { source ->
            source.copy(
                actions = source.actions.copy(
                    subagents = SubagentGrant(true, subagentModelIds = ids, subagentRecommendedModel = hint),
                ),
            )
        }
        val chosen = snapshot("main", restricted(listOf("z", "a", "b"), "b"), restricted(listOf("a", "z"), "a"))
        val other = snapshot("earlier", restricted(listOf("a", "z", "x"), "z"))
        val rows = listOf(queued("early", other), queued("late", chosen))
        val result = narrowQueuedGuidancePermissions(rows, chosen)
        assertEquals(result, narrowQueuedGuidancePermissions(rows.reversed(), chosen))
        assertEquals(listOf("z", "a"), result.context.actions.subagents.subagentModelIds)
        assertNull(result.context.actions.subagents.subagentRecommendedModel)
        assertEquals(listOf("a", "z"), result.automaticCompact.generationContext.actions.subagents.subagentModelIds)
        assertEquals("a", result.automaticCompact.generationContext.actions.subagents.subagentRecommendedModel)
        assertEquals(chosen.selectedModelId, result.selectedModelId)
        assertSame(chosen.config, result.config)
        assertSame(chosen.providerInstances, result.providerInstances)
        for (empty in listOf(null, emptyList<String>(), listOf("disjoint"))) {
            val denied = snapshot("denied", restricted(empty))
            val narrowed = narrowQueuedGuidancePermissions(listOf(queued("denied", denied)), chosen)
            for (tools in listOf(narrowed.context, narrowed.automaticCompact.generationContext)) {
                assertTrue(tools.actions.subagents.subagentToolsEnabled)
                assertEquals(emptyList<String>(), tools.actions.subagents.subagentModelIds)
                assertNull(tools.actions.subagents.subagentRecommendedModel)
            }
        }
    }
}

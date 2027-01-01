package com.newoether.agora.viewmodel

import com.newoether.agora.data.ProviderRequestDefaults
import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.api.ProviderConfig
import com.newoether.agora.api.resolveRequest
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.local.ChatEntity
import com.newoether.agora.data.local.NewChatPersistEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GenerationRequestBuilderProviderDisplayTest {
    @Test
    fun askUserTimeoutIsFrozenForTheAdmittedContextAndChangesForTheNextRun() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val timeoutMinutes = MutableStateFlow(1)
        every { fixture.settings.tools.askUserTimeoutMinutes.state } returns timeoutMinutes
        val first = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        assertEquals(1, first.context.actions.ask.askUserTimeoutMinutes)

        timeoutMinutes.value = 60
        val next = fixture.builder.captureAdmissionSnapshot("conversation", "next-run", fixture.modelId)

        assertEquals(60, next.context.actions.ask.askUserTimeoutMinutes)
        assertEquals(1, first.context.actions.ask.askUserTimeoutMinutes)
    }

    @Test
    fun globalTodoAndSubagentPermissionsMatchAdmissionAndProjectionIndependently() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val todoEnabled = MutableStateFlow(true)
        val subagentEnabled = MutableStateFlow(true)
        every { fixture.settings.tools.todoEnabled.state } returns todoEnabled
        every { fixture.settings.automation.subagentToolsEnabled.state } returns subagentEnabled
        val todoTools = com.newoether.agora.tool.TodoToolProvider(fixture.conversations)
        val subagentTools = com.newoether.agora.tool.SubagentToolProvider(mockk())
        for (todo in listOf(false, true)) {
            for (subagent in listOf(false, true)) {
                todoEnabled.value = todo
                subagentEnabled.value = subagent
                val admitted = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
                val projected = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
                for (context in listOf(admitted.context, projected.context)) {
                    assertEquals(todo, context.plans.todoEnabled)
                    assertEquals(subagent, context.actions.subagents.subagentToolsEnabled)
                    assertEquals(if (todo) 2 else 0, todoTools.definitionsFor(context).size)
                    assertEquals(if (subagent) 5 else 0, subagentTools.definitionsFor(context).size)
                    assertTrue(context.shell.shellEnabled)
                    assertTrue(context.history.accessPastConversations)
                }
            }
        }
    }

    @Test
    fun globalTodoAndSubagentChangesAffectOnlyNewSnapshots() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val todoEnabled = MutableStateFlow(true)
        val subagentEnabled = MutableStateFlow(true)
        every { fixture.settings.tools.todoEnabled.state } returns todoEnabled
        every { fixture.settings.automation.subagentToolsEnabled.state } returns subagentEnabled
        val admitted = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        todoEnabled.value = false
        subagentEnabled.value = false
        assertTrue(admitted.context.plans.todoEnabled)
        assertTrue(admitted.context.actions.subagents.subagentToolsEnabled)
        val disabled = fixture.builder.captureAdmissionSnapshot("conversation", "next-run", fixture.modelId)
        val projected = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
        for (context in listOf(disabled.context, projected.context)) {
            assertFalse(context.plans.todoEnabled)
            assertFalse(context.actions.subagents.subagentToolsEnabled)
        }
        todoEnabled.value = true
        subagentEnabled.value = true
        assertFalse(disabled.context.plans.todoEnabled)
        assertFalse(disabled.context.actions.subagents.subagentToolsEnabled)
    }

    @Test
    fun childPermissionsRemainRestrictedUnderEveryGlobalToggleCombination() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val todoEnabled = MutableStateFlow(true)
        val subagentEnabled = MutableStateFlow(true)
        every { fixture.settings.tools.todoEnabled.state } returns todoEnabled
        every { fixture.settings.automation.subagentToolsEnabled.state } returns subagentEnabled
        coEvery { fixture.conversations.getConversation("conversation") } returns
            ChatEntity("conversation", "Child", parentConversationId = "parent")
        for (todo in listOf(false, true)) {
            for (subagent in listOf(false, true)) {
                todoEnabled.value = todo
                subagentEnabled.value = subagent
                val admitted = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
                val projected = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
                for (context in listOf(admitted.context, projected.context)) {
                    assertEquals(todo, context.plans.todoEnabled)
                    assertFalse(context.actions.subagents.subagentToolsEnabled)
                    assertFalse(context.history.accessPastConversations)
                    assertTrue(context.shell.shellEnabled)
                    assertTrue(context.skills.skillReadAccess)
                }
            }
        }
        coVerify(exactly = 0) { fixture.conversations.getConversation("parent") }
    }

    @Test
    fun subagentAdmissionAndContextProjectionDisableDelegationAndHistoryButKeepOtherTools() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        coEvery { fixture.conversations.getConversation("conversation") } returns
            ChatEntity("conversation", "Child", parentConversationId = "parent")
        val admitted = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        val projected = fixture.builder.captureContextProjectionSnapshot("conversation", fixture.modelId)
        for (context in listOf(admitted.context, projected.context)) {
            assertFalse(context.actions.subagents.subagentToolsEnabled)
            assertFalse(context.history.accessPastConversations)
            assertTrue(context.shell.shellEnabled)
            assertTrue(context.skills.skillReadAccess)
            assertTrue(context.actions.subagents.subagentModelIds.isNullOrEmpty())
        }
        coVerify(exactly = 0) { fixture.conversations.getConversation("parent") }
    }
    @Test
    fun foregroundExistingAdmissionWaitsForSettingsThenUsesCapturedConversation() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val gate = CompletableDeferred<Unit>()
        coEvery { fixture.settings.awaitInitialLoad() } coAnswers { gate.await(); fixture.directory }
        coEvery { fixture.conversations.getConversation("conversation") } returns
            ChatEntity("conversation", "Existing")
        val target = ForegroundSendTarget(
            "conversation", "conversation", "run", false, null, fixture.modelId,
        )
        val pending = async {
            fixture.builder.prepareForegroundSend(target, ConversationComposerSnapshot(), fixture.appContext, fixture.snackbars::add)
        }
        runCurrent()
        assertFalse(pending.isCompleted)
        coVerify(exactly = 0) { fixture.providerRegistry.capture() }
        coVerify(exactly = 0) { fixture.conversations.getConversation(any()) }
        gate.complete(Unit)
        val admission = requireNotNull(pending.await())
        assertEquals(target, admission.target)
        assertEquals("run", admission.generationSnapshot.runId)
        assertEquals("conversation", admission.generationSnapshot.conversationId)
        assertNull(admission.newConversation)
        assertNull(admission.newChatPersistSnapshot)
        coVerify(exactly = 1) { fixture.conversations.getConversation("conversation") }
    }

    @Test
    fun foregroundNewAdmissionWaitsForCapturedWorkspaceAndKeepsFrozenDraft() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val gate = CompletableDeferred<NewChatPersistEntity?>()
        val capturedSettings = ConversationSettings(codeExecutionEnabled = false)
        val persisted = NewChatPersistEntity(
            modelId = "older:model",
            draftText = "older draft",
            conversationSettingsJson = Json.encodeToString(capturedSettings),
        )
        val target = ForegroundSendTarget(
            NEW_CHAT_WORKSPACE_ID, "new-conversation", "new-run", true, 7L, fixture.modelId,
            NewChatWorkspaceSnapshot.pending(null, gate),
        )
        val pending = async {
            fixture.builder.prepareForegroundSend(
                target, ConversationComposerSnapshot(text = "frozen draft"), fixture.appContext, fixture.snackbars::add,
            )
        }
        runCurrent()
        assertFalse(pending.isCompleted)
        verify(exactly = 0) { fixture.directory.activeKey(any()) }
        gate.complete(persisted)
        val admission = requireNotNull(pending.await())
        assertEquals(target, admission.target)
        assertEquals(fixture.modelId, admission.newConversation?.modelId)
        assertEquals("frozen draft", admission.newConversation?.title)
        assertEquals(capturedSettings, admission.newConversationSettings)
        assertEquals("frozen draft", admission.newChatPersistSnapshot?.draftText)
        assertEquals("older:model", admission.newChatPersistSnapshot?.modelId)
        assertFalse(admission.generationSnapshot.config.providerOptions.codeExecutionEnabled)
        coVerify(exactly = 0) { fixture.conversations.getConversation(any()) }
    }

    @Test
    fun foregroundAdmissionCancellationDuringProviderWaitDoesNotReadConversation() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val gate = CompletableDeferred<Unit>()
        coEvery { fixture.providerRegistry.capture() } coAnswers { gate.await(); fixture.directory }
        val target = ForegroundSendTarget(
            "conversation", "conversation", "run", false, null, fixture.modelId,
        )
        val pending = async {
            fixture.builder.prepareForegroundSend(target, ConversationComposerSnapshot(), fixture.appContext, fixture.snackbars::add)
        }
        runCurrent()
        assertFalse(pending.isCompleted)
        pending.cancelAndJoin()
        gate.complete(Unit)
        runCurrent()
        assertTrue(pending.isCancelled)
        coVerify(exactly = 0) { fixture.conversations.getConversation(any()) }
        verify(exactly = 0) { fixture.directory.activeKey(any()) }
    }

    @Test
    fun foregroundBlankModelUsesOriginalValidationContextAndRejectsBeforeProvider() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val validationContext = mockk<Context>()
        every { validationContext.getString(R.string.no_model_selected) } returns "Select a model"
        val target = ForegroundSendTarget("conversation", "conversation", "run", false, null, "")
        assertNull(fixture.builder.prepareForegroundSend(target, ConversationComposerSnapshot(), validationContext, fixture.snackbars::add))
        assertEquals(listOf("Select a model"), fixture.snackbars)
        coVerify(exactly = 0) { fixture.providerRegistry.capture() }
    }

    @Test
    fun serviceTierSnapshotUsesEachActualModelAndKeepsSavedSelection() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val saved = MutableStateFlow("ultrafast")
        every { fixture.settings.generation.openAiServiceTierEnabled.state } returns MutableStateFlow(true)
        every { fixture.settings.generation.openAiServiceTier.state } returns saved
        every { fixture.directory.defaults } returns ProviderRequestDefaults(responsesApi = true)
        every { fixture.settings.compaction.contextCompactModel.state } returns
            MutableStateFlow("${Constants.PROVIDER_OPENAI}:gpt-5.6-sol")

        val snapshot = fixture.builder.captureAdmissionSnapshot(
            "conversation", "run", "${Constants.PROVIDER_OPENAI}:gpt-4o",
        )
        assertEquals("gpt-4o", snapshot.config.modelId)
        assertEquals("gpt-5.6-sol", snapshot.automaticCompact.generationConfig.modelId)
        assertEquals("ultrafast", saved.value)
        saved.value = "default"
        assertEquals("fast", snapshot.config.providerOptions.openAiServiceTier)
        assertEquals("ultrafast", snapshot.automaticCompact.generationConfig.providerOptions.openAiServiceTier)
        assertEquals("default", saved.value)

        val disabled = fixture.builder.captureContextProjectionSnapshot(
            "conversation", "${Constants.PROVIDER_OPENAI}:gpt-4o",
            conversationSettingsOverride = ConversationSettings(openAiServiceTierEnabled = false),
        )
        assertNull(disabled.config.providerOptions.openAiServiceTier)
    }

    @Test
    fun selectedCompactAndTranscriptionProvidersHaveIndependentFrozenCacheFields() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)
        val custom = CustomProviderConfig(
            "Relay", CustomEndpointProtocol.ANTHROPIC,
            id = "custom-provider-00000000-0000-4000-8000-000000000001",
            anthropicCacheEnabled = false, anthropicCacheTtl = "5m",
        )
        val providers = MutableStateFlow(listOf(custom))
        every { fixture.settings.providers.customProviders } returns providers
        every { fixture.settings.compaction.contextCompactModel.state } returns MutableStateFlow("${custom.providerId}:model")
        every { fixture.settings.images.imageTranscriptionEnabled.state } returns MutableStateFlow(true)
        every { fixture.settings.images.imageTranscriptionEnabledModels } returns MutableStateFlow(setOf(fixture.modelId))
        every { fixture.settings.images.imageTranscriptionModel.state } returns MutableStateFlow("${custom.providerId}:vision")
        every { fixture.directory.providerForModel(any()) } answers { firstArg<String>().substringBefore(':') }
        val snapshot = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        providers.value = listOf(custom.copy(anthropicCacheEnabled = true, anthropicCacheTtl = "1h"))
        assertFalse(snapshot.config.providerOptions.anthropicCacheEnabled)
        assertEquals("1h", snapshot.config.providerOptions.anthropicCacheTtl)
        assertFalse(snapshot.automaticCompact.generationConfig.providerOptions.anthropicCacheEnabled)
        assertEquals("5m", snapshot.automaticCompact.generationConfig.providerOptions.anthropicCacheTtl)
        assertFalse(snapshot.transcription.transcriptionAnthropicCacheEnabled)
        assertEquals("5m", snapshot.transcription.transcriptionAnthropicCacheTtl)
    }
    @Test
    fun cacheChoiceIsFrozenForGenerationCompactAndTranscription() = runTest {
        val fixture = RequestBuilderFixture(providerName = Constants.PROVIDER_ANTHROPIC, lowContextModeEnabled = false)
        val enabled = MutableStateFlow(false)
        val ttl = MutableStateFlow("5m")
        // The hot preview still has its defaults. Admission takes cache values from the captured directory.
        every { fixture.directory.defaults } answers {
            ProviderRequestDefaults(promptCache = enabled.value, cacheTtl = ttl.value)
        }
        every { fixture.settings.images.imageTranscriptionEnabled.state } returns MutableStateFlow(true)
        every { fixture.settings.images.imageTranscriptionEnabledModels } returns MutableStateFlow(setOf(fixture.modelId))
        every { fixture.settings.images.imageTranscriptionModel.state } returns MutableStateFlow(fixture.modelId)
        val snapshot = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)
        enabled.value = true
        ttl.value = "1h"
        assertFalse(snapshot.config.providerOptions.anthropicCacheEnabled)
        assertEquals("5m", snapshot.config.providerOptions.anthropicCacheTtl)
        assertFalse(snapshot.automaticCompact.generationConfig.providerOptions.anthropicCacheEnabled)
        assertEquals("5m", snapshot.automaticCompact.generationConfig.providerOptions.anthropicCacheTtl)
        assertFalse(snapshot.transcription.transcriptionAnthropicCacheEnabled)
        assertEquals("5m", snapshot.transcription.transcriptionAnthropicCacheTtl)
    }
    @Test
    fun `preserve mode resolves the ordinary system prompt for the compact request`() = runTest {
        val fixture = RequestBuilderFixture(
            providerName = Constants.PROVIDER_OPENAI,
            lowContextModeEnabled = false,
            compactPreserveSystemPrompt = true,
        )

        val snapshot = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)

        assertTrue(snapshot.automaticCompact.request.preserveSystemPrompt)
        assertEquals(
            RequestBuilderFixture.COMPACT_PROMPT,
            snapshot.automaticCompact.request.prompt,
        )
        // The compact request carries the ordinary template and resolver, so it renders the same
        // complete system prompt as a normal turn instead of a pre-resolved copy.
        val compactConfig = snapshot.automaticCompact.generationConfig
        assertEquals(snapshot.config.prompt.promptTemplate, compactConfig.prompt.promptTemplate)
        assertEquals(
            RequestBuilderFixture.RESOLVED_SYSTEM_PROMPT,
            com.newoether.agora.api.ProviderConfig(
                apiKey = "key", modelId = "model", requestResolver = compactConfig.prompt.requestResolver,
            ).resolveRequest(emptyList()).systemPrompt,
        )
    }
    @Test
    fun `legacy mode keeps the compact prompt as the compact system prompt`() = runTest {
        val fixture = RequestBuilderFixture(Constants.PROVIDER_OPENAI, false)

        val snapshot = fixture.builder.captureAdmissionSnapshot("conversation", "run", fixture.modelId)

        assertFalse(snapshot.automaticCompact.request.preserveSystemPrompt)
        assertEquals(
            RequestBuilderFixture.COMPACT_PROMPT,
            snapshot.automaticCompact.generationConfig.prompt.effectiveSystemPrompt,
        )
    }
    @Test
    fun `conversation tool overrides are reflected immediately in effective settings`() {
        val settings = mockk<SettingsRepository>()
        every { settings.conversationSettings } returns MutableStateFlow(
            mapOf(
                "conversation" to ConversationSettings(
                    webSearchEnabled = false,
                    shellEnabled = false,
                    openAiWebSearchEnabled = false,
                    lowContextModeEnabled = false,
                )
            )
        )
        every { settings.generation.maxContextWindow.state } returns MutableStateFlow(128_000)
        every { settings.generation.defaultTemperature.state } returns MutableStateFlow(null)
        every { settings.generation.defaultMaxTokens.state } returns MutableStateFlow(null)
        every { settings.generation.defaultTopP.state } returns MutableStateFlow(null)
        every { settings.generation.defaultFrequencyPenalty.state } returns MutableStateFlow(null)
        every { settings.generation.defaultPresencePenalty.state } returns MutableStateFlow(null)
        every { settings.generation.codeExecutionEnabled } returns MutableStateFlow(false)
        every { settings.generation.googleSearchEnabled } returns MutableStateFlow(false)
        mockGenerationPreferences(settings)
        every { settings.webSearch.webSearchEnabled.state } returns MutableStateFlow(true)
        every { settings.phoneUse } returns MutableStateFlow(com.newoether.agora.phone.PhoneUseSettings())
        every { settings.tools.shellEnabled.state } returns MutableStateFlow(true)
        every { settings.tools.askUserEnabled.state } returns MutableStateFlow(true)
        every { settings.tools.askUserTimeoutMinutes.state } returns MutableStateFlow(5)
        every { settings.localModels.lowContextMode.state } returns MutableStateFlow(true)
        val builder = GenerationRequestBuilder(
            settings = settings,
            convRepo = mockk<ConversationRepository>(),
            memoryManager = mockk<MemoryManager>(),
            skillManager = mockk<SkillManager>(),
            providerRegistry = mockk<ProviderRegistry>(),
            ragManager = mockk<RagManager>(),
            appContext = mockk<Context>(),
        )

        val effective = builder.buildEffectiveConversationSettings("conversation")

        assertEquals(false, effective.webSearchEnabled)
        assertEquals(false, effective.shellEnabled)
        assertEquals(false, effective.openAiWebSearchEnabled)
        assertEquals(false, effective.lowContextModeEnabled)
        // A conversation without saved settings uses the app defaults, never a client's New Chat page.
        val unsaved = builder.buildEffectiveConversationSettings("unsaved-conversation")
        assertEquals(true, unsaved.webSearchEnabled)
        assertEquals(true, unsaved.shellEnabled)
        assertEquals(true, unsaved.lowContextModeEnabled)
    }

    @Test
    fun `local low context admission omits structured prompt work and preserves compact prompt`() = runTest {
        val fixture = RequestBuilderFixture(
            providerName = Constants.PROVIDER_LOCAL,
            lowContextModeEnabled = true,
        )

        val snapshot = fixture.builder.captureAdmissionSnapshot(
            conversationId = "conversation",
            runId = "run",
            modelId = fixture.modelId,
            resolvedPromptOverride = GenerationRequestBuilder.ResolvedPrompt(
                systemPrompt = "override system",
                userPrepend = "override user prepend",
                userPostpend = "override user postpend",
                assistantPrepend = "override assistant prepend",
                assistantPostpend = "override assistant postpend",
            ),
        )

        assertTrue(snapshot.config.lowContextModeEnabled)
        assertNull(snapshot.config.prompt.effectiveSystemPrompt)
        assertNull(snapshot.config.prompt.userPrepend)
        assertNull(snapshot.config.prompt.userPostpend)
        assertNull(snapshot.config.prompt.assistantPrepend)
        assertNull(snapshot.config.prompt.assistantPostpend)
        assertNull(snapshot.config.prompt.promptTemplate)
        assertNull(snapshot.config.prompt.requestResolver)
        assertFalse(snapshot.config.providerOptions.codeExecutionEnabled)
        assertFalse(snapshot.config.providerOptions.googleSearchEnabled)
        assertFalse(snapshot.config.providerOptions.openAiWebSearchEnabled)
        assertFalse(snapshot.context.skills.skillReadAccess)
        assertFalse(snapshot.context.skills.skillModifyAccess)
        assertTrue(snapshot.config.prompt.promptTemplate?.skillCatalog.isNullOrEmpty())
        coVerify(exactly = 1) { fixture.conversations.getConversation("conversation") }
        verify(exactly = 0) { fixture.memoryManager.getActiveMemory() }
        verify(exactly = 0) { fixture.skillManager.catalog() }

        assertFalse(snapshot.automaticCompact.generationConfig.lowContextModeEnabled)
        assertEquals(
            RequestBuilderFixture.COMPACT_PROMPT,
            snapshot.automaticCompact.generationConfig.prompt.effectiveSystemPrompt,
        )
        assertFalse(snapshot.automaticCompact.generationContext.skills.skillReadAccess)
        assertTrue(snapshot.automaticCompact.generationConfig.prompt.promptTemplate?.skillCatalog.isNullOrEmpty())
    }

    @Test
    fun `local low context disabled preserves structured prompt projection`() = runTest {
        val fixture = RequestBuilderFixture(
            providerName = Constants.PROVIDER_LOCAL,
            lowContextModeEnabled = false,
        )

        val snapshot = fixture.builder.captureContextProjectionSnapshot(
            conversationId = "conversation",
            modelId = fixture.modelId,
        )

        assertFalse(snapshot.config.lowContextModeEnabled)
        assertEquals(RequestBuilderFixture.RESOLVED_SYSTEM_PROMPT, snapshot.config.prompt.effectiveSystemPrompt)
        assertEquals("user-before|", snapshot.config.prompt.userPrepend)
        assertEquals("|user-after", snapshot.config.prompt.userPostpend)
        assertEquals("assistant-before|", snapshot.config.prompt.assistantPrepend)
        assertEquals("|assistant-after", snapshot.config.prompt.assistantPostpend)
        assertTrue(snapshot.config.prompt.promptTemplate != null)
        assertTrue(snapshot.context.skills.skillReadAccess)
        assertEquals(RequestBuilderFixture.SKILL_CATALOG, snapshot.config.prompt.promptTemplate?.skillCatalog)
        verify { fixture.memoryManager.getActiveMemory() }
        verify { fixture.skillManager.catalog() }
    }

    @Test
    fun `disabled active memory access keeps the memory in the prompt and drops only the tool`() = runTest {
        val fixture = RequestBuilderFixture(
            providerName = Constants.PROVIDER_OPENAI,
            lowContextModeEnabled = false,
            accessActiveMemory = false,
        )

        val snapshot = fixture.builder.captureContextProjectionSnapshot(
            conversationId = "conversation",
            modelId = fixture.modelId,
        )

        assertEquals(RequestBuilderFixture.RESOLVED_SYSTEM_PROMPT, snapshot.config.prompt.effectiveSystemPrompt)
        assertFalse(snapshot.context.memory.accessActiveMemory)
        verify { fixture.memoryManager.getActiveMemory() }
    }
    @Test
    fun `active memory and skill catalog are frozen for every provider pass of one run`() = runTest {
        val fixture = RequestBuilderFixture(
            providerName = Constants.PROVIDER_OPENAI,
            lowContextModeEnabled = false,
        )
        val snapshot = fixture.builder.captureAdmissionSnapshot(
            conversationId = "conversation",
            runId = "run",
            modelId = fixture.modelId,
        )
        val resolver = requireNotNull(snapshot.config.prompt.requestResolver)
        // Tool calls edit active memory and skills mid-run; later passes keep the captured text.
        every { fixture.memoryManager.getActiveMemory() } returns "edited mid-run"
        every { fixture.skillManager.catalog() } returns "- edited.md: edited mid-run"
        val config = com.newoether.agora.api.ProviderConfig(apiKey = "key", modelId = "model")
        val first = resolver.resolve(emptyList(), config)
        val second = resolver.resolve(emptyList(), config)
        assertEquals(RequestBuilderFixture.RESOLVED_SYSTEM_PROMPT, first.systemPrompt)
        assertEquals(first.systemPrompt, second.systemPrompt)
    }

    @Test
    fun `remote and ollama ignore a true low context conversation override`() = runTest {
        listOf(Constants.PROVIDER_OPENAI, Constants.PROVIDER_OLLAMA).forEach { providerName ->
            val fixture = RequestBuilderFixture(
                providerName = providerName,
                lowContextModeEnabled = true,
            )

            val snapshot = fixture.builder.captureContextProjectionSnapshot(
                conversationId = "conversation",
                modelId = fixture.modelId,
            )

            assertFalse(providerName, snapshot.config.lowContextModeEnabled)
            assertEquals(
                providerName,
                RequestBuilderFixture.RESOLVED_SYSTEM_PROMPT,
                snapshot.config.prompt.effectiveSystemPrompt,
            )
            assertEquals(providerName, "user-before|", snapshot.config.prompt.userPrepend)
            assertEquals(providerName, "|user-after", snapshot.config.prompt.userPostpend)
            assertTrue(providerName, snapshot.config.prompt.promptTemplate != null)
        }
    }

    @Test
    fun `generation provider admission waits for initial registry sync before resolving`() = runTest {
        val modelId = "custom-provider-00000000-0000-4000-8000-000000000001:model"
        val providerName = "Relay X"
        val settings = mockk<SettingsRepository>()
        val providerRegistry = mockk<ProviderRegistry>()
        val gate = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val directory = mockk<ProviderDirectory>()
        coEvery { providerRegistry.capture() } coAnswers {
            events += "await"
            gate.await()
            events += "synced"
            directory
        }
        every { directory.providerForModel(modelId) } answers {
            events += "resolve"
            providerName
        }
        every { directory.isConfigured(providerName) } returns true

        val builder = GenerationRequestBuilder(
            settings = settings,
            convRepo = mockk<ConversationRepository>(),
            memoryManager = mockk<MemoryManager>(),
            skillManager = mockk<SkillManager>(),
            providerRegistry = providerRegistry,
            ragManager = mockk<RagManager>(),
            appContext = mockk<Context>(),
        )

        val result = async { builder.awaitConfiguredProvider(modelId) {} }
        runCurrent()

        assertEquals(listOf("await"), events)
        assertFalse(result.isCompleted)

        gate.complete(Unit)
        runCurrent()

        assertEquals(
            providerName,
            result.await(),
        )
        assertEquals(listOf("await", "synced", "resolve"), events)
    }

    @Test
    fun `missing custom provider credentials show alias instead of stable id`() = runTest {
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000001"
        val providerAlias = "Relay X"
        val modelId = "$providerId:model"
        val settings = mockk<SettingsRepository>()
        val providerRegistry = mockk<ProviderRegistry>()
        val appContext = mockk<Context>()
        val snackbars = mutableListOf<String>()

        val directory = mockk<ProviderDirectory>()
        coEvery { providerRegistry.capture() } returns directory
        every { directory.customProviders } answers { settings.providers.customProviders.value }
        every { settings.providers.customProviders } returns MutableStateFlow(
            listOf(CustomProviderConfig(name = providerAlias, id = providerId))
        )
        every { directory.providerForModel(modelId) } returns providerId
        every { directory.isConfigured(providerId) } returns false
        every { settings.application.appLanguage } returns MutableStateFlow("system")
        val resources = mockk<android.content.res.Resources>()
        every { appContext.resources } returns resources
        every {
            resources.getString(R.string.no_api_key_for_provider, providerAlias)
        } returns "No credentials configured for $providerAlias."

        val builder = GenerationRequestBuilder(
            settings = settings,
            convRepo = mockk<ConversationRepository>(),
            memoryManager = mockk<MemoryManager>(),
            skillManager = mockk<SkillManager>(),
            providerRegistry = providerRegistry,
            ragManager = mockk<RagManager>(),
            appContext = appContext,
        )

        assertNull(builder.awaitConfiguredProvider(modelId, snackbars::add))
        assertEquals(1, snackbars.size)
        assertTrue(snackbars.single().contains(providerAlias))
        assertFalse(snackbars.single().contains(providerId))
    }
}

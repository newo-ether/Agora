package com.newoether.agora.viewmodel

import com.newoether.agora.data.PromptCatalog
import com.newoether.agora.data.ProviderRequestDefaults
import android.content.Context
import com.newoether.agora.R
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.MemoryManager
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptItemType
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.SkillManager
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow

internal class RequestBuilderFixture(
    providerName: String,
    lowContextModeEnabled: Boolean,
    compactPreserveSystemPrompt: Boolean = false,
    accessActiveMemory: Boolean = true,
    remoteRevision: suspend () -> String? = { null },
    phoneReady: suspend (String) -> Boolean = { false },
) {
    companion object {
        const val COMPACT_PROMPT = "compact prompt"
        const val SKILL_CATALOG = "skill catalog"
        const val RESOLVED_SYSTEM_PROMPT = "system|active memory|skill catalog"
        private const val PROMPT_ID = "prompt-id"
    }

    val modelId = "$providerName:model"
    val appContext = mockk<Context>()
    val snackbars = mutableListOf<String>()
    val settings = mockk<SettingsRepository>()
    val conversations = mockk<ConversationRepository>()
    val memoryManager = mockk<MemoryManager>()
    val skillManager = mockk<SkillManager>()
    val providerRegistry = mockk<ProviderRegistry>()
    val directory = mockk<ProviderDirectory>()
    val ragManager = mockk<RagManager>()
    private val provider = mockk<com.newoether.agora.api.LlmProvider>()

    val builder: GenerationRequestBuilder

    init {
        val prompt = SystemPromptEntry(
            id = PROMPT_ID,
            title = "Prompt",
            systemItems = listOf(
                PromptTemplateItem(type = PromptItemType.CUSTOM, value = "system|"),
                PromptTemplateItem(
                    type = PromptItemType.PREDEFINED,
                    value = PredefinedVariables.ACTIVE_MEMORY,
                ),
                PromptTemplateItem(type = PromptItemType.CUSTOM, value = "|"),
                PromptTemplateItem(
                    type = PromptItemType.PREDEFINED,
                    value = PredefinedVariables.SKILL_CATALOG,
                ),
            ),
            userItems = listOf(
                PromptTemplateItem(type = PromptItemType.CUSTOM, value = "user-before|"),
                PredefinedVariables.promptItem(),
                PromptTemplateItem(type = PromptItemType.CUSTOM, value = "|user-after"),
            ),
            assistantItems = listOf(
                PromptTemplateItem(type = PromptItemType.CUSTOM, value = "assistant-before|"),
                PredefinedVariables.promptItem(),
                PromptTemplateItem(type = PromptItemType.CUSTOM, value = "|assistant-after"),
            ),
        )
        every { settings.conversationSettings } returns MutableStateFlow(
            mapOf(
                "conversation" to ConversationSettings(
                    codeExecutionEnabled = true,
                    googleSearchEnabled = true,
                    openAiWebSearchEnabled = true,
                    lowContextModeEnabled = lowContextModeEnabled,
                )
            )
        )
        every { settings.models.enabled } returns MutableStateFlow(setOf(modelId))
        every { settings.models.subagentEnabled } returns MutableStateFlow(setOf(modelId))
        every { settings.models.subagentRecommended } returns MutableStateFlow(null)
        every { settings.generation.maxContextWindow.state } returns MutableStateFlow(32_768)
        every { settings.models.contexts } returns MutableStateFlow(emptyMap())
        every { settings.localModels.models } returns MutableStateFlow(emptyList())
        every { settings.generation.defaultTemperature.state } returns MutableStateFlow(null)
        every { settings.generation.defaultMaxTokens.state } returns MutableStateFlow(null)
        every { settings.generation.defaultTopP.state } returns MutableStateFlow(null)
        every { settings.generation.defaultFrequencyPenalty.state } returns MutableStateFlow(null)
        every { settings.generation.defaultPresencePenalty.state } returns MutableStateFlow(null)
        every { settings.generation.codeExecutionEnabled } returns MutableStateFlow(true)
        every { settings.generation.googleSearchEnabled } returns MutableStateFlow(true)
        mockGenerationPreferences(settings)
        every { settings.webSearch.webSearchEnabled.state } returns MutableStateFlow(true)
        every { settings.phoneUse } returns MutableStateFlow(com.newoether.agora.phone.PhoneUseSettings())
        every { settings.tools.shellEnabled.state } returns MutableStateFlow(true)
        every { settings.mcp.enabled.state } returns MutableStateFlow(false)
        every { settings.tools.askUserEnabled.state } returns MutableStateFlow(true)
        every { settings.tools.askUserTimeoutMinutes.state } returns MutableStateFlow(5)
        every { settings.tools.todoEnabled.state } returns MutableStateFlow(true)
        stubPlan()
        every { settings.automation.subagentToolsEnabled.state } returns MutableStateFlow(true)
        every { settings.automation.subagentDeleteEnabled.state } returns MutableStateFlow(false)
        every { settings.localModels.lowContextMode.state } returns MutableStateFlow(false)
        every { settings.compaction.contextCompactModel.state } returns MutableStateFlow(null)
        every { settings.compaction.contextCompactPrompt.state } returns MutableStateFlow(COMPACT_PROMPT)
        every { settings.compaction.contextCompactEnabled.state } returns MutableStateFlow(true)
        every { settings.compaction.contextCompactThresholdPercent.state } returns MutableStateFlow(80)
        every { settings.compaction.contextCompactRetainCount.state } returns MutableStateFlow(8)
        every { settings.compaction.contextCompactPreserveSystemPrompt.state } returns
            MutableStateFlow(compactPreserveSystemPrompt)
        every { settings.providers.defaults } returns MutableStateFlow(ProviderRequestDefaults())
        every { directory.defaults } returns ProviderRequestDefaults()
        every { settings.providers.customProviders } returns MutableStateFlow(emptyList())
        every { settings.titles.titleGenerationEnabled.state } returns MutableStateFlow(true)
        every { settings.images.imageGenModel.state } returns MutableStateFlow(null)
        every { settings.images.imageTranscriptionModel.state } returns MutableStateFlow(null)
        every { settings.tools.accessSkills.state } returns MutableStateFlow(true)
        every { settings.tools.accessSkillsModify } returns MutableStateFlow(true)
        every { settings.tools.accessSavedMemories.state } returns MutableStateFlow(true)
        every { settings.tools.accessActiveMemory.state } returns MutableStateFlow(accessActiveMemory)
        every { settings.tools.accessPastConversations.state } returns MutableStateFlow(true)
        every { settings.search.modelSearchMethod.state } returns MutableStateFlow("keyword")
        every { settings.search.ragThreshold.state } returns MutableStateFlow(0.5f)
        every { settings.search.searchMatchLimit.state } returns MutableStateFlow(10)
        every { settings.search.searchContextWindow.state } returns MutableStateFlow(8)
        every { settings.webSearch.apiKeys } returns MutableStateFlow(emptyMap())
        every { settings.webSearch.webSearchProvider.state } returns MutableStateFlow("duckduckgo")
        every { settings.webSearch.webSearchNumResults.state } returns MutableStateFlow(5)
        every { settings.webSearch.baseUrl } returns MutableStateFlow("")
        every { settings.images.imageGenEnabled.state } returns MutableStateFlow(false)
        every { settings.images.imageGenSize.state } returns MutableStateFlow("1024x1024")
        every { settings.automation.automationToolsEnabled.state } returns MutableStateFlow(true)
        every { settings.shell.devices } returns MutableStateFlow(emptyList())
        every { settings.tools.sandboxEnabled.state } returns MutableStateFlow(true)
        every { settings.tools.sharedStorage.state } returns MutableStateFlow(true)
        every { settings.images.imageTranscriptionEnabled.state } returns MutableStateFlow(false)
        every { settings.images.imageTranscriptionEnabledModels } returns MutableStateFlow(emptySet())
        every { settings.images.imageTranscriptionBatchSize.state } returns MutableStateFlow(3)
        every { settings.images.imageTranscriptionPrompt.state } returns MutableStateFlow("transcribe")
        every { settings.prompts.catalog } returns MutableStateFlow(PromptCatalog(listOf(prompt), PROMPT_ID))
        coEvery { settings.awaitInitialLoad() } returns Unit
        every { appContext.getString(R.string.new_chat) } returns "New chat"

        coEvery { providerRegistry.capture() } returns directory
        every { directory.activeKey(any()) } returns "key"
        every { directory.userCaFor(any()) } returns null
        every { directory.canonicalModelId(any()) } answers { firstArg() }
        every { directory.customProviders } answers { settings.providers.customProviders.value }
        every { directory.providerForModel(any()) } returns providerName
        every { providerRegistry.canonicalModelId(any()) } answers { firstArg() }
        every { providerRegistry.providerForModel(any()) } returns providerName
        every { directory.isConfigured(any()) } returns true
        every { directory.instances } returns mapOf(providerName to provider)
        every { directory.getEffectiveBaseUrl(any()) } returns null

        every { ragManager.activeEmbeddingModel } returns MutableStateFlow(null)
        coEvery { conversations.getConversation(any()) } returns null
        stubLibraryProjection(memoryManager, skillManager)

        builder = GenerationRequestBuilder(
            settings = settings,
            convRepo = conversations,
            memoryManager = memoryManager,
            skillManager = skillManager,
            providerRegistry = providerRegistry,
            ragManager = ragManager,
            appContext = appContext,
            phoneReady = phoneReady,
            remoteRevision = remoteRevision,
        )
    }
}

internal fun mockGenerationPreferences(settings: SettingsRepository) {
    every { settings.generation.thinkingEnabled.state } returns MutableStateFlow(true)
    every { settings.providers.certificates } returns MutableStateFlow(emptyMap())
    every { settings.generation.retries } returns MutableStateFlow(com.newoether.agora.api.GenerationRetries())
    every { settings.generation.replayReasoningInHistory.state } returns MutableStateFlow(false)
    every { settings.generation.thinkingLevel.state } returns MutableStateFlow("medium")
    every { settings.generation.thinkingBudgetEnabled.state } returns MutableStateFlow(false)
    every { settings.generation.thinkingBudgetTokens.state } returns MutableStateFlow(4096)
    every { settings.generation.openAiServiceTierEnabled.state } returns MutableStateFlow(false)
    every { settings.generation.openAiServiceTier.state } returns MutableStateFlow("auto")
}

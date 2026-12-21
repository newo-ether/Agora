package com.newoether.agora.viewmodel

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

/**
 * Stubbed settings, repositories, provider registry and context shared by the
 * GenerationRequestBuilder test classes, so each test only overrides what it asserts on.
 */
internal class RequestBuilderFixture(
    providerName: String,
    lowContextModeEnabled: Boolean,
    compactPreserveSystemPrompt: Boolean = false,
    accessActiveMemory: Boolean = true,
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
    private val ragManager = mockk<RagManager>()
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
        every { settings.enabledModels } returns MutableStateFlow(setOf(modelId))
        every { settings.subagentEnabledModels } returns MutableStateFlow(setOf(modelId))
        every { settings.subagentRecommendedModel } returns MutableStateFlow(null)
        every { settings.maxContextWindow } returns MutableStateFlow(32_768)
        every { settings.defaultTemperature } returns MutableStateFlow(null)
        every { settings.defaultMaxTokens } returns MutableStateFlow(null)
        every { settings.defaultTopP } returns MutableStateFlow(null)
        every { settings.defaultFrequencyPenalty } returns MutableStateFlow(null)
        every { settings.defaultPresencePenalty } returns MutableStateFlow(null)
        every { settings.codeExecutionEnabled } returns MutableStateFlow(true)
        every { settings.googleSearchEnabled } returns MutableStateFlow(true)
        every { settings.thinkingEnabled } returns MutableStateFlow(true)
        every { settings.replayReasoningInHistory } returns MutableStateFlow(false)
        every { settings.thinkingLevel } returns MutableStateFlow("medium")
        every { settings.thinkingBudgetEnabled } returns MutableStateFlow(false)
        every { settings.thinkingBudgetTokens } returns MutableStateFlow(4096)
        every { settings.openAiServiceTierEnabled } returns MutableStateFlow(false)
        every { settings.openAiServiceTier } returns MutableStateFlow("auto")
        every { settings.webSearchEnabled } returns MutableStateFlow(true)
        every { settings.phoneUse } returns MutableStateFlow(com.newoether.agora.phone.PhoneUseSettings())
        every { settings.shellEnabled } returns MutableStateFlow(true)
        every { settings.mcpToolsEnabled } returns MutableStateFlow(false)
        every { settings.hindsightMemory } returns MutableStateFlow(com.newoether.agora.data.HindsightMemorySettings())
        every { settings.askUserEnabled } returns MutableStateFlow(true)
        every { settings.askUserTimeoutMinutes } returns MutableStateFlow(5)
        every { settings.todoEnabled } returns MutableStateFlow(true)
        stubPlan()
        every { settings.subagentToolsEnabled } returns MutableStateFlow(true)
        every { settings.subagentDeleteEnabled } returns MutableStateFlow(false)
        every { settings.localLowContextModeEnabled } returns MutableStateFlow(false)
        every { settings.contextCompactModel } returns MutableStateFlow(null)
        every { settings.contextCompactPrompt } returns MutableStateFlow(COMPACT_PROMPT)
        every { settings.contextCompactEnabled } returns MutableStateFlow(true)
        every { settings.contextCompactThresholdPercent } returns MutableStateFlow(80)
        every { settings.contextCompactRetainCount } returns MutableStateFlow(8)
        every { settings.contextCompactPreserveSystemPrompt } returns
            MutableStateFlow(compactPreserveSystemPrompt)
        every { settings.openAiResponsesApiEnabled } returns MutableStateFlow(false)
        every { settings.anthropicCacheEnabled } returns MutableStateFlow(true)
        every { settings.anthropicCacheTtl } returns MutableStateFlow("1h")
        every { settings.customProviders } returns MutableStateFlow(emptyList())
        every { settings.titleGenerationEnabled } returns MutableStateFlow(true)
        every { settings.imageGenModel } returns MutableStateFlow(null)
        every { settings.imageTranscriptionModel } returns MutableStateFlow(null)
        every { settings.accessSkills } returns MutableStateFlow(true)
        every { settings.accessSkillsModify } returns MutableStateFlow(true)
        every { settings.accessSavedMemories } returns MutableStateFlow(true)
        every { settings.accessActiveMemory } returns MutableStateFlow(accessActiveMemory)
        every { settings.accessPastConversations } returns MutableStateFlow(true)
        every { settings.modelSearchMethod } returns MutableStateFlow("keyword")
        every { settings.ragThreshold } returns MutableStateFlow(0.5f)
        every { settings.searchMatchLimit } returns MutableStateFlow(10)
        every { settings.searchContextWindow } returns MutableStateFlow(8)
        every { settings.webSearchApiKeys } returns MutableStateFlow(emptyMap())
        every { settings.webSearchProvider } returns MutableStateFlow("duckduckgo")
        every { settings.webSearchNumResults } returns MutableStateFlow(5)
        every { settings.webSearchBaseUrl } returns MutableStateFlow("")
        every { settings.imageGenEnabled } returns MutableStateFlow(false)
        every { settings.imageGenSize } returns MutableStateFlow("1024x1024")
        every { settings.automationToolsEnabled } returns MutableStateFlow(true)
        every { settings.shellDevices } returns MutableStateFlow(emptyList())
        every { settings.sandboxEnabled } returns MutableStateFlow(true)
        every { settings.sandboxSharedStorageEnabled } returns MutableStateFlow(true)
        every { settings.imageTranscriptionEnabled } returns MutableStateFlow(false)
        every { settings.imageTranscriptionEnabledModels } returns MutableStateFlow(emptySet())
        every { settings.imageTranscriptionBatchSize } returns MutableStateFlow(3)
        every { settings.imageTranscriptionPrompt } returns MutableStateFlow("transcribe")
        every { settings.activeSystemPromptId } returns MutableStateFlow(PROMPT_ID)
        every { settings.systemPrompts } returns MutableStateFlow(listOf(prompt))
        coEvery { settings.awaitActiveKey(any()) } returns "key"
        coEvery { settings.awaitInitialLoad() } returns Unit
        every { appContext.getString(R.string.new_chat) } returns "New chat"
        every { settings.resolveActiveKey(any()) } returns "key"

        coEvery { providerRegistry.awaitInitialSync() } returns Unit
        every { providerRegistry.canonicalModelId(any()) } answers { firstArg() }
        every { providerRegistry.providerForModel(any()) } returns providerName
        every { providerRegistry.isConfigured(any(), any()) } returns true
        every { providerRegistry.generationSnapshot() } returns mapOf(providerName to provider)
        every { providerRegistry.getEffectiveBaseUrl(any()) } returns null

        every { ragManager.activeEmbeddingModel } returns MutableStateFlow(null)
        every { ragManager.resolveEmbeddingApiKey() } returns null
        coEvery { conversations.getConversation(any()) } returns null
        every { memoryManager.getActiveMemory() } returns "active memory"
        every { skillManager.catalog() } returns SKILL_CATALOG

        builder = GenerationRequestBuilder(
            settings = settings,
            convRepo = conversations,
            memoryManager = memoryManager,
            skillManager = skillManager,
            providerRegistry = providerRegistry,
            ragManager = ragManager,
            appContext = appContext,
            phoneReady = phoneReady,
        )
    }
}

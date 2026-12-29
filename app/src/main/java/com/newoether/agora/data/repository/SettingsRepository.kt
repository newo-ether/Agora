package com.newoether.agora.data.repository

import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.data.ApiKeyEntry
import com.newoether.agora.data.BuiltInPrompts
import com.newoether.agora.data.DEFAULT_COLOR_SCHEME
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_ENABLED
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_RETAIN_COUNT
import com.newoether.agora.data.DEFAULT_CONTEXT_COMPACT_THRESHOLD_PERCENT
import com.newoether.agora.data.DEFAULT_DYNAMIC_COLOR
import com.newoether.agora.data.DEFAULT_LOCAL_INFERENCE_THREADS
import com.newoether.agora.data.DEFAULT_LOCAL_KV_CACHE_TYPE
import com.newoether.agora.data.DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES
import com.newoether.agora.data.DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED
import com.newoether.agora.data.DEFAULT_SUBAGENT_MAX_TOTAL
import com.newoether.agora.data.DEFAULT_SUBAGENT_MAX_CONCURRENT
import com.newoether.agora.data.DEFAULT_SCHEME_STYLE
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.CustomEndpointResolution
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.CustomProviderIdentityMigration
import com.newoether.agora.data.CustomProviderNamePolicy
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.ProviderEditorDraft
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.data.McpServerConfig
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.ModelContextEdit
import com.newoether.agora.model.ModelId
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import com.newoether.agora.data.generationRetries
import com.newoether.agora.data.providerCertificates
import com.newoether.agora.data.resolvedWebSearchKeys
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Shared settings owner for ChatViewModel and Settings. Eager state flows support both
 * synchronous snapshots and Compose observation. Cold callers await initial publication.
 */
class SettingsRepository(
    internal val settingsManager: SettingsManager,
    internal val scope: CoroutineScope,
    private val touchConversationData: suspend (String) -> Unit = {},
) {
    internal val publication = SettingsFlowPublication(scope)
    private val modelPreferences = settingsManager.modelPreferenceStore

    private val conversationSettingsState = ConversationSettingsState()
    private val conversationSettingsWriteMutex = Mutex()

    /** Workers must await publication before consulting settings on a cold start. */
    suspend fun awaitInitialLoad() {
        publication.awaitInitialLoad()
    }

    // ── Read StateFlows (eagerly shared) ──────────────────────
    val selectedModel: StateFlow<String> = publication.hot(modelPreferences.selectedModel, Constants.EXAMPLE_MODEL_ID)
    val anthropicCacheEnabled: StateFlow<Boolean> = publication.hot(modelPreferences.anthropicCacheEnabled, true)
    val anthropicCacheTtl: StateFlow<String> = publication.hot(modelPreferences.anthropicCacheTtl, "1h")
    /** Ordered user Provider list (built-in and custom names); Local is not part of it. */
    val providerList: StateFlow<List<String>> =
        publication.hot(settingsManager.providerListStore.providerList, emptyList())
    fun addBuiltInProvider(name: String) = scope.launch { settingsManager.providerListStore.addBuiltIn(name) }
    fun removeBuiltInProvider(name: String) =
        scope.launch { settingsManager.providerListStore.removeBuiltIn(name) }
    fun reorderProviders(order: List<String>) = scope.launch { settingsManager.providerListStore.reorder(order) }
    suspend fun materializeProviderList() = settingsManager.providerListStore.materialize()
    /** Atomic Provider detail save. Custom live-map upkeep goes through ProviderRegistry.commitEditor. */
    internal suspend fun commitProviderEditor(originalName: String, draft: ProviderEditorDraft) =
        settingsManager.providerEditorStore.commit(originalName, draft)
    /** Atomic creation from the full Provider editor; registry upkeep goes through its createEditor. */
    internal suspend fun createProviderFromEditor(draft: ProviderEditorDraft) =
        settingsManager.providerEditorStore.create(draft)
    internal val providerCertificates = publication.hot(settingsManager.providerCertificates, emptyMap())
    val availableModels: StateFlow<Map<String, List<String>>> = publication.hot(modelPreferences.availableModels, emptyMap())
    val customModels: StateFlow<Set<String>> = publication.hot(modelPreferences.customModels, emptySet())
    val enabledModels: StateFlow<Set<String>> = publication.hot(modelPreferences.enabledModels, emptySet())
    val modelContextWindows = publication.hot(modelPreferences.modelContextWindows, emptyMap())
    val modelAliases: StateFlow<Map<String, String>> = publication.hot(modelPreferences.modelAliases, emptyMap())
    val modelProviderNames: StateFlow<Map<String, Boolean>> = publication.hot(modelPreferences.modelProviderNames, emptyMap())
    val apiKeys: StateFlow<List<ApiKeyEntry>> = publication.hot(modelPreferences.apiKeys, emptyList())
    val activeApiKeyIds: StateFlow<Map<String, String>> = publication.hot(modelPreferences.activeApiKeyIds, emptyMap())
    val systemPrompts: StateFlow<List<SystemPromptEntry>> = publication.hot(settingsManager.systemPromptStore.systemPrompts, emptyList())
    val activeSystemPromptId: StateFlow<String?> = publication.hot(settingsManager.systemPromptStore.activeSystemPromptId, null)
    val maxContextWindow: StateFlow<Int> =
        publication.hot(settingsManager.generation.maxContextWindow, ContextBudget.DEFAULT_TOKENS)
    val visualizeContextRollout: StateFlow<Boolean> = publication.hot(settingsManager.generation.visualizeContextRollout, false)
    val contextCompactEnabled: StateFlow<Boolean> = publication.hot(
        settingsManager.compaction.contextCompactEnabled,
        DEFAULT_CONTEXT_COMPACT_ENABLED,
    )
    val contextCompactModel: StateFlow<String?> = publication.hot(settingsManager.compaction.contextCompactModel, null)
    val contextCompactPrompt: StateFlow<String> = publication.hot(settingsManager.compaction.contextCompactPrompt, BuiltInPrompts.CONTEXT_COMPACT_SYSTEM)
    val contextCompactRetainCount: StateFlow<Int> = publication.hot(
        settingsManager.compaction.contextCompactRetainCount,
        DEFAULT_CONTEXT_COMPACT_RETAIN_COUNT,
    )
    val contextCompactPreserveSystemPrompt: StateFlow<Boolean> =
        publication.hot(settingsManager.compaction.contextCompactPreserveSystemPrompt, DEFAULT_CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT)
    val contextCompactThresholdPercent: StateFlow<Int> = publication.hot(
        settingsManager.compaction.contextCompactThresholdPercent,
        DEFAULT_CONTEXT_COMPACT_THRESHOLD_PERCENT,
    )
    val codeExecutionEnabled: StateFlow<Boolean> = publication.hot(settingsManager.generation.codeExecutionEnabled, false)
    val googleSearchEnabled: StateFlow<Boolean> = publication.hot(settingsManager.generation.googleSearchEnabled, false)
    val thinkingEnabled: StateFlow<Boolean> = publication.hot(settingsManager.generation.thinkingEnabled, true)
    val replayReasoningInHistory: StateFlow<Boolean> = publication.hot(settingsManager.generation.replayReasoningInHistory, false)
    val thinkingLevel: StateFlow<String> = publication.hot(settingsManager.generation.thinkingLevel, "medium")
    val thinkingBudgetEnabled: StateFlow<Boolean> = publication.hot(settingsManager.generation.thinkingBudgetEnabled, false)
    val thinkingBudgetTokens: StateFlow<Int> = publication.hot(settingsManager.generation.thinkingBudgetTokens, 4096)
    val openAiServiceTierEnabled: StateFlow<Boolean> = publication.hot(settingsManager.generation.openAiServiceTierEnabled, false)
    val openAiServiceTier: StateFlow<String> = publication.hot(settingsManager.generation.openAiServiceTier, OpenAiServiceTiers.AUTO)
    val openAiResponsesApiEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.generation.openAiResponsesApiEnabled, false)
    val providerBaseUrls: StateFlow<Map<String, String>> = publication.hot(modelPreferences.providerBaseUrls, emptyMap())
    val customEndpointResolutions: StateFlow<Map<String, CustomEndpointResolution>> =
        publication.hot(modelPreferences.customEndpointResolutions, emptyMap())
    val titleGenerationEnabled: StateFlow<Boolean> = publication.hot(settingsManager.titles.titleGenerationEnabled, true)
    val titleGenerationModel: StateFlow<String?> = publication.hot(settingsManager.titles.titleGenerationModel, null)
    val titleGenerationPrompt: StateFlow<String> = publication.hot(settingsManager.titles.titleGenerationPrompt, BuiltInPrompts.TITLE_GENERATION_SYSTEM)
    val titleGenerationNotificationsEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.titles.titleGenerationNotificationsEnabled, false)
    val imageTranscriptionEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.images.imageTranscriptionEnabled, false)
    val imageTranscriptionEnabledModels: StateFlow<Set<String>> = publication.hot(settingsManager.images.imageTranscriptionEnabledModels, emptySet())
    val imageTranscriptionModel: StateFlow<String?> = publication.hot(settingsManager.images.imageTranscriptionModel, null)
    val imageTranscriptionBatchSize: StateFlow<Int> = publication.hot(settingsManager.images.imageTranscriptionBatchSize, 3)
    val imageTranscriptionPrompt: StateFlow<String> = publication.hot(settingsManager.images.imageTranscriptionPrompt, BuiltInPrompts.IMAGE_TRANSCRIPTION_USER)
    val accessPastConversations: StateFlow<Boolean> = publication.hot(settingsManager.tools.accessPastConversations, true)
    val accessSavedMemories: StateFlow<Boolean> = publication.hot(settingsManager.tools.accessSavedMemories, true)
    val accessActiveMemory: StateFlow<Boolean> = publication.hot(settingsManager.tools.accessActiveMemory, true)
    val accessSkills: StateFlow<Boolean> = publication.hot(settingsManager.tools.accessSkills, false)
    val accessSkillsModify: StateFlow<Boolean> = publication.hot(settingsManager.tools.accessSkillsModify, false)
    val ragSearchEnabled: StateFlow<Boolean> = publication.hot(settingsManager.search.ragSearchEnabled, false)
    val autoCacheEnabled: StateFlow<Boolean> = publication.hot(settingsManager.application.autoCacheEnabled, true)
    val showUncachedNotification: StateFlow<Boolean> = publication.hot(settingsManager.application.showUncachedNotification, true)
    val autoUpdateCheck: StateFlow<Boolean> = publication.hot(settingsManager.application.autoUpdateCheck, true)
    val lastUpdateCheckTime: StateFlow<Long> = publication.hot(settingsManager.application.lastUpdateCheckTime, 0L)
    val modelSearchMethod: StateFlow<String> = publication.hot(settingsManager.search.modelSearchMethod, "keyword")
    val attachmentModes = publication.hot(settingsManager.attachmentStore.modes, com.newoether.agora.data.AttachmentModes())
    val manualSearchMethod: StateFlow<String> = publication.hot(settingsManager.search.manualSearchMethod, "keyword")
    val embeddingModels: StateFlow<List<EmbeddingModelConfig>> = publication.hot(settingsManager.search.embeddingModels, emptyList())
    val activeEmbeddingModelId: StateFlow<String> = publication.hot(settingsManager.search.activeEmbeddingModelId, "")
    val appLanguage: StateFlow<String> = publication.hot(settingsManager.application.appLanguage, "system")
    val webSearchEnabled: StateFlow<Boolean> = publication.hot(settingsManager.webSearch.webSearchEnabled, false)
    val webSearchProvider: StateFlow<String> = publication.hot(settingsManager.webSearch.webSearchProvider, "exa")
    val webSearchApiKeys: StateFlow<Map<String, String>> = publication.hot(settingsManager.resolvedWebSearchKeys, emptyMap())
    val webSearchNumResults: StateFlow<Int> = publication.hot(settingsManager.webSearch.webSearchNumResults, 5)
    val webSearchBaseUrl: StateFlow<String> = publication.hot(settingsManager.webSearch.webSearchBaseUrl, "")
    val imageQuality = publication.hot(settingsManager.imageQuality.settings, com.newoether.agora.data.ImageQualitySettings())
    fun updateImageQuality(mode: String? = null, customMaxLongEdge: Int? = null, customJpegQuality: Int? = null) = scope.launch {
        settingsManager.imageQuality.update(mode, customMaxLongEdge, customJpegQuality)
    }
    val imageGenEnabled: StateFlow<Boolean> = publication.hot(settingsManager.images.imageGenEnabled, false)
    val imageGenModel: StateFlow<String?> = publication.hot(settingsManager.images.imageGenModel, null)
    val imageGenSize: StateFlow<String> = publication.hot(settingsManager.images.imageGenSize, "1024x1024")
    val showDocumentationFab: StateFlow<Boolean> = publication.hot(settingsManager.application.showDocumentationFab, true)
    val developerOptionsEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.application.developerOptionsEnabled, false)
    val debugModelEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.application.debugModelEnabled, false)
    val voicePhaseLabelEnabled: StateFlow<Boolean> = publication.hot(settingsManager.application.voicePhaseLabelEnabled, false)
    val shellEnabled: StateFlow<Boolean> = publication.hot(settingsManager.tools.shellEnabled, false)
    val automationToolsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.automation.automationToolsEnabled, false)
    val exactExecutionEnabled: StateFlow<Boolean> = publication.hot(settingsManager.automation.exactExecutionEnabled, false)
    val automationWakeLockEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.automation.automationWakeLockEnabled, false)
    val proxyEnabled: StateFlow<Boolean> = publication.hot(settingsManager.proxy.proxyEnabled, false)
    val proxyType: StateFlow<String> = publication.hot(settingsManager.proxy.proxyType, "http")
    val proxyHost: StateFlow<String> = publication.hot(settingsManager.proxy.proxyHost, com.newoether.agora.data.ProxyPreferences.DEFAULT_PROXY_HOST)
    val proxyPort: StateFlow<String> = publication.hot(settingsManager.proxy.proxyPort, com.newoether.agora.data.ProxyPreferences.DEFAULT_PROXY_PORT)
    val proxyUsername: StateFlow<String> = publication.hot(settingsManager.proxy.proxyUsername, "")
    val proxyPassword: StateFlow<String> = publication.hot(settingsManager.proxy.proxyPassword, "")
    val proxyBypass: StateFlow<String> = publication.hot(settingsManager.proxy.proxyBypass, com.newoether.agora.data.ProxyPreferences.DEFAULT_PROXY_BYPASS)
    val shellConfirmEnabled: StateFlow<Boolean> = publication.hot(settingsManager.tools.shellConfirmEnabled, true)
    val askUserEnabled: StateFlow<Boolean> = publication.hot(settingsManager.tools.askUserEnabled, true)
    val askUserTimeoutMinutes: StateFlow<Int> = publication.hot(settingsManager.tools.askUserTimeoutMinutes, com.newoether.agora.data.DEFAULT_ASK_USER_TIMEOUT_MINUTES)
    val plan = PlanSettings(settingsManager.plan, publication, scope)
    val todoEnabled: StateFlow<Boolean> = publication.hot(settingsManager.tools.todoEnabled, true)
    val subagentToolsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.automation.subagentToolsEnabled, false)
    val subagentDeleteEnabled: StateFlow<Boolean> = publication.hot(settingsManager.automation.subagentDeleteEnabled, false)
    val subagentMaxTotal: StateFlow<Int> = publication.hot(settingsManager.automation.subagentMaxTotal, DEFAULT_SUBAGENT_MAX_TOTAL)
    val subagentMaxConcurrent: StateFlow<Int> = publication.hot(settingsManager.automation.subagentMaxConcurrent, DEFAULT_SUBAGENT_MAX_CONCURRENT)
    suspend fun getSubagentMaxTotal(): Int = settingsManager.automation.subagentMaxTotal.first()
    suspend fun getSubagentMaxConcurrent(): Int = settingsManager.automation.subagentMaxConcurrent.first()
    val subagentCapsuleDisplayMode: StateFlow<String> = publication.hot(settingsManager.appearance.subagentCapsuleDisplayMode, com.newoether.agora.data.SubagentCapsuleDisplayModes.DEFAULT)
    val subagentEnabledModels: StateFlow<Set<String>?> = publication.hot(modelPreferences.subagentEnabledModels, null)
    val subagentRecommendedModel: StateFlow<String?> = publication.hot(modelPreferences.subagentRecommendedModel, null)
    fun addSubagentModels(models: Set<String>) = scope.launch { modelPreferences.addSubagentModels(models) }
    fun removeSubagentModel(model: String) = scope.launch { modelPreferences.removeSubagentModel(model) }
    fun setSubagentRecommendedModel(model: String?) = scope.launch { modelPreferences.saveSubagentRecommendedModel(model) }
    suspend fun getSubagentModelIds(): Set<String> = modelPreferences.subagentModelIds.first()
    val shellDevices: StateFlow<List<ShellDeviceConfig>> = publication.hot(settingsManager.shellDeviceStore.shellDevices, emptyList())
    val mcpToolsEnabled: StateFlow<Boolean> = mcpToolsEnabledFlow()
    val mcpServers: StateFlow<List<McpServerConfig>> = publication.hot(settingsManager.mcp.mcpServers, emptyList())
    val sandboxEnabled: StateFlow<Boolean> = publication.hot(settingsManager.tools.sandboxEnabled, false)
    val sandboxSharedStorageEnabled: StateFlow<Boolean> =
        sharedStorageFlow()
    val sandboxMirror = sandboxMirrorFlow()
    val generationRetries = publication.hot(settingsManager.generationRetries, com.newoether.agora.api.GenerationRetries())
    val defaultTemperature: StateFlow<Float?> = publication.hot(settingsManager.generation.defaultTemperature, null)
    val defaultMaxTokens: StateFlow<Int?> = publication.hot(settingsManager.generation.defaultMaxTokens, null)
    val defaultTopP: StateFlow<Float?> = publication.hot(settingsManager.generation.defaultTopP, null)
    val defaultFrequencyPenalty: StateFlow<Float?> = publication.hot(settingsManager.generation.defaultFrequencyPenalty, null)
    val defaultPresencePenalty: StateFlow<Float?> = publication.hot(settingsManager.generation.defaultPresencePenalty, null)
    val conversationSettings: StateFlow<Map<String, ConversationSettings>> = publication.conversationSettings(settingsManager, conversationSettingsState)
    val themeMode: StateFlow<String> = publication.hot(settingsManager.appearance.themeMode, "FOLLOW_DEVICE")
    val amoledEnabled: StateFlow<Boolean> = publication.hot(settingsManager.appearance.amoledEnabled, false)
    val colorScheme: StateFlow<String> = publication.hot(settingsManager.appearance.colorScheme, DEFAULT_COLOR_SCHEME)
    val dynamicColor: StateFlow<Boolean> = publication.hot(settingsManager.appearance.dynamicColor, DEFAULT_DYNAMIC_COLOR)
    val blurEffectsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.appearance.blurEffectsEnabled, true)
    val reduceMotion: StateFlow<Boolean> = publication.hot(settingsManager.appearance.reduceMotion, false)
    val stickToBottom: StateFlow<Boolean> = publication.hot(settingsManager.appearance.stickToBottom, true)
    val messageNavigation: StateFlow<Boolean> = publication.hot(settingsManager.appearance.messageNavigation, false)
    val parseInlineDollarMath: StateFlow<Boolean> = publication.hot(settingsManager.appearance.parseInlineDollarMath, false)
    val autoWrapCodeBlocks: StateFlow<Boolean> = publication.hot(settingsManager.appearance.autoWrapCodeBlocks, true)
    val fontScales = FontScaleSettings(settingsManager, scope, publication)
    val codeBlockFontSizeSp: StateFlow<Int> = codeBlockFontSizeSpFlow()
    val sidebarWidthDp: StateFlow<Int> = sidebarWidthDpFlow()
    internal val notifications = NotificationSettings(settingsManager, scope, publication)
    val hapticsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.appearance.hapticsEnabled, true)
    val detailedTokenUsage: StateFlow<Boolean> = publication.hot(settingsManager.appearance.detailedTokenUsage, false)
    val toolCallDisplayMode: StateFlow<String> = publication.hot(settingsManager.appearance.toolCallDisplayMode, ToolCallDisplayModes.DEFAULT)
    val thinkingSegmentDisplayMode: StateFlow<String> = publication.hot(
        settingsManager.appearance.thinkingSegmentDisplayMode,
        ThinkingSegmentDisplayModes.DEFAULT,
    )
    val autoExpandActiveGroup: StateFlow<Boolean> =
        publication.hot(settingsManager.appearance.autoExpandActiveGroup, true)
    val schemeStyle: StateFlow<String> = publication.hot(settingsManager.appearance.schemeStyle, DEFAULT_SCHEME_STYLE)
    val fontPreference: StateFlow<String> = publication.hot(settingsManager.appearance.fontPreference, "app_default")
    val customFontPath: StateFlow<String> = publication.hot(settingsManager.appearance.customFontPath, "")
    val customFontName: StateFlow<String> = publication.hot(settingsManager.appearance.customFontName, "")
    val searchContextWindow: StateFlow<Int> = publication.hot(settingsManager.search.searchContextWindow, 8)
    val searchMatchLimit: StateFlow<Int> = publication.hot(settingsManager.search.searchMatchLimit, 10)
    val ragThreshold: StateFlow<Float> = publication.hot(settingsManager.search.ragThreshold, 0.5f)
    val localChatModels: StateFlow<List<LocalChatModelConfig>> = publication.hot(modelPreferences.localChatModels, emptyList())
    val localModelIdleRetentionMinutes: StateFlow<Int> = publication.hot(modelPreferences.localModelIdleRetentionMinutes, DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES)
    val localLowContextModeEnabled: StateFlow<Boolean> = publication.hot(modelPreferences.localLowContextModeEnabled, DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED)
    val localInferenceThreads: StateFlow<Int> = publication.hot(settingsManager.localInferenceStore.inferenceThreads, DEFAULT_LOCAL_INFERENCE_THREADS)
    val localKvCacheType: StateFlow<String> = publication.hot(settingsManager.localInferenceStore.kvCacheType, DEFAULT_LOCAL_KV_CACHE_TYPE)
    val localToolIncapableModels: StateFlow<Set<String>> = publication.hot(modelPreferences.localToolIncapableModels, emptySet())

    /** Called by the local provider when a template silently drops offered tools. */
    fun markLocalToolIncapableTemplate(modelId: String) =
        scope.launch { modelPreferences.markLocalToolIncapable(modelId) }
    val customProviders: StateFlow<List<CustomProviderConfig>> = publication.hot(modelPreferences.customProviders, emptyList())
    val lastModelsFetchFingerprint: StateFlow<String> = publication.hot(modelPreferences.lastModelsFetchFingerprint, "")
    // ── Auto Backup ───────────────────────────────────────────
    private val backup = settingsManager.backupPreferenceStore
    val autoBackupEnabled = publication.hot(backup.autoBackupEnabled, true)
    val autoBackupPeriodHours = publication.hot(backup.autoBackupPeriodHours, SettingsBackupPreferenceStore.DEFAULT_PERIOD_HOURS)
    val autoBackupCategories = publication.hot(backup.autoBackupCategories, SettingsBackupPreferenceStore.DEFAULT_CATEGORIES)
    val autoBackupDirectory = publication.hot(backup.autoBackupDirectory, SettingsBackupPreferenceStore.DEFAULT_DIRECTORY)
    val autoDeleteEnabled = publication.hot(backup.autoDeleteEnabled, true)
    val autoBackupMaxCount = publication.hot(backup.autoBackupMaxCount, SettingsBackupPreferenceStore.DEFAULT_MAX_COUNT)

    // ── Write (fire-and-forget; read current state from own StateFlows) ──
    //
    // These setters launch on [scope] and read "current" list/map state from this
    // repository's own `.value`, so callers no longer pass it in. Absorbed from the
    // former `SettingsDelegate`; logic is byte-for-byte equivalent.

    // Model selection
    fun setSelectedModel(model: String) {
        scope.launch { modelPreferences.saveSelectedModel(model) }
    }

    fun setEnabledModels(models: Set<String>) {
        scope.launch {
            modelPreferences.saveEnabledModels(models)
            if (!models.contains(selectedModel.value)) {
                modelPreferences.saveSelectedModel(models.firstOrNull() ?: "")
            }
        }
    }

    suspend fun replaceCustomModel(
        oldModelId: String,
        newModelId: String?,
        alias: String,
        showProviderName: Boolean? = null,
        contextEdit: ModelContextEdit? = null,
    ) = modelPreferences.replaceCustomModel(
        oldModelId, newModelId, alias, showProviderName, contextEdit,
    )

    // API keys. Provider detail pages save keys through ProviderEditorStore.
    /**
     * Store exactly one key for [provider]: update the existing entry in place if there
     * is one, otherwise add it — and drop any extra entries for the same provider.
     * Idempotent, so onboarding never accumulates duplicates.
     */
    fun upsertApiKey(name: String, key: String, provider: String) {
        scope.launch {
            val current = apiKeys.value
            val existing = current.firstOrNull { it.provider == provider }
            val entry = existing?.copy(name = name, key = key) ?: ApiKeyEntry(name = name, key = key, provider = provider)
            modelPreferences.saveApiKeys(current.filter { it.provider != provider } + entry)
            modelPreferences.setActiveApiKeyId(provider, entry.id)
        }
    }

    // System prompts
    fun addSystemPrompt(
        title: String,
        systemItems: List<PromptTemplateItem>,
        userItems: List<PromptTemplateItem>,
        assistantItems: List<PromptTemplateItem>,
    ) {
        scope.launch {
            addSystemPromptAndAwait(title, systemItems, userItems, assistantItems)
        }
    }

    suspend fun addSystemPromptAndAwait(
        title: String,
        systemItems: List<PromptTemplateItem>,
        userItems: List<PromptTemplateItem>,
        assistantItems: List<PromptTemplateItem>,
        id: String? = null,
    ): String {
        val entry = SystemPromptEntry(
            id = id ?: java.util.UUID.randomUUID().toString(),
            title = title,
            systemItems = systemItems,
            userItems = PredefinedVariables.normalizeMessageTemplate(userItems),
            assistantItems = PredefinedVariables.normalizeMessageTemplate(assistantItems),
        )
        settingsManager.systemPromptStore.update { current ->
            require(current.none { it.id == entry.id }) { "System prompt already exists" }
            current + entry
        }
        systemPrompts.first { prompts -> prompts.any { it.id == entry.id } }
        return entry.id
    }

    fun deleteSystemPrompt(id: String) {
        scope.launch {
            settingsManager.systemPromptStore.update { current -> current.filter { it.id != id } }
        }
    }

    fun updateSystemPrompt(
        id: String,
        title: String,
        systemItems: List<PromptTemplateItem>,
        userItems: List<PromptTemplateItem>,
        assistantItems: List<PromptTemplateItem>,
    ) {
        scope.launch {
            settingsManager.systemPromptStore.update { current ->
                current.map { entry ->
                if (entry.id == id) {
                    entry.copy(
                        title = title,
                        content = "",
                        systemItems = systemItems,
                        userItems = PredefinedVariables.normalizeMessageTemplate(userItems),
                        assistantItems = PredefinedVariables.normalizeMessageTemplate(assistantItems),
                        userPrependItems = emptyList(),
                        userPostpendItems = emptyList(),
                    )
                } else {
                    entry
                }
                }
            }
        }
    }

    fun setActiveSystemPrompt(id: String) {
        scope.launch { settingsManager.systemPromptStore.setActive(id) }
    }

    // Custom provider CRUD. ProviderRegistry owns live instance construction.
    fun addCustomProvider(config: CustomProviderConfig, baseUrl: String) {
        if (
            CustomProviderNamePolicy.hasConflict(
                name = config.name,
                existingNames = customProviders.value.map { it.name },
            )
        ) return
        scope.launch {
            settingsManager.modelPreferenceStore.saveCustomEndpointResolution(config.name, null)
            modelPreferences.saveProviderBaseUrl(config.name, baseUrl)
            modelPreferences.saveCustomProviders(customProviders.value + config)
        }
    }

    fun renameCustomProvider(oldName: String, newName: String) {
        if (!CustomProviderNamePolicy.isAllowed(oldName)) return
        if (
            CustomProviderNamePolicy.hasConflict(
                name = newName,
                existingNames = customProviders.value.map { it.name },
                currentName = oldName,
            )
        ) return
        // A malformed/legacy custom provider may have no explicit URL entry. Renaming is still a
        // name-only operation and must not silently no-op after the dialog closes; preserve the
        // missing value as missing while remapping every other provider-keyed reference.
        val url = providerBaseUrls.value[oldName].orEmpty()
        scope.launch {
            val updated = customProviders.value.toMutableList()
            val idx = updated.indexOfFirst { it.name == oldName }
            if (idx >= 0) {
                updated[idx] = updated[idx].copy(name = newName)
                modelPreferences.saveCustomProviders(updated)
                modelPreferences.renameCustomEndpointResolution(oldName, newName)
                modelPreferences.saveProviderBaseUrl(oldName, "")
                modelPreferences.saveProviderBaseUrl(newName, url)
                // The catalog lives behind the Provider key, so it is moved inside the store from the
                // persisted map. Reading a StateFlow snapshot here could wipe the models whenever
                // that snapshot had not observed the current catalog yet.
                modelPreferences.renameProviderModelReferences(oldName, newName)
                modelPreferences.renameApiKeyProvider(oldName, newName)
                settingsManager.providerListStore.renameCustom(oldName, newName)
            }
        }
    }

    fun setCustomProviderResponsesApiEnabled(name: String, enabled: Boolean) {
        if (!CustomProviderNamePolicy.isAllowed(name)) return
        scope.launch {
            modelPreferences.saveCustomProviders(customProviders.value.map { config ->
                if (config.name == name) config.copy(responsesApiEnabled = enabled) else config
            })
        }
    }

    fun updateCustomProviderProtocol(name: String, protocol: CustomEndpointProtocol) {
        if (!CustomProviderNamePolicy.isAllowed(name)) return
        scope.launch {
            val updated = customProviders.value.map { config ->
                if (config.name == name) config.copy(protocol = protocol) else config
            }
            settingsManager.modelPreferenceStore.saveCustomEndpointResolution(name, null)
            modelPreferences.saveCustomProviders(updated)
        }
    }

    fun deleteCustomProvider(name: String) {
        if (!CustomProviderNamePolicy.isAllowed(name)) return
        val providerId = customProviders.value.firstOrNull { it.name == name }
            ?.providerId
            ?: return
        scope.launch {
            modelPreferences.saveCustomProviders(customProviders.value.filter { it.name != name })
            settingsManager.modelPreferenceStore.saveCustomEndpointResolution(name, null)
            modelPreferences.saveAvailableModels(name, emptyList())
            modelPreferences.saveCustomModels(
                customModels.value.filterTo(linkedSetOf()) {
                    ModelId.parse(it).providerName != providerId
                }
            )
            modelPreferences.saveEnabledModels(
                enabledModels.value.filter { !it.startsWith("$providerId:") }.toSet(),
            )
            modelPreferences.removeModelAliasesForProvider(providerId)
            modelPreferences.saveProviderBaseUrl(name, "")
            modelPreferences.saveApiKeys(apiKeys.value.filter { it.provider != name })
            modelPreferences.setActiveApiKeyId(name, null)
        }
    }

    // Image transcription
    fun addImageTranscriptionModels(models: Set<String>) = scope.launch { settingsManager.images.saveImageTranscriptionEnabledModels(imageTranscriptionEnabledModels.value + models) }
    fun removeImageTranscriptionModel(model: String) = scope.launch { settingsManager.images.saveImageTranscriptionEnabledModels(imageTranscriptionEnabledModels.value - model) }

    // Shell devices
    fun setShellDeviceEnabled(deviceId: String, enabled: Boolean, onResult: (Boolean) -> Unit) =
        persistShellDeviceEnabled(deviceId, enabled, onResult)
    fun removeShellDevice(deviceId: String) = scope.launch { settingsManager.shellDeviceStore.remove(deviceId) }
    fun removeMcpServer(serverId: String) =
        scope.launch { settingsManager.mcp.saveMcpServers(mcpServers.value.filter { it.id != serverId }) }

    fun setConversationSettings(convId: String, settings: ConversationSettings?) {
        persistConversationSettings(conversationSettingsState.set(convId, settings))
    }

    suspend fun setConversationSettingsAndAwait(
        convId: String,
        settings: ConversationSettings?,
    ) {
        persistConversationSettingsWrite(conversationSettingsState.set(convId, settings))
    }

    suspend fun applyConversationSettingsImportAndAwait(
        imported: Map<String, ConversationSettings>,
        replace: Boolean,
    ) {
        conversationSettingsWriteMutex.withLock {
            val updated = conversationSettingsState.applyImport(imported, replace)
            try {
                settingsManager.saveConversationSettingsMap(updated)
                conversationSettingsState.acceptPersisted(updated)
            } catch (cancelled: CancellationException) {
                val persisted = withContext(NonCancellable) {
                    runCatching { settingsManager.conversationSettings.first() }.getOrNull()
                }
                persisted?.let(conversationSettingsState::acceptPersisted)
                throw cancelled
            } catch (error: Exception) {
                runCatching { settingsManager.conversationSettings.first() }
                    .getOrNull()
                    ?.let(conversationSettingsState::acceptPersisted)
                throw error
            }
        }
    }
    fun updateConversationSettings(
        convId: String,
        update: (ConversationSettings) -> ConversationSettings,
    ) {
        persistConversationSettings(conversationSettingsState.update(convId, update))
    }

    private fun persistConversationSettings(write: ConversationSettingsWrite) {
        scope.launch {
            try {
                persistConversationSettingsWrite(write)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The optimistic state is reconciled by persistConversationSettingsWrite.
            }
        }
    }

    private suspend fun persistConversationSettingsWrite(write: ConversationSettingsWrite) {
        conversationSettingsWriteMutex.withLock {
            if (!conversationSettingsState.isLatest(write)) return@withLock
            try {
                val persisted = settingsManager.saveConversationSettings(
                    conversationId = write.conversationId,
                    settings = write.settings,
                )
                touchConversationData(write.conversationId)
                conversationSettingsState.complete(write, persisted)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val persisted = runCatching {
                    settingsManager.conversationSettings.first()
                }.getOrNull()
                conversationSettingsState.fail(write, persisted)
                throw error
            }
        }
    }

    // ── Simple setting toggles ────────────────────────────────
    fun setMaxContextWindow(window: Int) = scope.launch { settingsManager.generation.saveMaxContextWindow(window) }
    fun setVisualizeContextRollout(enabled: Boolean) = scope.launch { settingsManager.generation.saveVisualizeContextRollout(enabled) }
    fun setProviderBaseUrl(provider: String, url: String) = scope.launch {
        settingsManager.modelPreferenceStore.saveCustomEndpointResolution(provider, null)
        modelPreferences.saveProviderBaseUrl(provider, url)
    }
    fun setTitleGenerationEnabled(enabled: Boolean) = scope.launch { settingsManager.titles.saveTitleGenerationEnabled(enabled) }
    fun setTitleGenerationNotificationsEnabled(enabled: Boolean) = scope.launch { settingsManager.titles.saveTitleGenerationNotificationsEnabled(enabled) }
    fun setContextCompactEnabled(enabled: Boolean) = scope.launch { settingsManager.compaction.saveContextCompactEnabled(enabled) }
    fun setContextCompactModel(model: String?) = scope.launch { settingsManager.compaction.saveContextCompactModel(model) }
    fun setContextCompactPrompt(prompt: String) = scope.launch { settingsManager.compaction.saveContextCompactPrompt(prompt) }
    fun setContextCompactRetainCount(count: Int) = scope.launch { settingsManager.compaction.saveContextCompactRetainCount(count) }
    fun setContextCompactPreserveSystemPrompt(enabled: Boolean) =
        scope.launch { settingsManager.compaction.saveContextCompactPreserveSystemPrompt(enabled) }
    fun setContextCompactThresholdPercent(percent: Int) = scope.launch {
        settingsManager.compaction.saveContextCompactThresholdPercent(percent)
    }

    fun setTitleGenerationModel(model: String?) = scope.launch { settingsManager.titles.saveTitleGenerationModel(model) }
    fun setTitleGenerationPrompt(prompt: String) = scope.launch { settingsManager.titles.saveTitleGenerationPrompt(prompt) }
    fun setImageTranscriptionEnabled(enabled: Boolean) =
        scope.launch { settingsManager.images.saveImageTranscriptionEnabled(enabled) }
    fun setImageTranscriptionModel(model: String?) = scope.launch { settingsManager.images.saveImageTranscriptionModel(model) }
    fun setImageTranscriptionBatchSize(size: Int) = scope.launch { settingsManager.images.saveImageTranscriptionBatchSize(size) }
    fun setImageTranscriptionPrompt(prompt: String) = scope.launch { settingsManager.images.saveImageTranscriptionPrompt(prompt) }
    fun setAccessPastConversations(enabled: Boolean) = scope.launch { settingsManager.tools.saveAccessPastConversations(enabled) }
    fun setAccessSavedMemories(enabled: Boolean) = scope.launch { settingsManager.tools.saveAccessSavedMemories(enabled) }
    fun setAccessActiveMemory(enabled: Boolean) = scope.launch { settingsManager.tools.saveAccessActiveMemory(enabled) }
    fun setAccessSkills(enabled: Boolean) = scope.launch { settingsManager.tools.saveAccessSkills(enabled) }
    fun setAccessSkillsModify(enabled: Boolean) = scope.launch { settingsManager.tools.saveAccessSkillsModify(enabled) }
    fun setRagSearchEnabled(enabled: Boolean) = scope.launch { settingsManager.search.saveRagSearchEnabled(enabled) }
    fun setAutoCacheEnabled(enabled: Boolean) = scope.launch { settingsManager.application.saveAutoCacheEnabled(enabled) }
    fun setShowUncachedNotification(enabled: Boolean) = scope.launch { settingsManager.application.saveShowUncachedNotification(enabled) }
    fun setAutoUpdateCheck(enabled: Boolean) = scope.launch { settingsManager.application.saveAutoUpdateCheck(enabled) }
    fun setLastUpdateCheckTime(time: Long) = scope.launch { settingsManager.application.saveLastUpdateCheckTime(time) }
    fun setModelSearchMethod(method: String) = scope.launch { settingsManager.search.saveModelSearchMethod(method) }
    fun setAttachmentMode(type: String, link: Boolean) = scope.launch { settingsManager.attachmentStore.save(type, link) }
    fun setManualSearchMethod(method: String) = scope.launch { settingsManager.search.saveManualSearchMethod(method) }

    /**
     * Drops a stored semantic selection once no embedding model is configured. Every reader
     * settles the same way, so the two writes below are never observed as a usable semantic
     * selection while no embedding model exists.
     */
    suspend fun settleSearchMethodsWithoutEmbeddingModel() {
        if (modelSearchMethod.value == Constants.SEARCH_METHOD_RAG) {
            settingsManager.search.saveModelSearchMethod(Constants.SEARCH_METHOD_KEYWORD)
        }
        if (manualSearchMethod.value == Constants.SEARCH_METHOD_RAG) {
            settingsManager.search.saveManualSearchMethod(Constants.SEARCH_METHOD_KEYWORD)
        }
    }
    fun setAppLanguage(language: String) = scope.launch { settingsManager.application.saveAppLanguage(language) }.also { settingsManager.application.mirrorAppLanguage(language) }
    fun setWebSearchEnabled(enabled: Boolean) = scope.launch { settingsManager.webSearch.saveWebSearchEnabled(enabled) }
    fun setWebSearchProvider(provider: String) = scope.launch { settingsManager.webSearch.saveWebSearchProvider(provider) }
    fun setWebSearchApiKey(provider: String, apiKey: String) = scope.launch { settingsManager.webSearch.saveWebSearchApiKey(provider, apiKey) }
    fun setWebSearchNumResults(n: Int) = scope.launch { settingsManager.webSearch.saveWebSearchNumResults(n) }
    fun setWebSearchBaseUrl(url: String) = scope.launch { settingsManager.webSearch.saveWebSearchBaseUrl(url) }
    fun setImageGenEnabled(enabled: Boolean) = scope.launch { settingsManager.images.saveImageGenEnabled(enabled) }
    fun setImageGenModel(model: String?) = scope.launch { settingsManager.images.saveImageGenModel(model) }
    fun setImageGenSize(size: String) = scope.launch { settingsManager.images.saveImageGenSize(size) }
    fun setShowDocumentationFab(enabled: Boolean) = scope.launch { settingsManager.application.saveShowDocumentationFab(enabled) }
    fun setDeveloperOptionsEnabled(enabled: Boolean) =
        scope.launch { settingsManager.application.saveDeveloperOptionsEnabled(enabled) }
    fun setDebugModelEnabled(enabled: Boolean) =
        scope.launch { settingsManager.application.saveDebugModelEnabled(enabled) }
    fun setVoicePhaseLabelEnabled(enabled: Boolean) = scope.launch { settingsManager.application.saveVoicePhaseLabelEnabled(enabled) }
    fun setShellEnabled(enabled: Boolean) = scope.launch { settingsManager.tools.saveShellEnabled(enabled) }
    fun setAutomationToolsEnabled(enabled: Boolean) = scope.launch { settingsManager.automation.saveAutomationToolsEnabled(enabled) }
    fun setExactExecutionEnabled(enabled: Boolean) = scope.launch { settingsManager.automation.saveExactExecutionEnabled(enabled) }
    fun setAutomationWakeLockEnabled(enabled: Boolean) =
        scope.launch { settingsManager.automation.saveAutomationWakeLockEnabled(enabled) }
    fun setProxyEnabled(enabled: Boolean) = scope.launch { settingsManager.proxy.saveProxyEnabled(enabled) }
    fun setProxyType(type: String) = scope.launch { settingsManager.proxy.saveProxyType(type) }
    fun setProxyHost(host: String) = scope.launch { settingsManager.proxy.saveProxyHost(host) }
    fun setProxyPort(port: String) = scope.launch { settingsManager.proxy.saveProxyPort(port) }
    fun setProxyUsername(user: String) = scope.launch { settingsManager.proxy.saveProxyUsername(user) }
    fun setProxyPassword(pass: String) = scope.launch { settingsManager.proxy.saveProxyPassword(pass) }
    fun setProxyBypass(bypass: String) = scope.launch { settingsManager.proxy.saveProxyBypass(bypass) }
    fun setSandboxEnabled(enabled: Boolean) = scope.launch { settingsManager.tools.saveSandboxEnabled(enabled) }
    fun setSandboxSharedStorageEnabled(enabled: Boolean) = saveSharedStorageSetting(enabled)
    fun setThinkingEnabled(enabled: Boolean) = scope.launch { settingsManager.generation.saveThinkingEnabled(enabled) }
    fun setReplayReasoningInHistory(enabled: Boolean) =
        scope.launch { settingsManager.generation.saveReplayReasoningInHistory(enabled) }
    fun setThinkingLevel(level: String) = scope.launch { settingsManager.generation.saveThinkingLevel(level) }
    fun setThinkingBudgetEnabled(enabled: Boolean) = scope.launch { settingsManager.generation.saveThinkingBudgetEnabled(enabled) }
    fun setThinkingBudgetTokens(tokens: Int) = scope.launch { settingsManager.generation.saveThinkingBudgetTokens(tokens) }
    fun setOpenAiServiceTierEnabled(enabled: Boolean) = scope.launch { settingsManager.generation.saveOpenAiServiceTierEnabled(enabled) }
    fun setOpenAiServiceTier(tier: String) =
        scope.launch { settingsManager.generation.saveOpenAiServiceTier(tier) }
    fun setOpenAiResponsesApiEnabled(enabled: Boolean) =
        scope.launch { settingsManager.generation.saveOpenAiResponsesApiEnabled(enabled) }
    fun setDefaultTemperature(v: Float?) = scope.launch { settingsManager.generation.saveDefaultTemperature(v) }
    fun setDefaultMaxTokens(v: Int?) = scope.launch { settingsManager.generation.saveDefaultMaxTokens(v) }
    fun setDefaultTopP(v: Float?) = scope.launch { settingsManager.generation.saveDefaultTopP(v) }
    fun setDefaultFrequencyPenalty(v: Float?) = scope.launch { settingsManager.generation.saveDefaultFrequencyPenalty(v) }
    fun setDefaultPresencePenalty(v: Float?) = scope.launch { settingsManager.generation.saveDefaultPresencePenalty(v) }
    fun setThemeMode(mode: String) = scope.launch { settingsManager.appearance.saveThemeMode(mode) }
    fun setAmoledEnabled(enabled: Boolean) = scope.launch { settingsManager.appearance.saveAmoledEnabled(enabled) }
    fun setColorScheme(scheme: String) = scope.launch { settingsManager.appearance.saveColorScheme(scheme) }
    fun setDynamicColor(enabled: Boolean) = scope.launch { settingsManager.appearance.saveDynamicColor(enabled) }
    fun setBlurEffectsEnabled(enabled: Boolean) = scope.launch { settingsManager.appearance.saveBlurEffectsEnabled(enabled) }
    fun setReduceMotion(enabled: Boolean) = scope.launch { settingsManager.appearance.saveReduceMotion(enabled) }
    fun setStickToBottom(enabled: Boolean) = scope.launch { settingsManager.appearance.saveStickToBottom(enabled) }
    fun setParseInlineDollarMath(enabled: Boolean) = scope.launch { settingsManager.appearance.saveParseInlineDollarMath(enabled) }
    fun setAutoWrapCodeBlocks(enabled: Boolean) = scope.launch { settingsManager.appearance.saveAutoWrapCodeBlocks(enabled) }
    fun setHapticsEnabled(enabled: Boolean) = scope.launch { settingsManager.appearance.saveHapticsEnabled(enabled) }
    fun setDetailedTokenUsage(enabled: Boolean) =
        scope.launch { settingsManager.appearance.saveDetailedTokenUsage(enabled) }
    fun setToolCallDisplayMode(mode: String) = scope.launch { settingsManager.appearance.saveToolCallDisplayMode(mode) }
    fun setThinkingSegmentDisplayMode(mode: String) =
        scope.launch { settingsManager.appearance.saveThinkingSegmentDisplayMode(mode) }
    fun setAutoExpandActiveGroup(enabled: Boolean) =
        scope.launch { settingsManager.appearance.saveAutoExpandActiveGroup(enabled) }
    fun setSchemeStyle(style: String) = scope.launch { settingsManager.appearance.saveSchemeStyle(style) }
    fun setFontPreference(value: String) = scope.launch { settingsManager.appearance.saveFontPreference(value) }
    fun setCustomFontPath(value: String) = scope.launch { settingsManager.appearance.saveCustomFontPath(value) }
    fun setCustomFontName(value: String) = scope.launch { settingsManager.appearance.saveCustomFontName(value) }
    fun setSearchMatchLimit(n: Int) = scope.launch { settingsManager.search.saveSearchMatchLimit(n) }
    fun setSearchContextWindow(n: Int) = scope.launch { settingsManager.search.saveSearchContextWindow(n) }
    fun setRagThreshold(threshold: Float) = scope.launch { settingsManager.search.saveRagThreshold(threshold) }
    fun setShellConfirmEnabled(enabled: Boolean) = scope.launch { settingsManager.tools.saveShellConfirmEnabled(enabled) }
    fun setAskUserEnabled(enabled: Boolean) = scope.launch { settingsManager.tools.saveAskUserEnabled(enabled) }
    fun setAskUserTimeoutMinutes(minutes: Int) = scope.launch { settingsManager.tools.saveAskUserTimeoutMinutes(minutes) }
    fun setTodoEnabled(enabled: Boolean) = scope.launch { settingsManager.tools.saveTodoEnabled(enabled) }
    fun setSubagentMaxTotal(value: Int) = scope.launch { settingsManager.automation.saveSubagentMaxTotal(value) }
    fun setSubagentMaxConcurrent(value: Int) = scope.launch { settingsManager.automation.saveSubagentMaxConcurrent(value) }
    fun setSubagentToolsEnabled(enabled: Boolean) = scope.launch { settingsManager.automation.saveSubagentToolsEnabled(enabled) }
    fun setSubagentDeleteEnabled(enabled: Boolean) = scope.launch { settingsManager.automation.saveSubagentDeleteEnabled(enabled) }
    fun setSubagentCapsuleDisplayMode(mode: String) = scope.launch { settingsManager.appearance.saveSubagentCapsuleDisplayMode(mode) }
    fun addShellDevice(device: ShellDeviceConfig, onResult: (Boolean) -> Unit = {}, onError: (Exception) -> Unit = { onResult(false) }) =
        persistShellDevice(device, creating = true, onResult, onError)
    fun updateShellDevice(device: ShellDeviceConfig, onResult: (Boolean) -> Unit = {}, onError: (Exception) -> Unit = { onResult(false) }) =
        persistShellDevice(device, creating = false, onResult, onError)
    fun addMcpServer(server: McpServerConfig) =
        scope.launch { settingsManager.mcp.saveMcpServers(mcpServers.value + server) }
    fun updateMcpServer(server: McpServerConfig) = replaceMcpServer(server)

    // ── Derived lookups ─────────────────────────────────────────
    /** Resolves the currently-active cleartext API key for [provider], or `null`. */
    fun resolveActiveKey(provider: String): String? =
        apiKeys.value.find { it.id == activeApiKeyIds.value[provider] }?.key

    /**
     * Like [resolveActiveKey] but awaits the on-disk DataStore values instead of
     * reading the eagerly-shared `.value`, which may still be the empty default
     * during the startup window before DataStore loads. Use this on the request-
     * build path: reading `.value` there races the load and yields a blank key →
     * an empty `Authorization` header → intermittent 401s on providers that are
     * considered configured by base-URL alone (custom / OpenAI-compatible / Ollama).
     */
    suspend fun awaitActiveKey(provider: String): String? {
        val activeIds = modelPreferences.activeApiKeyIds.first()
        val keys = modelPreferences.apiKeys.first()
        return keys.find { it.id == activeIds[provider] }?.key
    }

    // Suspending accessors preserve DataStore ordering before the eager flows publish.

    suspend fun getAutoUpdateCheck(): Boolean = settingsManager.application.autoUpdateCheck.first()
    suspend fun getAutoCacheEnabled(): Boolean = settingsManager.application.autoCacheEnabled.first()
    suspend fun getShowUncachedNotification(): Boolean = settingsManager.application.showUncachedNotification.first()
    suspend fun getLastUpdateCheckTime(): Long = settingsManager.application.lastUpdateCheckTime.first()
    suspend fun getProviderBaseUrls(): Map<String, String> = modelPreferences.providerBaseUrls.first()
    suspend fun saveCustomEndpointResolution(
        provider: String,
        resolution: CustomEndpointResolution,
    ) = settingsManager.modelPreferenceStore.saveCustomEndpointResolution(provider, resolution)
    suspend fun getAvailableModels(): Map<String, List<String>> = modelPreferences.availableModels.first()
    suspend fun getSystemPrompts(): List<SystemPromptEntry> = settingsManager.systemPromptStore.systemPrompts.first()

    internal suspend fun normalizeCustomProviderIdentities(): List<CustomProviderIdentityMigration> =
        modelPreferences.normalizeCustomProviderIdentities()

    internal suspend fun clearLegacyCustomProviderNames(
        completed: List<CustomProviderIdentityMigration>,
    ) = settingsManager.modelPreferenceStore.clearLegacyCustomProviderNames(completed)

    suspend fun saveAvailableModels(provider: String, models: List<String>) = modelPreferences.saveAvailableModels(provider, models)
    suspend fun saveCustomModels(models: Set<String>) = modelPreferences.saveCustomModels(models)
    suspend fun saveModelAliases(aliases: Map<String, String>) = modelPreferences.saveModelAliases(aliases)
    suspend fun updateStoredModelAlias(modelId: String, alias: String) =
        modelPreferences.updateModelAlias(modelId, alias)
    suspend fun synchronizeLocalModelAliases(aliases: Map<String, String>) =
        modelPreferences.synchronizeLocalModelAliases(aliases)
    suspend fun saveLastUpdateCheckTime(time: Long) = settingsManager.application.saveLastUpdateCheckTime(time)
    suspend fun saveLastModelsFetchFingerprint(fingerprint: String) = modelPreferences.saveLastModelsFetchFingerprint(fingerprint)
    suspend fun incrementMessagesSent() = settingsManager.application.incrementMessagesSent()
    suspend fun saveLocalChatModels(models: List<LocalChatModelConfig>) = modelPreferences.saveLocalChatModels(models)
    fun setLocalModelIdleRetentionMinutes(minutes: Int) = scope.launch {
        modelPreferences.saveLocalModelIdleRetentionMinutes(minutes)
    }
    fun setLocalLowContextModeEnabled(enabled: Boolean) = scope.launch {
        modelPreferences.saveLocalLowContextModeEnabled(enabled)
    }
    fun setLocalInferenceThreads(threads: Int) = scope.launch { settingsManager.localInferenceStore.saveInferenceThreads(threads) }
    fun setLocalKvCacheType(type: String) = scope.launch { settingsManager.localInferenceStore.saveKvCacheType(type) }
    suspend fun saveEmbeddingModels(models: List<EmbeddingModelConfig>) = settingsManager.search.saveEmbeddingModels(models)
    suspend fun setActiveEmbeddingModelId(id: String) = settingsManager.search.setActiveEmbeddingModelId(id)

    val phoneUseStore = settingsManager.phoneUse
    val phoneUse = publication.hot(phoneUseStore.values, com.newoether.agora.phone.PhoneUseSettings())
    fun stableProviderReference(reference: String): String {
        val normalized = reference.trim()
        return customProviders.value.firstOrNull { provider ->
            provider.name == normalized || provider.ownsIdentity(normalized)
        }?.providerId ?: normalized
    }
}

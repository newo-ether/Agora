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

    private val conversationSettingsState = ConversationSettingsState()
    private val conversationSettingsWriteMutex = Mutex()

    /** Workers must await publication before consulting settings on a cold start. */
    suspend fun awaitInitialLoad() {
        publication.awaitInitialLoad()
    }

    // ── Read StateFlows (eagerly shared) ──────────────────────
    val selectedModel: StateFlow<String> = publication.hot(settingsManager.selectedModel, Constants.EXAMPLE_MODEL_ID)
    val anthropicCacheEnabled: StateFlow<Boolean> = publication.hot(settingsManager.anthropicCacheEnabled, true)
    val anthropicCacheTtl: StateFlow<String> = publication.hot(settingsManager.anthropicCacheTtl, "1h")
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
    val availableModels: StateFlow<Map<String, List<String>>> = publication.hot(settingsManager.availableModels, emptyMap())
    val customModels: StateFlow<Set<String>> = publication.hot(settingsManager.customModels, emptySet())
    val enabledModels: StateFlow<Set<String>> = publication.hot(settingsManager.enabledModels, emptySet())
    val modelContextWindows = publication.hot(settingsManager.modelContextWindows, emptyMap())
    val modelAliases: StateFlow<Map<String, String>> = publication.hot(settingsManager.modelAliases, emptyMap())
    val modelProviderNames: StateFlow<Map<String, Boolean>> = publication.hot(settingsManager.modelProviderNames, emptyMap())
    val apiKeys: StateFlow<List<ApiKeyEntry>> = publication.hot(settingsManager.apiKeys, emptyList())
    val activeApiKeyIds: StateFlow<Map<String, String>> = publication.hot(settingsManager.activeApiKeyIds, emptyMap())
    val systemPrompts: StateFlow<List<SystemPromptEntry>> = publication.hot(settingsManager.systemPrompts, emptyList())
    val activeSystemPromptId: StateFlow<String?> = publication.hot(settingsManager.activeSystemPromptId, null)
    val maxContextWindow: StateFlow<Int> =
        publication.hot(settingsManager.maxContextWindow, ContextBudget.DEFAULT_TOKENS)
    val visualizeContextRollout: StateFlow<Boolean> = publication.hot(settingsManager.visualizeContextRollout, false)
    val contextCompactEnabled: StateFlow<Boolean> = publication.hot(
        settingsManager.contextCompactEnabled,
        DEFAULT_CONTEXT_COMPACT_ENABLED,
    )
    val contextCompactModel: StateFlow<String?> = publication.hot(settingsManager.contextCompactModel, null)
    val contextCompactPrompt: StateFlow<String> = publication.hot(settingsManager.contextCompactPrompt, BuiltInPrompts.CONTEXT_COMPACT_SYSTEM)
    val contextCompactRetainCount: StateFlow<Int> = publication.hot(
        settingsManager.contextCompactRetainCount,
        DEFAULT_CONTEXT_COMPACT_RETAIN_COUNT,
    )
    val contextCompactPreserveSystemPrompt: StateFlow<Boolean> =
        publication.hot(settingsManager.contextCompactPreserveSystemPrompt, DEFAULT_CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT)
    val contextCompactThresholdPercent: StateFlow<Int> = publication.hot(
        settingsManager.contextCompactThresholdPercent,
        DEFAULT_CONTEXT_COMPACT_THRESHOLD_PERCENT,
    )
    val codeExecutionEnabled: StateFlow<Boolean> = publication.hot(settingsManager.codeExecutionEnabled, false)
    val googleSearchEnabled: StateFlow<Boolean> = publication.hot(settingsManager.googleSearchEnabled, false)
    val thinkingEnabled: StateFlow<Boolean> = publication.hot(settingsManager.thinkingEnabled, true)
    val replayReasoningInHistory: StateFlow<Boolean> = publication.hot(settingsManager.replayReasoningInHistory, false)
    val thinkingLevel: StateFlow<String> = publication.hot(settingsManager.thinkingLevel, "medium")
    val thinkingBudgetEnabled: StateFlow<Boolean> = publication.hot(settingsManager.thinkingBudgetEnabled, false)
    val thinkingBudgetTokens: StateFlow<Int> = publication.hot(settingsManager.thinkingBudgetTokens, 4096)
    val openAiServiceTierEnabled: StateFlow<Boolean> = publication.hot(settingsManager.openAiServiceTierEnabled, false)
    val openAiServiceTier: StateFlow<String> = publication.hot(settingsManager.openAiServiceTier, OpenAiServiceTiers.AUTO)
    val openAiResponsesApiEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.openAiResponsesApiEnabled, false)
    val providerBaseUrls: StateFlow<Map<String, String>> = publication.hot(settingsManager.providerBaseUrls, emptyMap())
    val customEndpointResolutions: StateFlow<Map<String, CustomEndpointResolution>> =
        publication.hot(settingsManager.customEndpointResolutions, emptyMap())
    val titleGenerationEnabled: StateFlow<Boolean> = publication.hot(settingsManager.titleGenerationEnabled, true)
    val titleGenerationModel: StateFlow<String?> = publication.hot(settingsManager.titleGenerationModel, null)
    val titleGenerationPrompt: StateFlow<String> = publication.hot(settingsManager.titleGenerationPrompt, BuiltInPrompts.TITLE_GENERATION_SYSTEM)
    val titleGenerationNotificationsEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.titleGenerationNotificationsEnabled, false)
    val retryMaxCount: StateFlow<Int> = publication.hot(settingsManager.retryMaxCount, 5)
    val retryDelaySeconds: StateFlow<Int> = publication.hot(settingsManager.retryDelaySeconds, 5)
    init {
        scope.launch {
            retryMaxCount.collect { count ->
                com.newoether.agora.util.NetworkRetryPolicy.configureProviderRetry(
                    maxRetries = count,
                    longDelayMillis = retryDelaySeconds.value * 1000L,
                )
            }
        }
        scope.launch {
            retryDelaySeconds.collect { seconds ->
                com.newoether.agora.util.NetworkRetryPolicy.configureProviderRetry(
                    maxRetries = retryMaxCount.value,
                    longDelayMillis = seconds * 1000L,
                )
            }
        }
    }
    val imageTranscriptionEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.imageTranscriptionEnabled, false)
    val imageTranscriptionEnabledModels: StateFlow<Set<String>> = publication.hot(settingsManager.imageTranscriptionEnabledModels, emptySet())
    val imageTranscriptionModel: StateFlow<String?> = publication.hot(settingsManager.imageTranscriptionModel, null)
    val imageTranscriptionBatchSize: StateFlow<Int> = publication.hot(settingsManager.imageTranscriptionBatchSize, 3)
    val imageTranscriptionPrompt: StateFlow<String> = publication.hot(settingsManager.imageTranscriptionPrompt, BuiltInPrompts.IMAGE_TRANSCRIPTION_USER)
    val accessPastConversations: StateFlow<Boolean> = publication.hot(settingsManager.accessPastConversations, true)
    val accessSavedMemories: StateFlow<Boolean> = publication.hot(settingsManager.accessSavedMemories, true)
    val accessActiveMemory: StateFlow<Boolean> = publication.hot(settingsManager.accessActiveMemory, true)
    val accessSkills: StateFlow<Boolean> = publication.hot(settingsManager.accessSkills, false)
    val accessSkillsModify: StateFlow<Boolean> = publication.hot(settingsManager.accessSkillsModify, false)
    val ragSearchEnabled: StateFlow<Boolean> = publication.hot(settingsManager.ragSearchEnabled, false)
    val autoCacheEnabled: StateFlow<Boolean> = publication.hot(settingsManager.autoCacheEnabled, true)
    val showUncachedNotification: StateFlow<Boolean> = publication.hot(settingsManager.showUncachedNotification, true)
    val autoUpdateCheck: StateFlow<Boolean> = publication.hot(settingsManager.autoUpdateCheck, true)
    val lastUpdateCheckTime: StateFlow<Long> = publication.hot(settingsManager.lastUpdateCheckTime, 0L)
    val modelSearchMethod: StateFlow<String> = publication.hot(settingsManager.modelSearchMethod, "keyword")
    val attachmentModes = publication.hot(settingsManager.attachmentModes, com.newoether.agora.data.AttachmentModes())
    val manualSearchMethod: StateFlow<String> = publication.hot(settingsManager.manualSearchMethod, "keyword")
    val embeddingModels: StateFlow<List<EmbeddingModelConfig>> = publication.hot(settingsManager.embeddingModels, emptyList())
    val activeEmbeddingModelId: StateFlow<String> = publication.hot(settingsManager.activeEmbeddingModelId, "")
    val appLanguage: StateFlow<String> = publication.hot(settingsManager.appLanguage, "system")
    val webSearchEnabled: StateFlow<Boolean> = publication.hot(settingsManager.webSearchEnabled, false)
    val webSearchProvider: StateFlow<String> = publication.hot(settingsManager.webSearchProvider, "exa")
    val webSearchApiKeys: StateFlow<Map<String, String>> = publication.hot(settingsManager.resolvedWebSearchKeys, emptyMap())
    val webSearchNumResults: StateFlow<Int> = publication.hot(settingsManager.webSearchNumResults, 5)
    val webSearchBaseUrl: StateFlow<String> = publication.hot(settingsManager.webSearchBaseUrl, "")
    val imageQuality = publication.hot(settingsManager.imageQuality.settings, com.newoether.agora.data.ImageQualitySettings())
    fun updateImageQuality(mode: String? = null, customMaxLongEdge: Int? = null, customJpegQuality: Int? = null) = scope.launch {
        settingsManager.imageQuality.update(mode, customMaxLongEdge, customJpegQuality)
    }
    val imageGenEnabled: StateFlow<Boolean> = publication.hot(settingsManager.imageGenEnabled, false)
    val imageGenModel: StateFlow<String?> = publication.hot(settingsManager.imageGenModel, null)
    val imageGenSize: StateFlow<String> = publication.hot(settingsManager.imageGenSize, "1024x1024")
    val showDocumentationFab: StateFlow<Boolean> = publication.hot(settingsManager.showDocumentationFab, true)
    val developerOptionsEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.developerOptionsEnabled, false)
    val debugModelEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.debugModelEnabled, false)
    val voicePhaseLabelEnabled: StateFlow<Boolean> = publication.hot(settingsManager.voicePhaseLabelEnabled, false)
    val shellEnabled: StateFlow<Boolean> = publication.hot(settingsManager.shellEnabled, false)
    val automationToolsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.automationToolsEnabled, false)
    val exactExecutionEnabled: StateFlow<Boolean> = publication.hot(settingsManager.exactExecutionEnabled, false)
    val automationWakeLockEnabled: StateFlow<Boolean> =
        publication.hot(settingsManager.automationWakeLockEnabled, false)
    val proxyEnabled: StateFlow<Boolean> = publication.hot(settingsManager.proxyEnabled, false)
    val proxyType: StateFlow<String> = publication.hot(settingsManager.proxyType, "http")
    val proxyHost: StateFlow<String> = publication.hot(settingsManager.proxyHost, com.newoether.agora.data.SettingsManager.DEFAULT_PROXY_HOST)
    val proxyPort: StateFlow<String> = publication.hot(settingsManager.proxyPort, com.newoether.agora.data.SettingsManager.DEFAULT_PROXY_PORT)
    val proxyUsername: StateFlow<String> = publication.hot(settingsManager.proxyUsername, "")
    val proxyPassword: StateFlow<String> = publication.hot(settingsManager.proxyPassword, "")
    val proxyBypass: StateFlow<String> = publication.hot(settingsManager.proxyBypass, com.newoether.agora.data.SettingsManager.DEFAULT_PROXY_BYPASS)
    val shellConfirmEnabled: StateFlow<Boolean> = publication.hot(settingsManager.shellConfirmEnabled, true)
    val askUserEnabled: StateFlow<Boolean> = publication.hot(settingsManager.askUserEnabled, true)
    val askUserTimeoutMinutes: StateFlow<Int> = publication.hot(settingsManager.askUserTimeoutMinutes, com.newoether.agora.data.DEFAULT_ASK_USER_TIMEOUT_MINUTES)
    val plan = PlanSettings(settingsManager.plan, publication, scope)
    val todoEnabled: StateFlow<Boolean> = publication.hot(settingsManager.todoEnabled, true)
    val subagentToolsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.subagentToolsEnabled, false)
    val subagentDeleteEnabled: StateFlow<Boolean> = publication.hot(settingsManager.subagentDeleteEnabled, false)
    val subagentMaxTotal: StateFlow<Int> = publication.hot(settingsManager.subagentMaxTotal, DEFAULT_SUBAGENT_MAX_TOTAL)
    val subagentMaxConcurrent: StateFlow<Int> = publication.hot(settingsManager.subagentMaxConcurrent, DEFAULT_SUBAGENT_MAX_CONCURRENT)
    suspend fun getSubagentMaxTotal(): Int = settingsManager.subagentMaxTotal.first()
    suspend fun getSubagentMaxConcurrent(): Int = settingsManager.subagentMaxConcurrent.first()
    val subagentCapsuleDisplayMode: StateFlow<String> = publication.hot(settingsManager.subagentCapsuleDisplayMode, com.newoether.agora.data.SubagentCapsuleDisplayModes.DEFAULT)
    val subagentEnabledModels: StateFlow<Set<String>?> = publication.hot(settingsManager.subagentEnabledModels, null)
    val subagentRecommendedModel: StateFlow<String?> = publication.hot(settingsManager.subagentRecommendedModel, null)
    fun addSubagentModels(models: Set<String>) = scope.launch { settingsManager.addSubagentModels(models) }
    fun removeSubagentModel(model: String) = scope.launch { settingsManager.removeSubagentModel(model) }
    fun setSubagentRecommendedModel(model: String?) = scope.launch { settingsManager.saveSubagentRecommendedModel(model) }
    suspend fun getSubagentModelIds(): Set<String> = settingsManager.subagentModelIds.first()
    val shellDevices: StateFlow<List<ShellDeviceConfig>> = publication.hot(settingsManager.shellDevices, emptyList())
    val mcpToolsEnabled: StateFlow<Boolean> = mcpToolsEnabledFlow()
    val mcpServers: StateFlow<List<McpServerConfig>> = publication.hot(settingsManager.mcpServers, emptyList())
    val sandboxEnabled: StateFlow<Boolean> = publication.hot(settingsManager.sandboxEnabled, false)
    val sandboxSharedStorageEnabled: StateFlow<Boolean> =
        sharedStorageFlow()
    val sandboxMirror = sandboxMirrorFlow()
    val generationRetries = publication.hot(settingsManager.generationRetries, com.newoether.agora.api.GenerationRetries())
    val defaultTemperature: StateFlow<Float?> = publication.hot(settingsManager.defaultTemperature, null)
    val defaultMaxTokens: StateFlow<Int?> = publication.hot(settingsManager.defaultMaxTokens, null)
    val defaultTopP: StateFlow<Float?> = publication.hot(settingsManager.defaultTopP, null)
    val defaultFrequencyPenalty: StateFlow<Float?> = publication.hot(settingsManager.defaultFrequencyPenalty, null)
    val defaultPresencePenalty: StateFlow<Float?> = publication.hot(settingsManager.defaultPresencePenalty, null)
    val conversationSettings: StateFlow<Map<String, ConversationSettings>> = publication.conversationSettings(settingsManager, conversationSettingsState)
    val themeMode: StateFlow<String> = publication.hot(settingsManager.themeMode, "FOLLOW_DEVICE")
    val amoledEnabled: StateFlow<Boolean> = publication.hot(settingsManager.amoledEnabled, false)
    val colorScheme: StateFlow<String> = publication.hot(settingsManager.colorScheme, DEFAULT_COLOR_SCHEME)
    val dynamicColor: StateFlow<Boolean> = publication.hot(settingsManager.dynamicColor, DEFAULT_DYNAMIC_COLOR)
    val blurEffectsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.blurEffectsEnabled, true)
    val reduceMotion: StateFlow<Boolean> = publication.hot(settingsManager.reduceMotion, false)
    val stickToBottom: StateFlow<Boolean> = publication.hot(settingsManager.stickToBottom, true)
    val messageNavigation: StateFlow<Boolean> = publication.hot(settingsManager.messageNavigation, false)
    val parseInlineDollarMath: StateFlow<Boolean> = publication.hot(settingsManager.parseInlineDollarMath, false)
    val autoWrapCodeBlocks: StateFlow<Boolean> = publication.hot(settingsManager.autoWrapCodeBlocks, true)
    val fontScales = FontScaleSettings(settingsManager, scope, publication)
    val codeBlockFontSizeSp: StateFlow<Int> = codeBlockFontSizeSpFlow()
    val sidebarWidthDp: StateFlow<Int> = sidebarWidthDpFlow()
    internal val notifications = NotificationSettings(settingsManager, scope, publication)
    val hapticsEnabled: StateFlow<Boolean> = publication.hot(settingsManager.hapticsEnabled, true)
    val detailedTokenUsage: StateFlow<Boolean> = publication.hot(settingsManager.detailedTokenUsage, false)
    val toolCallDisplayMode: StateFlow<String> = publication.hot(settingsManager.toolCallDisplayMode, ToolCallDisplayModes.DEFAULT)
    val thinkingSegmentDisplayMode: StateFlow<String> = publication.hot(
        settingsManager.thinkingSegmentDisplayMode,
        ThinkingSegmentDisplayModes.DEFAULT,
    )
    val autoExpandActiveGroup: StateFlow<Boolean> =
        publication.hot(settingsManager.autoExpandActiveGroup, true)
    val schemeStyle: StateFlow<String> = publication.hot(settingsManager.schemeStyle, DEFAULT_SCHEME_STYLE)
    val fontPreference: StateFlow<String> = publication.hot(settingsManager.fontPreference, "app_default")
    val customFontPath: StateFlow<String> = publication.hot(settingsManager.customFontPath, "")
    val customFontName: StateFlow<String> = publication.hot(settingsManager.customFontName, "")
    val searchContextWindow: StateFlow<Int> = publication.hot(settingsManager.searchContextWindow, 8)
    val searchMatchLimit: StateFlow<Int> = publication.hot(settingsManager.searchMatchLimit, 10)
    val ragThreshold: StateFlow<Float> = publication.hot(settingsManager.ragThreshold, 0.5f)
    val localChatModels: StateFlow<List<LocalChatModelConfig>> = publication.hot(settingsManager.localChatModels, emptyList())
    val localModelIdleRetentionMinutes: StateFlow<Int> = publication.hot(settingsManager.localModelIdleRetentionMinutes, DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES)
    val localLowContextModeEnabled: StateFlow<Boolean> = publication.hot(settingsManager.localLowContextModeEnabled, DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED)
    val localInferenceThreads: StateFlow<Int> = publication.hot(settingsManager.localInferenceThreads, DEFAULT_LOCAL_INFERENCE_THREADS)
    val localKvCacheType: StateFlow<String> = publication.hot(settingsManager.localKvCacheType, DEFAULT_LOCAL_KV_CACHE_TYPE)
    val localToolIncapableModels: StateFlow<Set<String>> = publication.hot(settingsManager.localToolIncapableModels, emptySet())

    /** Called by the local provider when a template silently drops offered tools. */
    fun markLocalToolIncapableTemplate(modelId: String) =
        scope.launch { settingsManager.markLocalToolIncapableTemplate(modelId) }
    val customProviders: StateFlow<List<CustomProviderConfig>> = publication.hot(settingsManager.customProviders, emptyList())
    val lastModelsFetchFingerprint: StateFlow<String> = publication.hot(settingsManager.lastModelsFetchFingerprint, "")
    // ── Auto Backup ───────────────────────────────────────────
    val autoBackupEnabled: StateFlow<Boolean> = publication.hot(settingsManager.autoBackupEnabled, true)
    val autoBackupPeriodHours: StateFlow<Int> = publication.hot(settingsManager.autoBackupPeriodHours, 24)
    val autoBackupCategories: StateFlow<String> = publication.hot(settingsManager.autoBackupCategories, "conversations,memories,system_prompts,settings")
    val autoBackupDirectory: StateFlow<String> = publication.hot(settingsManager.autoBackupDirectory, "Download/Agora/Backup")
    val autoDeleteEnabled: StateFlow<Boolean> = publication.hot(settingsManager.autoDeleteEnabled, true)
    val autoDeletePeriodHours: StateFlow<Int> = publication.hot(settingsManager.autoDeletePeriodHours, 168)
    val lastBackupTimestamp: StateFlow<Long> = publication.hot(settingsManager.lastBackupTimestamp, 0L)

    // ── Write (fire-and-forget; read current state from own StateFlows) ──
    //
    // These setters launch on [scope] and read "current" list/map state from this
    // repository's own `.value`, so callers no longer pass it in. Absorbed from the
    // former `SettingsDelegate`; logic is byte-for-byte equivalent.

    // Model selection
    fun setSelectedModel(model: String) {
        scope.launch { settingsManager.saveSelectedModel(model) }
    }

    fun setEnabledModels(models: Set<String>) {
        scope.launch {
            settingsManager.saveEnabledModels(models)
            if (!models.contains(selectedModel.value)) {
                settingsManager.saveSelectedModel(models.firstOrNull() ?: "")
            }
        }
    }

    suspend fun replaceCustomModel(
        oldModelId: String,
        newModelId: String?,
        alias: String,
        showProviderName: Boolean? = null,
        contextEdit: ModelContextEdit? = null,
    ) = settingsManager.modelPreferenceStore.replaceCustomModel(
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
            settingsManager.saveApiKeys(current.filter { it.provider != provider } + entry)
            settingsManager.setActiveApiKeyId(provider, entry.id)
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
        scope.launch { settingsManager.setActiveSystemPromptId(id) }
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
            settingsManager.saveCustomEndpointResolution(config.name, null)
            settingsManager.saveProviderBaseUrl(config.name, baseUrl)
            settingsManager.saveCustomProviders(customProviders.value + config)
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
                settingsManager.saveCustomProviders(updated)
                settingsManager.renameCustomEndpointResolution(oldName, newName)
                settingsManager.saveProviderBaseUrl(oldName, "")
                settingsManager.saveProviderBaseUrl(newName, url)
                // The catalog lives behind the Provider key, so it is moved inside the store from the
                // persisted map. Reading a StateFlow snapshot here could wipe the models whenever
                // that snapshot had not observed the current catalog yet.
                settingsManager.renameProviderModelReferences(oldName, newName)
                settingsManager.renameApiKeyProvider(oldName, newName)
                settingsManager.providerListStore.renameCustom(oldName, newName)
            }
        }
    }

    fun setCustomProviderResponsesApiEnabled(name: String, enabled: Boolean) {
        if (!CustomProviderNamePolicy.isAllowed(name)) return
        scope.launch {
            settingsManager.saveCustomProviders(customProviders.value.map { config ->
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
            settingsManager.saveCustomEndpointResolution(name, null)
            settingsManager.saveCustomProviders(updated)
        }
    }

    fun deleteCustomProvider(name: String) {
        if (!CustomProviderNamePolicy.isAllowed(name)) return
        val providerId = customProviders.value.firstOrNull { it.name == name }
            ?.providerId
            ?: return
        scope.launch {
            settingsManager.saveCustomProviders(customProviders.value.filter { it.name != name })
            settingsManager.saveCustomEndpointResolution(name, null)
            settingsManager.saveAvailableModels(name, emptyList())
            settingsManager.saveCustomModels(
                customModels.value.filterTo(linkedSetOf()) {
                    ModelId.parse(it).providerName != providerId
                }
            )
            settingsManager.saveEnabledModels(
                enabledModels.value.filter { !it.startsWith("$providerId:") }.toSet(),
            )
            settingsManager.removeModelAliasesForProvider(providerId)
            settingsManager.saveProviderBaseUrl(name, "")
            settingsManager.saveApiKeys(apiKeys.value.filter { it.provider != name })
            settingsManager.setActiveApiKeyId(name, null)
        }
    }

    // Image transcription
    fun addImageTranscriptionModels(models: Set<String>) = scope.launch { settingsManager.saveImageTranscriptionEnabledModels(imageTranscriptionEnabledModels.value + models) }
    fun removeImageTranscriptionModel(model: String) = scope.launch { settingsManager.saveImageTranscriptionEnabledModels(imageTranscriptionEnabledModels.value - model) }

    // Shell devices
    fun setShellDeviceEnabled(deviceId: String, enabled: Boolean, onResult: (Boolean) -> Unit) =
        persistShellDeviceEnabled(deviceId, enabled, onResult)
    fun removeShellDevice(deviceId: String) = scope.launch { settingsManager.shellDeviceStore.remove(deviceId) }
    fun removeMcpServer(serverId: String) =
        scope.launch { settingsManager.saveMcpServers(mcpServers.value.filter { it.id != serverId }) }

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
    fun setMaxContextWindow(window: Int) = scope.launch { settingsManager.saveMaxContextWindow(window) }
    fun setVisualizeContextRollout(enabled: Boolean) = scope.launch { settingsManager.saveVisualizeContextRollout(enabled) }
    fun setProviderBaseUrl(provider: String, url: String) = scope.launch {
        settingsManager.saveCustomEndpointResolution(provider, null)
        settingsManager.saveProviderBaseUrl(provider, url)
    }
    fun setTitleGenerationEnabled(enabled: Boolean) = scope.launch { settingsManager.saveTitleGenerationEnabled(enabled) }
    fun setTitleGenerationNotificationsEnabled(enabled: Boolean) = scope.launch { settingsManager.saveTitleGenerationNotificationsEnabled(enabled) }
    fun setRetryMaxCount(count: Int) = scope.launch { settingsManager.saveRetryMaxCount(count) }
    fun setRetryDelaySeconds(seconds: Int) = scope.launch { settingsManager.saveRetryDelaySeconds(seconds) }
    fun setContextCompactEnabled(enabled: Boolean) = scope.launch { settingsManager.saveContextCompactEnabled(enabled) }
    fun setContextCompactModel(model: String?) = scope.launch { settingsManager.saveContextCompactModel(model) }
    fun setContextCompactPrompt(prompt: String) = scope.launch { settingsManager.saveContextCompactPrompt(prompt) }
    fun setContextCompactRetainCount(count: Int) = scope.launch { settingsManager.saveContextCompactRetainCount(count) }
    fun setContextCompactPreserveSystemPrompt(enabled: Boolean) =
        scope.launch { settingsManager.saveContextCompactPreserveSystemPrompt(enabled) }
    fun setContextCompactThresholdPercent(percent: Int) = scope.launch {
        settingsManager.saveContextCompactThresholdPercent(percent)
    }

    fun setTitleGenerationModel(model: String?) = scope.launch { settingsManager.saveTitleGenerationModel(model) }
    fun setTitleGenerationPrompt(prompt: String) = scope.launch { settingsManager.saveTitleGenerationPrompt(prompt) }
    fun setImageTranscriptionEnabled(enabled: Boolean) =
        scope.launch { settingsManager.saveImageTranscriptionEnabled(enabled) }
    fun setImageTranscriptionModel(model: String?) = scope.launch { settingsManager.saveImageTranscriptionModel(model) }
    fun setImageTranscriptionBatchSize(size: Int) = scope.launch { settingsManager.saveImageTranscriptionBatchSize(size) }
    fun setImageTranscriptionPrompt(prompt: String) = scope.launch { settingsManager.saveImageTranscriptionPrompt(prompt) }
    fun setAccessPastConversations(enabled: Boolean) = scope.launch { settingsManager.saveAccessPastConversations(enabled) }
    fun setAccessSavedMemories(enabled: Boolean) = scope.launch { settingsManager.saveAccessSavedMemories(enabled) }
    fun setAccessActiveMemory(enabled: Boolean) = scope.launch { settingsManager.saveAccessActiveMemory(enabled) }
    fun setAccessSkills(enabled: Boolean) = scope.launch { settingsManager.saveAccessSkills(enabled) }
    fun setAccessSkillsModify(enabled: Boolean) = scope.launch { settingsManager.saveAccessSkillsModify(enabled) }
    fun setRagSearchEnabled(enabled: Boolean) = scope.launch { settingsManager.saveRagSearchEnabled(enabled) }
    fun setAutoCacheEnabled(enabled: Boolean) = scope.launch { settingsManager.saveAutoCacheEnabled(enabled) }
    fun setShowUncachedNotification(enabled: Boolean) = scope.launch { settingsManager.saveShowUncachedNotification(enabled) }
    fun setAutoUpdateCheck(enabled: Boolean) = scope.launch { settingsManager.saveAutoUpdateCheck(enabled) }
    fun setLastUpdateCheckTime(time: Long) = scope.launch { settingsManager.saveLastUpdateCheckTime(time) }
    fun setModelSearchMethod(method: String) = scope.launch { settingsManager.saveModelSearchMethod(method) }
    fun setAttachmentMode(type: String, link: Boolean) = scope.launch { settingsManager.saveAttachmentMode(type, link) }
    fun setManualSearchMethod(method: String) = scope.launch { settingsManager.saveManualSearchMethod(method) }

    /**
     * Drops a stored semantic selection once no embedding model is configured. Every reader
     * settles the same way, so the two writes below are never observed as a usable semantic
     * selection while no embedding model exists.
     */
    suspend fun settleSearchMethodsWithoutEmbeddingModel() {
        if (modelSearchMethod.value == Constants.SEARCH_METHOD_RAG) {
            settingsManager.saveModelSearchMethod(Constants.SEARCH_METHOD_KEYWORD)
        }
        if (manualSearchMethod.value == Constants.SEARCH_METHOD_RAG) {
            settingsManager.saveManualSearchMethod(Constants.SEARCH_METHOD_KEYWORD)
        }
    }
    fun setAppLanguage(language: String) = scope.launch { settingsManager.saveAppLanguage(language) }.also { settingsManager.mirrorAppLanguage(language) }
    fun setWebSearchEnabled(enabled: Boolean) = scope.launch { settingsManager.saveWebSearchEnabled(enabled) }
    fun setWebSearchProvider(provider: String) = scope.launch { settingsManager.saveWebSearchProvider(provider) }
    fun setWebSearchApiKey(provider: String, apiKey: String) = scope.launch { settingsManager.saveWebSearchApiKey(provider, apiKey) }
    fun setWebSearchNumResults(n: Int) = scope.launch { settingsManager.saveWebSearchNumResults(n) }
    fun setWebSearchBaseUrl(url: String) = scope.launch { settingsManager.saveWebSearchBaseUrl(url) }
    fun setImageGenEnabled(enabled: Boolean) = scope.launch { settingsManager.saveImageGenEnabled(enabled) }
    fun setImageGenModel(model: String?) = scope.launch { settingsManager.saveImageGenModel(model) }
    fun setImageGenSize(size: String) = scope.launch { settingsManager.saveImageGenSize(size) }
    fun setShowDocumentationFab(enabled: Boolean) = scope.launch { settingsManager.saveShowDocumentationFab(enabled) }
    fun setDeveloperOptionsEnabled(enabled: Boolean) =
        scope.launch { settingsManager.saveDeveloperOptionsEnabled(enabled) }
    fun setDebugModelEnabled(enabled: Boolean) =
        scope.launch { settingsManager.saveDebugModelEnabled(enabled) }
    fun setVoicePhaseLabelEnabled(enabled: Boolean) = scope.launch { settingsManager.saveVoicePhaseLabelEnabled(enabled) }
    fun setShellEnabled(enabled: Boolean) = scope.launch { settingsManager.saveShellEnabled(enabled) }
    fun setAutomationToolsEnabled(enabled: Boolean) = scope.launch { settingsManager.saveAutomationToolsEnabled(enabled) }
    fun setExactExecutionEnabled(enabled: Boolean) = scope.launch { settingsManager.saveExactExecutionEnabled(enabled) }
    fun setAutomationWakeLockEnabled(enabled: Boolean) =
        scope.launch { settingsManager.saveAutomationWakeLockEnabled(enabled) }
    fun setProxyEnabled(enabled: Boolean) = scope.launch { settingsManager.saveProxyEnabled(enabled) }
    fun setProxyType(type: String) = scope.launch { settingsManager.saveProxyType(type) }
    fun setProxyHost(host: String) = scope.launch { settingsManager.saveProxyHost(host) }
    fun setProxyPort(port: String) = scope.launch { settingsManager.saveProxyPort(port) }
    fun setProxyUsername(user: String) = scope.launch { settingsManager.saveProxyUsername(user) }
    fun setProxyPassword(pass: String) = scope.launch { settingsManager.saveProxyPassword(pass) }
    fun setProxyBypass(bypass: String) = scope.launch { settingsManager.saveProxyBypass(bypass) }
    fun setSandboxEnabled(enabled: Boolean) = scope.launch { settingsManager.saveSandboxEnabled(enabled) }
    fun setSandboxSharedStorageEnabled(enabled: Boolean) = saveSharedStorageSetting(enabled)
    fun setThinkingEnabled(enabled: Boolean) = scope.launch { settingsManager.saveThinkingEnabled(enabled) }
    fun setReplayReasoningInHistory(enabled: Boolean) =
        scope.launch { settingsManager.saveReplayReasoningInHistory(enabled) }
    fun setThinkingLevel(level: String) = scope.launch { settingsManager.saveThinkingLevel(level) }
    fun setThinkingBudgetEnabled(enabled: Boolean) = scope.launch { settingsManager.saveThinkingBudgetEnabled(enabled) }
    fun setThinkingBudgetTokens(tokens: Int) = scope.launch { settingsManager.saveThinkingBudgetTokens(tokens) }
    fun setOpenAiServiceTierEnabled(enabled: Boolean) = scope.launch { settingsManager.saveOpenAiServiceTierEnabled(enabled) }
    fun setOpenAiServiceTier(tier: String) =
        scope.launch { settingsManager.saveOpenAiServiceTier(tier) }
    fun setOpenAiResponsesApiEnabled(enabled: Boolean) =
        scope.launch { settingsManager.saveOpenAiResponsesApiEnabled(enabled) }
    fun setDefaultTemperature(v: Float?) = scope.launch { settingsManager.saveDefaultTemperature(v) }
    fun setDefaultMaxTokens(v: Int?) = scope.launch { settingsManager.saveDefaultMaxTokens(v) }
    fun setDefaultTopP(v: Float?) = scope.launch { settingsManager.saveDefaultTopP(v) }
    fun setDefaultFrequencyPenalty(v: Float?) = scope.launch { settingsManager.saveDefaultFrequencyPenalty(v) }
    fun setDefaultPresencePenalty(v: Float?) = scope.launch { settingsManager.saveDefaultPresencePenalty(v) }
    fun setThemeMode(mode: String) = scope.launch { settingsManager.saveThemeMode(mode) }
    fun setAmoledEnabled(enabled: Boolean) = scope.launch { settingsManager.saveAmoledEnabled(enabled) }
    fun setColorScheme(scheme: String) = scope.launch { settingsManager.saveColorScheme(scheme) }
    fun setDynamicColor(enabled: Boolean) = scope.launch { settingsManager.saveDynamicColor(enabled) }
    fun setBlurEffectsEnabled(enabled: Boolean) = scope.launch { settingsManager.saveBlurEffectsEnabled(enabled) }
    fun setReduceMotion(enabled: Boolean) = scope.launch { settingsManager.saveReduceMotion(enabled) }
    fun setStickToBottom(enabled: Boolean) = scope.launch { settingsManager.saveStickToBottom(enabled) }
    fun setParseInlineDollarMath(enabled: Boolean) = scope.launch { settingsManager.saveParseInlineDollarMath(enabled) }
    fun setAutoWrapCodeBlocks(enabled: Boolean) = scope.launch { settingsManager.saveAutoWrapCodeBlocks(enabled) }
    fun setHapticsEnabled(enabled: Boolean) = scope.launch { settingsManager.saveHapticsEnabled(enabled) }
    fun setDetailedTokenUsage(enabled: Boolean) =
        scope.launch { settingsManager.saveDetailedTokenUsage(enabled) }
    fun setToolCallDisplayMode(mode: String) = scope.launch { settingsManager.saveToolCallDisplayMode(mode) }
    fun setThinkingSegmentDisplayMode(mode: String) =
        scope.launch { settingsManager.saveThinkingSegmentDisplayMode(mode) }
    fun setAutoExpandActiveGroup(enabled: Boolean) =
        scope.launch { settingsManager.saveAutoExpandActiveGroup(enabled) }
    fun setSchemeStyle(style: String) = scope.launch { settingsManager.saveSchemeStyle(style) }
    fun setFontPreference(value: String) = scope.launch { settingsManager.saveFontPreference(value) }
    fun setCustomFontPath(value: String) = scope.launch { settingsManager.saveCustomFontPath(value) }
    fun setCustomFontName(value: String) = scope.launch { settingsManager.saveCustomFontName(value) }
    fun setSearchMatchLimit(n: Int) = scope.launch { settingsManager.saveSearchMatchLimit(n) }
    fun setSearchContextWindow(n: Int) = scope.launch { settingsManager.saveSearchContextWindow(n) }
    fun setRagThreshold(threshold: Float) = scope.launch { settingsManager.saveRagThreshold(threshold) }
    fun setShellConfirmEnabled(enabled: Boolean) = scope.launch { settingsManager.saveShellConfirmEnabled(enabled) }
    fun setAskUserEnabled(enabled: Boolean) = scope.launch { settingsManager.saveAskUserEnabled(enabled) }
    fun setAskUserTimeoutMinutes(minutes: Int) = scope.launch { settingsManager.saveAskUserTimeoutMinutes(minutes) }
    fun setTodoEnabled(enabled: Boolean) = scope.launch { settingsManager.saveTodoEnabled(enabled) }
    fun setSubagentMaxTotal(value: Int) = scope.launch { settingsManager.saveSubagentMaxTotal(value) }
    fun setSubagentMaxConcurrent(value: Int) = scope.launch { settingsManager.saveSubagentMaxConcurrent(value) }
    fun setSubagentToolsEnabled(enabled: Boolean) = scope.launch { settingsManager.saveSubagentToolsEnabled(enabled) }
    fun setSubagentDeleteEnabled(enabled: Boolean) = scope.launch { settingsManager.saveSubagentDeleteEnabled(enabled) }
    fun setSubagentCapsuleDisplayMode(mode: String) = scope.launch { settingsManager.saveSubagentCapsuleDisplayMode(mode) }
    fun addShellDevice(device: ShellDeviceConfig, onResult: (Boolean) -> Unit = {}, onError: (Exception) -> Unit = { onResult(false) }) =
        persistShellDevice(device, creating = true, onResult, onError)
    fun updateShellDevice(device: ShellDeviceConfig, onResult: (Boolean) -> Unit = {}, onError: (Exception) -> Unit = { onResult(false) }) =
        persistShellDevice(device, creating = false, onResult, onError)
    fun addMcpServer(server: McpServerConfig) =
        scope.launch { settingsManager.saveMcpServers(mcpServers.value + server) }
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
        val activeIds = settingsManager.activeApiKeyIds.first()
        val keys = settingsManager.apiKeys.first()
        return keys.find { it.id == activeIds[provider] }?.key
    }

    // Suspending accessors preserve DataStore ordering before the eager flows publish.

    suspend fun getAutoUpdateCheck(): Boolean = settingsManager.autoUpdateCheck.first()
    suspend fun getAutoCacheEnabled(): Boolean = settingsManager.autoCacheEnabled.first()
    suspend fun getShowUncachedNotification(): Boolean = settingsManager.showUncachedNotification.first()
    suspend fun getLastUpdateCheckTime(): Long = settingsManager.lastUpdateCheckTime.first()
    suspend fun getProviderBaseUrls(): Map<String, String> = settingsManager.providerBaseUrls.first()
    suspend fun saveCustomEndpointResolution(
        provider: String,
        resolution: CustomEndpointResolution,
    ) = settingsManager.saveCustomEndpointResolution(provider, resolution)
    suspend fun getAvailableModels(): Map<String, List<String>> = settingsManager.availableModels.first()
    suspend fun getSystemPrompts(): List<SystemPromptEntry> = settingsManager.systemPrompts.first()

    internal suspend fun normalizeCustomProviderIdentities(): List<CustomProviderIdentityMigration> =
        settingsManager.normalizeCustomProviderIdentities()

    internal suspend fun clearLegacyCustomProviderNames(
        completed: List<CustomProviderIdentityMigration>,
    ) = settingsManager.clearLegacyCustomProviderNames(completed)

    suspend fun saveAvailableModels(provider: String, models: List<String>) = settingsManager.saveAvailableModels(provider, models)
    suspend fun saveCustomModels(models: Set<String>) = settingsManager.saveCustomModels(models)
    suspend fun saveModelAliases(aliases: Map<String, String>) = settingsManager.saveModelAliases(aliases)
    suspend fun updateStoredModelAlias(modelId: String, alias: String) =
        settingsManager.modelPreferenceStore.updateModelAlias(modelId, alias)
    suspend fun synchronizeLocalModelAliases(aliases: Map<String, String>) =
        settingsManager.synchronizeLocalModelAliases(aliases)
    suspend fun saveLastUpdateCheckTime(time: Long) = settingsManager.saveLastUpdateCheckTime(time)
    suspend fun saveLastModelsFetchFingerprint(fingerprint: String) = settingsManager.saveLastModelsFetchFingerprint(fingerprint)
    suspend fun incrementMessagesSent() = settingsManager.incrementMessagesSent()
    suspend fun saveLocalChatModels(models: List<LocalChatModelConfig>) = settingsManager.saveLocalChatModels(models)
    fun setLocalModelIdleRetentionMinutes(minutes: Int) = scope.launch {
        settingsManager.saveLocalModelIdleRetentionMinutes(minutes)
    }
    fun setLocalLowContextModeEnabled(enabled: Boolean) = scope.launch {
        settingsManager.saveLocalLowContextModeEnabled(enabled)
    }
    fun setLocalInferenceThreads(threads: Int) = scope.launch { settingsManager.saveLocalInferenceThreads(threads) }
    fun setLocalKvCacheType(type: String) = scope.launch { settingsManager.saveLocalKvCacheType(type) }
    suspend fun saveEmbeddingModels(models: List<EmbeddingModelConfig>) = settingsManager.saveEmbeddingModels(models)
    suspend fun setActiveEmbeddingModelId(id: String) = settingsManager.setActiveEmbeddingModelId(id)
    suspend fun saveAutoBackupEnabled(enabled: Boolean) = settingsManager.saveAutoBackupEnabled(enabled)
    suspend fun saveAutoBackupPeriodHours(hours: Int) = settingsManager.saveAutoBackupPeriodHours(hours)
    suspend fun saveAutoBackupCategories(categories: String) = settingsManager.saveAutoBackupCategories(categories)
    suspend fun saveAutoBackupDirectory(path: String) = settingsManager.saveAutoBackupDirectory(path)
    suspend fun saveAutoDeleteEnabled(enabled: Boolean) = settingsManager.saveAutoDeleteEnabled(enabled)
    suspend fun saveAutoDeletePeriodHours(hours: Int) = settingsManager.saveAutoDeletePeriodHours(hours)

    val phoneUseStore = settingsManager.phoneUse
    val phoneUse = publication.hot(phoneUseStore.values, com.newoether.agora.phone.PhoneUseSettings())
    fun stableProviderReference(reference: String): String {
        val normalized = reference.trim()
        return customProviders.value.firstOrNull { provider ->
            provider.name == normalized || provider.ownsIdentity(normalized)
        }?.providerId ?: normalized
    }
}

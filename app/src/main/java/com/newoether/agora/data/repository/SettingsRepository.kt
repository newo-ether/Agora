package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomEndpointResolution
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.CustomProviderIdentityMigration
import com.newoether.agora.data.DEFAULT_LOCAL_INFERENCE_THREADS
import com.newoether.agora.data.DEFAULT_LOCAL_KV_CACHE_TYPE
import com.newoether.agora.data.DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED
import com.newoether.agora.data.DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.data.ModelContextEdit
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.ProviderCredentials
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.generationRetries
import com.newoether.agora.data.providerCertificates
import com.newoether.agora.data.resolvedWebSearchKeys
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Shared settings owner for ChatViewModel and Settings. Eager state flows support both
 * synchronous snapshots and Compose observation. Cold callers await initial publication.
 */
class SettingsRepository(
    internal val settingsManager: SettingsManager,
    internal val scope: CoroutineScope,
    touchConversationData: suspend (String) -> Unit = {},
) {
    internal val publication = SettingsFlowPublication(scope)
    private val modelPreferences = settingsManager.modelPreferenceStore

    /** Workers must await publication before consulting settings on a cold start. */
    suspend fun awaitInitialLoad() {
        publication.awaitInitialLoad()
    }

    internal val generation = GenerationSettings(settingsManager.generation, publication)
    internal val compaction = CompactionSettings(settingsManager.compaction, publication)
    internal val titles = TitlesSettings(settingsManager.titles, publication)
    internal val images = ImagesSettings(settingsManager.images, publication, scope)
    internal val search = SearchSettings(settingsManager.search, publication)
    internal val webSearch = WebSearchSettings(settingsManager.webSearch, publication, scope)
    internal val tools = ToolsSettings(settingsManager.tools, publication)
    internal val automation = AutomationSettings(settingsManager.automation, publication)
    internal val appearance = AppearanceSettings(settingsManager.appearance, publication)
    internal val proxy = ProxySettings(settingsManager.proxy, publication)
    internal val application = ApplicationSettings(settingsManager.application, publication, scope)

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
    internal val providerEditor = settingsManager.providerEditorStore
    internal val providerCertificates = publication.hot(settingsManager.providerCertificates, emptyMap())
    val availableModels: StateFlow<Map<String, List<String>>> = publication.hot(modelPreferences.availableModels, emptyMap())
    val customModels: StateFlow<Set<String>> = publication.hot(modelPreferences.customModels, emptySet())
    val enabledModels: StateFlow<Set<String>> = publication.hot(modelPreferences.enabledModels, emptySet())
    val modelContextWindows = publication.hot(modelPreferences.modelContextWindows, emptyMap())
    val modelAliases: StateFlow<Map<String, String>> = publication.hot(modelPreferences.modelAliases, emptyMap())
    val modelProviderNames: StateFlow<Map<String, Boolean>> = publication.hot(modelPreferences.modelProviderNames, emptyMap())
    internal val credentials = publication.hot(modelPreferences.credentials, ProviderCredentials())
    val systemPrompts: StateFlow<List<SystemPromptEntry>> = publication.hot(settingsManager.systemPromptStore.systemPrompts, emptyList())
    val activeSystemPromptId: StateFlow<String?> = publication.hot(settingsManager.systemPromptStore.activeSystemPromptId, null)
    val providerBaseUrls: StateFlow<Map<String, String>> = publication.hot(modelPreferences.providerBaseUrls, emptyMap())
    val customEndpointResolutions: StateFlow<Map<String, CustomEndpointResolution>> =
        publication.hot(modelPreferences.customEndpointResolutions, emptyMap())
    val attachmentModes = publication.hot(settingsManager.attachmentStore.modes, com.newoether.agora.data.AttachmentModes())
    val webSearchApiKeys: StateFlow<Map<String, String>> = publication.hot(settingsManager.resolvedWebSearchKeys, emptyMap())
    val imageQuality = publication.hot(settingsManager.imageQuality.settings, com.newoether.agora.data.ImageQualitySettings())
    fun updateImageQuality(mode: String? = null, customMaxLongEdge: Int? = null, customJpegQuality: Int? = null) = scope.launch {
        settingsManager.imageQuality.update(mode, customMaxLongEdge, customJpegQuality)
    }
    val plan = PlanSettings(settingsManager.plan, publication, scope)
    val subagentEnabledModels: StateFlow<Set<String>?> = publication.hot(modelPreferences.subagentEnabledModels, null)
    val subagentRecommendedModel: StateFlow<String?> = publication.hot(modelPreferences.subagentRecommendedModel, null)
    fun addSubagentModels(models: Set<String>) = scope.launch { modelPreferences.addSubagentModels(models) }
    fun removeSubagentModel(model: String) = scope.launch { modelPreferences.removeSubagentModel(model) }
    fun setSubagentRecommendedModel(model: String?) = scope.launch { modelPreferences.saveSubagentRecommendedModel(model) }
    suspend fun getSubagentModelIds(): Set<String> = modelPreferences.subagentModelIds.first()
    val shellDevices: StateFlow<List<ShellDeviceConfig>> = publication.hot(settingsManager.shellDeviceStore.shellDevices, emptyList())
    internal val mcp = McpSettings(settingsManager.mcp, publication, scope)
    val sandboxSharedStorageEnabled: StateFlow<Boolean> =
        sharedStorageFlow()
    val sandboxMirror = sandboxMirrorFlow()
    val generationRetries = publication.hot(settingsManager.generationRetries, com.newoether.agora.api.GenerationRetries())
    internal val conversationEdits = ConversationSettingsEditor(
        settingsManager.conversations, publication, scope, touchConversationData,
    )
    val conversationSettings: StateFlow<Map<String, ConversationSettings>> = conversationEdits.state
    val fontScales = FontScaleSettings(settingsManager, scope, publication)
    val codeBlockFontSizeSp: StateFlow<Int> = codeBlockFontSizeSpFlow()
    val sidebarWidthDp: StateFlow<Int> = sidebarWidthDpFlow()
    internal val notifications = NotificationSettings(settingsManager, scope, publication)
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

    private val selectionWrites = SettingWrites(scope)

    fun setSelectedModel(model: String) {
        selectionWrites.enqueue { modelPreferences.saveSelectedModel(model) }
    }

    fun setEnabledModels(models: Set<String>) {
        val requested = models.toSet()
        selectionWrites.enqueue { modelPreferences.saveEnabledModels(requested, selectFallback = true) }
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

    // Shell devices
    fun setShellDeviceEnabled(deviceId: String, enabled: Boolean, onResult: (Boolean) -> Unit) =
        persistShellDeviceEnabled(deviceId, enabled, onResult)
    fun removeShellDevice(deviceId: String) = scope.launch { settingsManager.shellDeviceStore.remove(deviceId) }

    // ── Simple setting toggles ────────────────────────────────
    fun setAttachmentMode(type: String, link: Boolean) = scope.launch { settingsManager.attachmentStore.save(type, link) }

    fun setSandboxSharedStorageEnabled(enabled: Boolean) = saveSharedStorageSetting(enabled)
    fun addShellDevice(device: ShellDeviceConfig, onResult: (Boolean) -> Unit = {}, onError: (Exception) -> Unit = { onResult(false) }) =
        persistShellDevice(device, creating = true, onResult, onError)
    fun updateShellDevice(device: ShellDeviceConfig, onResult: (Boolean) -> Unit = {}, onError: (Exception) -> Unit = { onResult(false) }) =
        persistShellDevice(device, creating = false, onResult, onError)

    // ── Derived lookups ─────────────────────────────────────────
    /** Resolves the currently-active cleartext API key for [provider], or `null`. */
    fun resolveActiveKey(provider: String): String? =
        credentials.value.activeKey(provider)

    /** Resolve the active ID and owner from one disk revision, including at cold start. */
    suspend fun awaitActiveKey(provider: String): String? =
        modelPreferences.credentials.first().activeKey(provider)

    // Suspending accessors preserve DataStore ordering before the eager flows publish.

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
    suspend fun updateStoredModelAlias(modelId: String, alias: String) =
        modelPreferences.updateModelAlias(modelId, alias)
    suspend fun synchronizeLocalModelAliases(aliases: Map<String, String>) =
        modelPreferences.synchronizeLocalModelAliases(aliases)
    suspend fun saveLastModelsFetchFingerprint(fingerprint: String) = modelPreferences.saveLastModelsFetchFingerprint(fingerprint)
    suspend fun saveLocalChatModels(models: List<LocalChatModelConfig>) = modelPreferences.saveLocalChatModels(models)
    fun setLocalModelIdleRetentionMinutes(minutes: Int) = scope.launch {
        modelPreferences.saveLocalModelIdleRetentionMinutes(minutes)
    }
    fun setLocalLowContextModeEnabled(enabled: Boolean) = scope.launch {
        modelPreferences.saveLocalLowContextModeEnabled(enabled)
    }
    fun setLocalInferenceThreads(threads: Int) = scope.launch { settingsManager.localInferenceStore.saveInferenceThreads(threads) }
    fun setLocalKvCacheType(type: String) = scope.launch { settingsManager.localInferenceStore.saveKvCacheType(type) }

    val phoneUseStore = settingsManager.phoneUse
    val phoneUse = publication.hot(phoneUseStore.values, com.newoether.agora.phone.PhoneUseSettings())
    fun stableProviderReference(reference: String): String {
        val normalized = reference.trim()
        return customProviders.value.firstOrNull { provider ->
            provider.name == normalized || provider.ownsIdentity(normalized)
        }?.providerId ?: normalized
    }
}

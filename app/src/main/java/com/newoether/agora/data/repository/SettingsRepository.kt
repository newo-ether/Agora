package com.newoether.agora.data.repository

import com.newoether.agora.data.ApiKeyEntry
import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.CustomEndpointResolution
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.CustomProviderIdentityMigration
import com.newoether.agora.data.CustomProviderNamePolicy
import com.newoether.agora.data.DEFAULT_LOCAL_INFERENCE_THREADS
import com.newoether.agora.data.DEFAULT_LOCAL_KV_CACHE_TYPE
import com.newoether.agora.data.DEFAULT_LOCAL_LOW_CONTEXT_MODE_ENABLED
import com.newoether.agora.data.DEFAULT_LOCAL_MODEL_IDLE_RETENTION_MINUTES
import com.newoether.agora.data.LocalChatModelConfig
import com.newoether.agora.data.McpServerConfig
import com.newoether.agora.data.ModelContextEdit
import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.ProviderEditorDraft
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.data.SystemPromptEntry
import com.newoether.agora.data.generationRetries
import com.newoether.agora.data.providerCertificates
import com.newoether.agora.data.resolvedWebSearchKeys
import com.newoether.agora.model.ModelId
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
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
    val mcpToolsEnabled: StateFlow<Boolean> = mcpToolsEnabledFlow()
    val mcpServers: StateFlow<List<McpServerConfig>> = publication.hot(settingsManager.mcp.mcpServers, emptyList())
    val sandboxSharedStorageEnabled: StateFlow<Boolean> =
        sharedStorageFlow()
    val sandboxMirror = sandboxMirrorFlow()
    val generationRetries = publication.hot(settingsManager.generationRetries, com.newoether.agora.api.GenerationRetries())
    val conversationSettings: StateFlow<Map<String, ConversationSettings>> = publication.conversationSettings(settingsManager, conversationSettingsState)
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
    fun setProviderBaseUrl(provider: String, url: String) = scope.launch {
        settingsManager.modelPreferenceStore.saveCustomEndpointResolution(provider, null)
        modelPreferences.saveProviderBaseUrl(provider, url)
    }

    fun setAttachmentMode(type: String, link: Boolean) = scope.launch { settingsManager.attachmentStore.save(type, link) }

    fun setSandboxSharedStorageEnabled(enabled: Boolean) = saveSharedStorageSetting(enabled)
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

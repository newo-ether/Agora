package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.CustomProviderIdentityMigration
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.data.generationRetries
import com.newoether.agora.data.resolvedWebSearchKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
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
    internal val modelStore = settingsManager.modelPreferenceStore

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

    internal val providers = ProviderSettings(
        settingsManager.providerListStore, settingsManager.providerCatalog, publication, scope,
    )
    suspend fun materializeProviderList() = settingsManager.providerListStore.materialize()
    internal val providerCatalog = settingsManager.providerCatalog
    internal val providerEditor = settingsManager.providerEditorStore
    internal val models = ModelSettings(modelStore, providers, publication, scope)
    internal val prompts = SystemPromptSettings(settingsManager.systemPromptStore, publication, scope)
    val attachmentModes = publication.hot(settingsManager.attachmentStore.modes, com.newoether.agora.data.AttachmentModes())
    val webSearchApiKeys: StateFlow<Map<String, String>> = publication.hot(settingsManager.resolvedWebSearchKeys, emptyMap())
    val imageQuality = publication.hot(settingsManager.imageQuality.settings, com.newoether.agora.data.ImageQualitySettings())
    fun updateImageQuality(mode: String? = null, customMaxLongEdge: Int? = null, customJpegQuality: Int? = null) = scope.launch {
        settingsManager.imageQuality.update(mode, customMaxLongEdge, customJpegQuality)
    }
    val plan = PlanSettings(settingsManager.plan, publication, scope)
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
    internal val localModels = LocalModelSettings(settingsManager.localInferenceStore, publication, scope)

    private val backup = settingsManager.backupPreferenceStore
    val autoBackupEnabled = publication.hot(backup.autoBackupEnabled, true)
    val autoBackupPeriodHours = publication.hot(backup.autoBackupPeriodHours, SettingsBackupPreferenceStore.DEFAULT_PERIOD_HOURS)
    val autoBackupCategories = publication.hot(backup.autoBackupCategories, SettingsBackupPreferenceStore.DEFAULT_CATEGORIES)
    val autoBackupDirectory = publication.hot(backup.autoBackupDirectory, SettingsBackupPreferenceStore.DEFAULT_DIRECTORY)
    val autoDeleteEnabled = publication.hot(backup.autoDeleteEnabled, true)
    val autoBackupMaxCount = publication.hot(backup.autoBackupMaxCount, SettingsBackupPreferenceStore.DEFAULT_MAX_COUNT)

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

    internal suspend fun normalizeCustomProviderIdentities(): List<CustomProviderIdentityMigration> =
        modelStore.normalizeCustomProviderIdentities()

    internal suspend fun clearLegacyCustomProviderNames(
        completed: List<CustomProviderIdentityMigration>,
    ) = settingsManager.modelPreferenceStore.clearLegacyCustomProviderNames(completed)

    val phoneUseStore = settingsManager.phoneUse
    val phoneUse = publication.hot(phoneUseStore.values, com.newoether.agora.phone.PhoneUseSettings())
}

package com.newoether.agora.data.repository

import com.newoether.agora.data.ConversationSettings
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.data.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/**
 * Shared settings owner for ChatViewModel and Settings. Eager state flows support both
 * synchronous snapshots and Compose observation. Cold callers await initial publication.
 */
class SettingsRepository(
    settingsManager: SettingsManager,
    scope: CoroutineScope,
    touchConversationData: suspend (String) -> Unit = {},
) {
    private val publication = SettingsFlowPublication(scope)

    /** Workers must await publication before consulting settings on a cold start. */
    suspend fun awaitInitialLoad() {
        publication.awaitInitialLoad()
    }

    internal val generation = GenerationSettings(settingsManager.generation, publication, scope)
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
    internal val models = ModelSettings(settingsManager.modelPreferenceStore, providers, publication, scope)
    internal val prompts = SystemPromptSettings(settingsManager.systemPromptStore, publication, scope)
    internal val attachments = AttachmentSettings(
        settingsManager.attachmentStore, settingsManager.imageQuality, publication, scope,
    )
    internal val plan = PlanSettings(settingsManager.plan, publication)
    internal val shell = ShellDeviceSettings(settingsManager.tools.shell, publication, scope)
    internal val mcp = McpSettings(settingsManager.tools.mcp, publication, scope)
    internal val conversationEdits = ConversationSettingsEditor(
        settingsManager.conversations, publication, scope, touchConversationData,
    )
    val conversationSettings: StateFlow<Map<String, ConversationSettings>> = conversationEdits.state
    val fontScales = FontScaleSettings(settingsManager, scope, publication)
    internal val notifications = NotificationSettings(settingsManager, scope, publication)
    internal val localModels = LocalModelSettings(settingsManager.localInferenceStore, publication, scope)

    internal val backup = publication.hot(settingsManager.backupPreferenceStore.state, SettingsBackupPreferenceStore.defaults)

    val phoneUseStore = settingsManager.phoneUse
    val phoneUse = publication.hot(phoneUseStore.values, com.newoether.agora.phone.PhoneUseSettings())
}

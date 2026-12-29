package com.newoether.agora.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import java.util.Locale
import kotlinx.serialization.json.Json

// Inspect the original store before another migration can seed a new installation.
internal val settingsMigrations = listOf(backupCountMigration, modelProviderNamesMigration, toolCallDisplayModeMigration)

internal val Context.dataStore by preferencesDataStore(
    name = "settings",
    produceMigrations = { settingsMigrations },
)

class SettingsManager(internal val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    internal val modelPreferenceStore = SettingsModelPreferenceStore(context.dataStore, json)
    internal val backupPreferenceStore = SettingsBackupPreferenceStore(context.dataStore)
    internal val systemPromptStore = SettingsSystemPromptStore(context.dataStore, json)
    internal val toolArchive = ToolArchiveStore(context.dataStore, json)
    internal val shellDeviceStore = SettingsShellDeviceStore(context.dataStore, json)
    internal val attachmentStore = SettingsAttachmentStore(context.dataStore)
    internal val localInferenceStore = SettingsLocalInferenceStore(context.dataStore, json) { context.filesDir }
    internal val providerListStore = ProviderListStore(context.dataStore, json)
    internal val providerCatalog = ProviderCatalogStore(context.dataStore, json)
    internal val providerEditorStore = ProviderEditorStore(context.dataStore, json, providerListStore)

    internal val generation = GenerationPreferences(context.dataStore)
    internal val compaction = CompactionPreferences(context.dataStore)
    internal val titles = TitlesPreferences(context.dataStore)
    internal val images = ImagesPreferences(context.dataStore)
    internal val search = SearchPreferences(context.dataStore, json) { context.filesDir }
    internal val webSearch = WebSearchPreferences(context.dataStore, json)
    internal val tools = ToolsPreferences(context.dataStore)
    internal val automation = AutomationPreferences(context.dataStore)
    internal val mcp = McpPreferences(context.dataStore, json)
    internal val appearance = AppearancePreferences(context.dataStore)
    internal val proxy = ProxyPreferences(context.dataStore)
    internal val application = ApplicationPreferences(context)

    val imageQuality = ImageQualitySettingsStore(context.dataStore)
    val speechRecognition = SpeechRecognitionSettingsStore(context.dataStore)
    val textToSpeech = TextToSpeechSettingsStore(context.dataStore)
    internal val conversations = ConversationPreferences(context.dataStore, json)
    val phoneUse = com.newoether.agora.phone.PhoneUseSettingsStore(context.dataStore)

    val plan = PlanPreferences(context)

    suspend fun initializeFirstInstallDefaults(
        locale: Locale = Locale.getDefault(),
        now: Long = System.currentTimeMillis()
    ) = systemPromptStore.initialize(locale, now)

    /**
     * Clears only settings that are portable across devices. Secrets, conversation-scoped
     * overrides, local model files, sandbox state, onboarding/rating metadata, and auto-backup
     * configuration are deliberately outside this reset boundary.
     *
     * Composite portable records (remote embedding models, shell devices, MCP servers, and the
     * custom font) are rebuilt separately by the importer so device-local records and credentials
     * can be retained or cleared according to their own import category.
     */
    suspend fun resetPortableSettingsForImport() {
        application.mirrorAppLanguage("system")
        context.dataStore.edit { prefs ->
            clearPortableSettings(prefs)
        }
    }
}

package com.newoether.agora.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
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
    internal val shellDeviceStore = SettingsShellDeviceStore(context.dataStore, json)
    internal val attachmentStore = SettingsAttachmentStore(context.dataStore)
    internal val localInferenceStore = SettingsLocalInferenceStore(context.dataStore)
    internal val providerListStore = ProviderListStore(context.dataStore, json)
    internal val providerEditorStore = ProviderEditorStore(context.dataStore, json, providerListStore)

    internal val generation = GenerationPreferences(context.dataStore)
    internal val compaction = CompactionPreferences(context.dataStore)
    internal val titles = TitlesPreferences(context.dataStore)
    internal val images = ImagesPreferences(context.dataStore)
    internal val search = SearchPreferences(context.dataStore, json)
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
    val conversationSettings: Flow<Map<String, ConversationSettings>> =
        context.dataStore.data.map { preferences -> decodeConversationSettings(preferences, json) }
    val phoneUse = com.newoether.agora.phone.PhoneUseSettingsStore(context.dataStore)

    val plan = PlanPreferences(context)

    suspend fun initializeFirstInstallDefaults(
        locale: Locale = Locale.getDefault(),
        now: Long = System.currentTimeMillis()
    ) = systemPromptStore.initialize(locale, now)

    suspend fun saveConversationSettings(
        conversationId: String,
        settings: ConversationSettings?,
    ): Map<String, ConversationSettings> {
        var updated: Map<String, ConversationSettings> = emptyMap()
        context.dataStore.edit { prefs ->
            val map = decodeConversationSettings(prefs, json).toMutableMap()
            if (settings == null || settings.isAllNull()) map.remove(conversationId)
            else map[conversationId] = settings.normalizedServiceTier()
            updated = map.toMap()
            prefs[CONVERSATION_SETTINGS_JSON] = json.encodeToString(map)
        }
        return updated
    }
    suspend fun saveConversationSettingsMap(settings: Map<String, ConversationSettings>) {
        val nonEmpty = settings.filterValues { !it.isAllNull() }
            .mapValues { (_, value) -> value.normalizedServiceTier() }
        context.dataStore.edit { prefs ->
            if (nonEmpty.isEmpty()) {
                prefs.remove(CONVERSATION_SETTINGS_JSON)
            } else {
                prefs[CONVERSATION_SETTINGS_JSON] = json.encodeToString(nonEmpty)
            }
        }
    }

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

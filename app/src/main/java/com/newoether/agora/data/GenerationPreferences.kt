package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.model.ContextBudget
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.ThinkingLevels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

internal class GenerationPreferences(private val store: DataStore<Preferences>) {
    val retries = store.data.map { it.retryOptions() }.distinctUntilChanged()

    /** Apply each gesture to the committed set. A second selection may precede publication of the first. */
    suspend fun editRetries(change: (GenerationRetries) -> GenerationRetries) {
        store.edit { prefs ->
            val options = change(prefs.retryOptions())
            prefs[GENERATION_RETRY_COUNT] = options.count
            prefs[GENERATION_RETRY_COOLDOWN] = options.cooldownSeconds
            prefs[GENERATION_RETRY_CONDITIONS] = options.conditions.mapTo(mutableSetOf()) { it.id }
        }
    }

    suspend fun restoreRetries(value: JsonElement?) {
        if (value is JsonObject) editRetries { it.withArchivedOptions(value) }
    }

    val maxContextWindow: Flow<Int> = store.data.map { preferences ->
        ContextBudget.normalize(preferences[CONTEXT_TOKEN_BUDGET]?.toIntOrNull() ?: preferences[MAX_CONTEXT_WINDOW]?.toIntOrNull())
    }

    suspend fun saveMaxContextWindow(window: Int) {
        store.edit {
            it[CONTEXT_TOKEN_BUDGET] = ContextBudget.normalize(window).toString()
        }
    }

    val visualizeContextRollout: Flow<Boolean> = store.data.map { it[VISUALIZE_CONTEXT_ROLLOUT] ?: false }

    suspend fun saveVisualizeContextRollout(enabled: Boolean) {
        store.edit { it[VISUALIZE_CONTEXT_ROLLOUT] = enabled }
    }

    val codeExecutionEnabled: Flow<Boolean> = store.data.map { it[CODE_EXECUTION_ENABLED] ?: false }

    suspend fun saveCodeExecutionEnabled(enabled: Boolean) {
        store.edit { it[CODE_EXECUTION_ENABLED] = enabled }
    }

    val googleSearchEnabled: Flow<Boolean> = store.data.map { it[GOOGLE_SEARCH_ENABLED] ?: false }

    suspend fun saveGoogleSearchEnabled(enabled: Boolean) {
        store.edit { it[GOOGLE_SEARCH_ENABLED] = enabled }
    }

    val thinkingEnabled: Flow<Boolean> = store.data.map { it[THINKING_ENABLED] ?: true }

    suspend fun saveThinkingEnabled(enabled: Boolean) {
        store.edit { it[THINKING_ENABLED] = enabled }
    }

    val replayReasoningInHistory: Flow<Boolean> = store.data.map { it[REPLAY_REASONING_IN_HISTORY] ?: false }

    suspend fun saveReplayReasoningInHistory(enabled: Boolean) =
        store.edit { it[REPLAY_REASONING_IN_HISTORY] = enabled }

    val thinkingLevel: Flow<String> = store.data.map { ThinkingLevels.normalize(it[THINKING_LEVEL]) }

    suspend fun saveThinkingLevel(level: String) {
        store.edit { it[THINKING_LEVEL] = ThinkingLevels.normalize(level) }
    }

    val thinkingBudgetEnabled: Flow<Boolean> = store.data.map { pref ->
        pref[THINKING_BUDGET_ENABLED] ?: (ThinkingLevels.legacyBudgetTokens(pref[THINKING_LEVEL]) != null)
    }

    suspend fun saveThinkingBudgetEnabled(enabled: Boolean) {
        store.edit { it[THINKING_BUDGET_ENABLED] = enabled }
    }

    val thinkingBudgetTokens: Flow<Int> = store.data.map { pref ->
        pref[THINKING_BUDGET_TOKENS]
            ?: ThinkingLevels.legacyBudgetTokens(pref[THINKING_LEVEL])
            ?: ThinkingLevels.DefaultBudgetTokens
    }

    suspend fun saveThinkingBudgetTokens(tokens: Int) {
        store.edit { it[THINKING_BUDGET_TOKENS] = tokens.coerceAtLeast(1) }
    }

    val openAiServiceTierEnabled: Flow<Boolean> =
        store.data.map { it[OPENAI_SERVICE_TIER_ENABLED] ?: false }

    suspend fun saveOpenAiServiceTierEnabled(enabled: Boolean) {
        store.edit { it[OPENAI_SERVICE_TIER_ENABLED] = enabled }
    }

    val openAiServiceTier: Flow<String> = store.data.map { pref ->
        OpenAiServiceTiers.normalize(pref[OPENAI_SERVICE_TIER])
    }

    suspend fun saveOpenAiServiceTier(tier: String) {
        store.edit {
            it[OPENAI_SERVICE_TIER] = OpenAiServiceTiers.normalize(tier)
        }
    }

    val openAiResponsesApiEnabled: Flow<Boolean> = store.data.map { it[OPENAI_RESPONSES_API_ENABLED] ?: false }

    suspend fun saveOpenAiResponsesApiEnabled(enabled: Boolean) {
        store.edit { it[OPENAI_RESPONSES_API_ENABLED] = enabled }
    }

    val defaultTemperature: Flow<Float?> = store.data.map { it[DEFAULT_TEMPERATURE]?.toFloatOrNull() }

    suspend fun saveDefaultTemperature(value: Float?) {
        store.edit { prefs ->
            if (value == null) prefs.remove(DEFAULT_TEMPERATURE) else prefs[DEFAULT_TEMPERATURE] = value.toString()
        }
    }

    val defaultMaxTokens: Flow<Int?> = store.data.map { it[DEFAULT_MAX_TOKENS] }

    suspend fun saveDefaultMaxTokens(value: Int?) {
        store.edit { prefs ->
            if (value == null) prefs.remove(DEFAULT_MAX_TOKENS) else prefs[DEFAULT_MAX_TOKENS] = value
        }
    }

    val defaultTopP: Flow<Float?> = store.data.map { it[DEFAULT_TOP_P]?.toFloatOrNull() }

    suspend fun saveDefaultTopP(value: Float?) {
        store.edit { prefs ->
            if (value == null) prefs.remove(DEFAULT_TOP_P) else prefs[DEFAULT_TOP_P] = value.toString()
        }
    }

    val defaultFrequencyPenalty: Flow<Float?> = store.data.map { it[DEFAULT_FREQUENCY_PENALTY]?.toFloatOrNull() }

    suspend fun saveDefaultFrequencyPenalty(value: Float?) {
        store.edit { prefs ->
            if (value == null) prefs.remove(DEFAULT_FREQUENCY_PENALTY) else prefs[DEFAULT_FREQUENCY_PENALTY] = value.toString()
        }
    }

    val defaultPresencePenalty: Flow<Float?> = store.data.map { it[DEFAULT_PRESENCE_PENALTY]?.toFloatOrNull() }

    suspend fun saveDefaultPresencePenalty(value: Float?) {
        store.edit { prefs ->
            if (value == null) prefs.remove(DEFAULT_PRESENCE_PENALTY) else prefs[DEFAULT_PRESENCE_PENALTY] = value.toString()
        }
    }
}

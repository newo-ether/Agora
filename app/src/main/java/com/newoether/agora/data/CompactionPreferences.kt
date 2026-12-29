package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class CompactionPreferences(private val store: DataStore<Preferences>) {
    val contextCompactEnabled: Flow<Boolean> = store.data.map {
        it[CONTEXT_COMPACT_ENABLED] ?: DEFAULT_CONTEXT_COMPACT_ENABLED
    }

    suspend fun saveContextCompactEnabled(enabled: Boolean) {
        store.edit { it[CONTEXT_COMPACT_ENABLED] = enabled }
    }

    val contextCompactModel: Flow<String?> = store.data.map { it[CONTEXT_COMPACT_MODEL] }

    suspend fun saveContextCompactModel(model: String?) {
        store.edit { prefs ->
            if (model == null) prefs.remove(CONTEXT_COMPACT_MODEL) else prefs[CONTEXT_COMPACT_MODEL] = model
        }
    }

    val contextCompactPrompt: Flow<String> = store.data.map { pref ->
        pref[CONTEXT_COMPACT_PROMPT]?.takeIf { it.isNotBlank() } ?: BuiltInPrompts.CONTEXT_COMPACT_SYSTEM
    }

    suspend fun saveContextCompactPrompt(prompt: String) {
        store.edit { prefs ->
            if (prompt.isBlank()) prefs.remove(CONTEXT_COMPACT_PROMPT) else prefs[CONTEXT_COMPACT_PROMPT] = prompt
        }
    }

    val contextCompactRetainCount: Flow<Int> = store.data.map {
        it[CONTEXT_COMPACT_RETAIN_COUNT] ?: DEFAULT_CONTEXT_COMPACT_RETAIN_COUNT
    }

    suspend fun saveContextCompactRetainCount(count: Int) {
        require(count >= 0)
        store.edit { it[CONTEXT_COMPACT_RETAIN_COUNT] = count }
    }

    val contextCompactPreserveSystemPrompt: Flow<Boolean> = store.data.map {
        it[CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT]
            ?: DEFAULT_CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT
    }

    suspend fun saveContextCompactPreserveSystemPrompt(enabled: Boolean) {
        store.edit { it[CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT] = enabled }
    }

    val contextCompactThresholdPercent: Flow<Int> = store.data.map {
        it[CONTEXT_COMPACT_THRESHOLD_PERCENT]
            ?.takeIf(CONTEXT_COMPACT_THRESHOLD_PERCENT_RANGE::contains)
            ?: DEFAULT_CONTEXT_COMPACT_THRESHOLD_PERCENT
    }

    suspend fun saveContextCompactThresholdPercent(percent: Int) {
        require(percent in CONTEXT_COMPACT_THRESHOLD_PERCENT_RANGE)
        store.edit { it[CONTEXT_COMPACT_THRESHOLD_PERCENT] = percent }
    }
}

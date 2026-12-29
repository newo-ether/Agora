package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class TitlesPreferences(private val store: DataStore<Preferences>) {
    val titleGenerationEnabled: Flow<Boolean> = store.data.map { it[TITLE_GENERATION_ENABLED] ?: true }

    suspend fun saveTitleGenerationEnabled(enabled: Boolean) {
        store.edit { it[TITLE_GENERATION_ENABLED] = enabled }
    }

    val titleGenerationModel: Flow<String?> = store.data.map { it[TITLE_GENERATION_MODEL] }

    suspend fun saveTitleGenerationModel(model: String?) {
        store.edit {
            if (model == null) it.remove(TITLE_GENERATION_MODEL)
            else it[TITLE_GENERATION_MODEL] = model
        }
    }

    val titleGenerationPrompt: Flow<String> = store.data.map { pref ->
        pref[TITLE_GENERATION_PROMPT]?.takeIf { it.isNotBlank() } ?: BuiltInPrompts.TITLE_GENERATION_SYSTEM
    }

    suspend fun saveTitleGenerationPrompt(prompt: String) {
        store.edit {
            if (prompt.isBlank()) it.remove(TITLE_GENERATION_PROMPT)
            else it[TITLE_GENERATION_PROMPT] = prompt
        }
    }

    val titleGenerationNotificationsEnabled: Flow<Boolean> = store.data.map { it[TITLE_GENERATION_NOTIFICATIONS_ENABLED] ?: false }

    suspend fun saveTitleGenerationNotificationsEnabled(enabled: Boolean) {
        store.edit { it[TITLE_GENERATION_NOTIFICATIONS_ENABLED] = enabled }
    }
}

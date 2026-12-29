package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class ImagesPreferences(private val store: DataStore<Preferences>) {
    val imageTranscriptionEnabled: Flow<Boolean> = store.data.map { it[IMAGE_TRANSCRIPTION_ENABLED] ?: false }

    suspend fun saveImageTranscriptionEnabled(enabled: Boolean) {
        store.edit { it[IMAGE_TRANSCRIPTION_ENABLED] = enabled }
    }

    val imageTranscriptionEnabledModels: Flow<Set<String>> = store.data.map { it[IMAGE_TRANSCRIPTION_ENABLED_MODELS] ?: emptySet() }

    suspend fun saveImageTranscriptionEnabledModels(models: Set<String>) =
        store.edit { it[IMAGE_TRANSCRIPTION_ENABLED_MODELS] = models }

    suspend fun addTranscriptionModels(models: Set<String>) {
        store.edit { prefs ->
            val current = prefs[IMAGE_TRANSCRIPTION_ENABLED_MODELS].orEmpty()
            prefs[IMAGE_TRANSCRIPTION_ENABLED_MODELS] = current + models
        }
    }

    suspend fun removeTranscriptionModel(model: String) {
        store.edit { prefs ->
            val current = prefs[IMAGE_TRANSCRIPTION_ENABLED_MODELS].orEmpty()
            prefs[IMAGE_TRANSCRIPTION_ENABLED_MODELS] = current - model
        }
    }

    val imageTranscriptionModel: Flow<String?> = store.data.map { it[IMAGE_TRANSCRIPTION_MODEL] }

    suspend fun saveImageTranscriptionModel(model: String?) {
        store.edit {
            if (model == null) it.remove(IMAGE_TRANSCRIPTION_MODEL)
            else it[IMAGE_TRANSCRIPTION_MODEL] = model
        }
    }

    val imageTranscriptionBatchSize: Flow<Int> = store.data.map { it[IMAGE_TRANSCRIPTION_BATCH_SIZE] ?: 3 }

    suspend fun saveImageTranscriptionBatchSize(size: Int) {
        store.edit { it[IMAGE_TRANSCRIPTION_BATCH_SIZE] = size.coerceIn(1, 10) }
    }

    val imageTranscriptionPrompt: Flow<String> = store.data.map { pref ->
        pref[IMAGE_TRANSCRIPTION_PROMPT]?.takeIf { it.isNotBlank() } ?: BuiltInPrompts.IMAGE_TRANSCRIPTION_USER
    }

    suspend fun saveImageTranscriptionPrompt(prompt: String) {
        store.edit {
            if (prompt.isBlank()) it.remove(IMAGE_TRANSCRIPTION_PROMPT)
            else it[IMAGE_TRANSCRIPTION_PROMPT] = prompt
        }
    }

    val imageGenEnabled: Flow<Boolean> = store.data.map { it[IMAGE_GEN_ENABLED] ?: false }

    suspend fun saveImageGenEnabled(enabled: Boolean) {
        store.edit { it[IMAGE_GEN_ENABLED] = enabled }
    }

    // Selected image model "Provider:modelId" (null = none chosen). Creds reused from that provider.
    val imageGenModel: Flow<String?> = store.data.map { it[IMAGE_GEN_MODEL] }

    suspend fun saveImageGenModel(model: String?) {
        store.edit {
            if (model == null) it.remove(IMAGE_GEN_MODEL) else it[IMAGE_GEN_MODEL] = model
        }
    }

    val imageGenSize: Flow<String> = store.data.map { it[IMAGE_GEN_SIZE] ?: "1024x1024" }

    suspend fun saveImageGenSize(size: String) {
        store.edit { it[IMAGE_GEN_SIZE] = size }
    }
}

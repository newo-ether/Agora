package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Frozen snapshot of the Hindsight memory backend settings. */
data class HindsightMemorySettings(
    val enabled: Boolean = false,
    val config: HindsightMemoryConfig = HindsightMemoryConfig(baseUrl = "", bankId = ""),
)

/**
 * Hindsight memory backend settings. They live beside [McpToolsSettings] as [SettingsManager]
 * extensions to respect the source size budget of the settings classes.
 */

val SettingsManager.hindsightMemoryEnabled: Flow<Boolean>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_ENABLED] ?: false }

val SettingsManager.hindsightMemoryBaseUrl: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_BASE_URL].orEmpty() }

val SettingsManager.hindsightMemoryBankId: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_BANK_ID].orEmpty() }

val SettingsManager.hindsightMemoryApiKey: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_API_KEY].orEmpty() }

val SettingsManager.hindsightMemorySettings: Flow<HindsightMemorySettings>
    get() = combine(
        hindsightMemoryEnabled, hindsightMemoryBaseUrl, hindsightMemoryBankId, hindsightMemoryApiKey,
    ) { enabled, baseUrl, bankId, apiKey ->
        HindsightMemorySettings(enabled, HindsightMemoryConfig(baseUrl, bankId, apiKey))
    }

suspend fun SettingsManager.saveHindsightMemoryEnabled(enabled: Boolean) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_ENABLED] = enabled }
}

suspend fun SettingsManager.saveHindsightMemoryBaseUrl(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_BASE_URL] = value }
}

suspend fun SettingsManager.saveHindsightMemoryBankId(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_BANK_ID] = value }
}

suspend fun SettingsManager.saveHindsightMemoryApiKey(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_API_KEY] = value }
}

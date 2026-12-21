package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** Frozen snapshot of the Hindsight memory backend settings. */
data class HindsightMemorySettings(
    val enabled: Boolean = false,
    val config: HindsightMemoryConfig = HindsightMemoryConfig(baseUrl = "", bankId = ""),
    val projectName: String = HindsightScope.DEFAULT_PROJECT_NAME,
    val scoping: String = HindsightScope.PER_PROJECT_TAGGED,
    val globalScopeEnabled: Boolean = false,
    val autoRecallEnabled: Boolean = true,
    val recallBudget: String = HindsightScope.DEFAULT_RECALL_BUDGET,
    val recallMaxTokens: Int = 1024,
    val recallContextTurns: Int = 1,
    val recallMaxQueryChars: Int = 800,
    val autoRetainEnabled: Boolean = true,
    val retainEveryNTurns: Int = 3,
    val retainMode: String = HindsightScope.RETAIN_MODE_FULL_SESSION,
    val conversationTags: List<String> = emptyList(),
    val mentalModelsEnabled: Boolean = false,
    val recallTimeoutMs: Long = 30_000L,
    val retainTimeoutMs: Long = 60_000L,
    val reflectTimeoutMs: Long = 120_000L,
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

val SettingsManager.hindsightMemoryProjectName: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_PROJECT_NAME].orEmpty() }

val SettingsManager.hindsightMemoryScoping: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_SCOPING].orEmpty() }

val SettingsManager.hindsightMemoryGlobalScope: Flow<Boolean>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_GLOBAL_SCOPE] ?: false }

val SettingsManager.hindsightMemoryAutoRecall: Flow<Boolean>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_AUTO_RECALL] ?: true }

val SettingsManager.hindsightMemoryRecallBudget: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RECALL_BUDGET].orEmpty() }

val SettingsManager.hindsightMemoryRecallMaxTokens: Flow<Int>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RECALL_MAX_TOKENS] ?: 1024 }

val SettingsManager.hindsightMemoryRecallContextTurns: Flow<Int>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RECALL_CONTEXT_TURNS] ?: 1 }

val SettingsManager.hindsightMemoryRecallMaxQueryChars: Flow<Int>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RECALL_MAX_QUERY_CHARS] ?: 800 }

val SettingsManager.hindsightMemoryAutoRetain: Flow<Boolean>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_AUTO_RETAIN] ?: true }

val SettingsManager.hindsightMemoryRetainEveryNTurns: Flow<Int>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RETAIN_EVERY_N_TURNS] ?: 3 }

val SettingsManager.hindsightMemoryRetainMode: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RETAIN_MODE].orEmpty() }

val SettingsManager.hindsightMemoryConversationTags: Flow<String>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_CONVERSATION_TAGS].orEmpty() }

val SettingsManager.hindsightMemoryMentalModels: Flow<Boolean>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_MENTAL_MODELS] ?: false }

val SettingsManager.hindsightMemoryRecallTimeoutMs: Flow<Long>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RECALL_TIMEOUT_MS] ?: 30_000L }

val SettingsManager.hindsightMemoryRetainTimeoutMs: Flow<Long>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_RETAIN_TIMEOUT_MS] ?: 60_000L }

val SettingsManager.hindsightMemoryReflectTimeoutMs: Flow<Long>
    get() = context.dataStore.data.map { it[HINDSIGHT_MEMORY_REFLECT_TIMEOUT_MS] ?: 120_000L }

val SettingsManager.hindsightMemorySettings: Flow<HindsightMemorySettings>
    get() = combine(
        listOf<Flow<Any?>>(
            hindsightMemoryEnabled, hindsightMemoryBaseUrl, hindsightMemoryBankId, hindsightMemoryApiKey,
            hindsightMemoryProjectName, hindsightMemoryScoping, hindsightMemoryGlobalScope,
            hindsightMemoryAutoRecall, hindsightMemoryRecallBudget, hindsightMemoryRecallMaxTokens,
            hindsightMemoryRecallContextTurns, hindsightMemoryRecallMaxQueryChars,
            hindsightMemoryAutoRetain, hindsightMemoryRetainEveryNTurns, hindsightMemoryRetainMode,
            hindsightMemoryConversationTags, hindsightMemoryMentalModels,
            hindsightMemoryRecallTimeoutMs, hindsightMemoryRetainTimeoutMs, hindsightMemoryReflectTimeoutMs,
        )
    ) { values ->
        val defaults = HindsightMemorySettings()
        HindsightMemorySettings(
            enabled = values[0] as Boolean,
            config = HindsightMemoryConfig(values[1] as String, values[2] as String, values[3] as String),
            projectName = values[4] as String,
            scoping = values[5] as String,
            globalScopeEnabled = values[6] as Boolean,
            autoRecallEnabled = values[7] as Boolean,
            recallBudget = values[8] as String,
            recallMaxTokens = values[9] as Int,
            recallContextTurns = values[10] as Int,
            recallMaxQueryChars = values[11] as Int,
            autoRetainEnabled = values[12] as Boolean,
            retainEveryNTurns = values[13] as Int,
            retainMode = values[14] as String,
            conversationTags = HindsightScope.parseTags(values[15] as String),
            mentalModelsEnabled = values[16] as Boolean,
            recallTimeoutMs = values[17] as Long,
            retainTimeoutMs = values[18] as Long,
            reflectTimeoutMs = values[19] as Long,
        ).sanitized(defaults)
    }

private fun HindsightMemorySettings.sanitized(defaults: HindsightMemorySettings) = copy(
    projectName = HindsightScope.projectName(projectName),
    scoping = HindsightScope.scoping(scoping),
    recallBudget = HindsightScope.recallBudget(recallBudget),
    recallMaxTokens = recallMaxTokens.takeIf { it > 0 } ?: defaults.recallMaxTokens,
    recallContextTurns = recallContextTurns.takeIf { it > 0 } ?: defaults.recallContextTurns,
    recallMaxQueryChars = recallMaxQueryChars.takeIf { it > 0 } ?: defaults.recallMaxQueryChars,
    retainEveryNTurns = retainEveryNTurns.takeIf { it > 0 } ?: defaults.retainEveryNTurns,
    retainMode = HindsightScope.retainMode(retainMode),
    conversationTags = conversationTags.filter { it.isNotBlank() }.distinct(),
    recallTimeoutMs = recallTimeoutMs.takeIf { it > 0 } ?: defaults.recallTimeoutMs,
    retainTimeoutMs = retainTimeoutMs.takeIf { it > 0 } ?: defaults.retainTimeoutMs,
    reflectTimeoutMs = reflectTimeoutMs.takeIf { it > 0 } ?: defaults.reflectTimeoutMs,
)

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

suspend fun SettingsManager.saveHindsightMemoryProjectName(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_PROJECT_NAME] = value }
}

suspend fun SettingsManager.saveHindsightMemoryScoping(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_SCOPING] = value }
}

suspend fun SettingsManager.saveHindsightMemoryGlobalScope(enabled: Boolean) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_GLOBAL_SCOPE] = enabled }
}

suspend fun SettingsManager.saveHindsightMemoryAutoRecall(enabled: Boolean) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_AUTO_RECALL] = enabled }
}

suspend fun SettingsManager.saveHindsightMemoryRecallBudget(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RECALL_BUDGET] = value }
}

suspend fun SettingsManager.saveHindsightMemoryRecallMaxTokens(value: Int) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RECALL_MAX_TOKENS] = value }
}

suspend fun SettingsManager.saveHindsightMemoryRecallContextTurns(value: Int) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RECALL_CONTEXT_TURNS] = value }
}

suspend fun SettingsManager.saveHindsightMemoryRecallMaxQueryChars(value: Int) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RECALL_MAX_QUERY_CHARS] = value }
}

suspend fun SettingsManager.saveHindsightMemoryAutoRetain(enabled: Boolean) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_AUTO_RETAIN] = enabled }
}

suspend fun SettingsManager.saveHindsightMemoryRetainEveryNTurns(value: Int) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RETAIN_EVERY_N_TURNS] = value }
}

suspend fun SettingsManager.saveHindsightMemoryRetainMode(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RETAIN_MODE] = value }
}

suspend fun SettingsManager.saveHindsightMemoryConversationTags(value: String) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_CONVERSATION_TAGS] = value }
}

suspend fun SettingsManager.saveHindsightMemoryMentalModels(enabled: Boolean) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_MENTAL_MODELS] = enabled }
}

suspend fun SettingsManager.saveHindsightMemoryRecallTimeoutMs(value: Long) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RECALL_TIMEOUT_MS] = value }
}

suspend fun SettingsManager.saveHindsightMemoryRetainTimeoutMs(value: Long) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_RETAIN_TIMEOUT_MS] = value }
}

suspend fun SettingsManager.saveHindsightMemoryReflectTimeoutMs(value: Long) {
    context.dataStore.edit { it[HINDSIGHT_MEMORY_REFLECT_TIMEOUT_MS] = value }
}

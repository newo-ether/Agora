package com.newoether.agora.data

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import com.newoether.agora.data.repository.SettingsRepository
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private fun retryOptions(count: Int?, cooldown: Int?, conditions: Set<String>?) = GenerationRetries(
    count = count?.takeIf { it in GenerationRetries.countPresets } ?: GenerationRetries.DEFAULT_COUNT,
    cooldownSeconds = cooldown?.takeIf { it in GenerationRetries.cooldownPresets } ?: 0,
    conditions = if (conditions == null) RetryCondition.all
        else RetryCondition.entries.filterTo(mutableSetOf()) { it.id in conditions },
)

private fun Preferences.retries() = retryOptions(
    this[GENERATION_RETRY_COUNT], this[GENERATION_RETRY_COOLDOWN], this[GENERATION_RETRY_CONDITIONS],
)

internal val SettingsManager.generationRetries
    get() = context.dataStore.data.map { it.retries() }.distinctUntilChanged()

/** Apply each gesture to the latest committed set, including rapid selections in the dialog. */
internal suspend fun SettingsManager.editGenerationRetries(change: (GenerationRetries) -> GenerationRetries) {
    context.dataStore.edit { prefs ->
        val options = change(prefs.retries())
        prefs[GENERATION_RETRY_COUNT] = options.count
        prefs[GENERATION_RETRY_COOLDOWN] = options.cooldownSeconds
        prefs[GENERATION_RETRY_CONDITIONS] = options.conditions.mapTo(mutableSetOf()) { it.id }
    }
}

internal fun SettingsRepository.updateGenerationRetries(change: (GenerationRetries) -> GenerationRetries) =
    scope.launch { settingsManager.editGenerationRetries(change) }

internal fun GenerationRetries.toSettingsJson() = buildJsonObject {
    put("count", count)
    put("cooldownSeconds", cooldownSeconds)
    put("conditions", JsonArray(RetryCondition.entries.filter { it in conditions }.map { JsonPrimitive(it.id) }))
}

internal suspend fun SettingsManager.restoreGenerationRetries(value: JsonElement?) {
    val obj = value as? JsonObject ?: return
    val conditions = (obj["conditions"] as? JsonArray)?.mapNotNullTo(mutableSetOf()) {
        (it as? JsonPrimitive)?.takeIf { entry -> entry.isString }?.content
    }
    editGenerationRetries { current ->
        retryOptions(
            (obj["count"] as? JsonPrimitive)?.intOrNull ?: current.count,
            (obj["cooldownSeconds"] as? JsonPrimitive)?.intOrNull ?: current.cooldownSeconds,
            conditions ?: current.conditions.mapTo(mutableSetOf()) { it.id },
        )
    }
}

package com.newoether.agora.data

import androidx.datastore.preferences.core.Preferences
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

private fun retryOptions(count: Int?, cooldown: Int?, conditions: Set<String>?) = GenerationRetries(
    count = count?.takeIf { it in GenerationRetries.countPresets } ?: GenerationRetries.DEFAULT_COUNT,
    cooldownSeconds = cooldown?.takeIf { it in GenerationRetries.cooldownPresets } ?: 0,
    conditions = if (conditions == null) RetryCondition.defaults
        else RetryCondition.entries.filterTo(mutableSetOf()) { it.id in conditions },
)

internal fun Preferences.retryOptions() = retryOptions(
    this[GENERATION_RETRY_COUNT], this[GENERATION_RETRY_COOLDOWN], this[GENERATION_RETRY_CONDITIONS],
)

internal fun GenerationRetries.toSettingsJson() = buildJsonObject {
    put("count", count)
    put("cooldownSeconds", cooldownSeconds)
    put("conditions", JsonArray(RetryCondition.entries.filter { it in conditions }.map { JsonPrimitive(it.id) }))
}

internal fun GenerationRetries.withArchivedOptions(obj: JsonObject): GenerationRetries {
    val conditions = (obj["conditions"] as? JsonArray)?.mapNotNullTo(mutableSetOf()) {
        (it as? JsonPrimitive)?.takeIf { entry -> entry.isString }?.content
    }
    return retryOptions(
        (obj["count"] as? JsonPrimitive)?.intOrNull ?: count,
        (obj["cooldownSeconds"] as? JsonPrimitive)?.intOrNull ?: cooldownSeconds,
        conditions ?: this.conditions.mapTo(mutableSetOf()) { it.id },
    )
}

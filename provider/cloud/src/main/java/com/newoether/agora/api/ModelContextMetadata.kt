package com.newoether.agora.api

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads a provider-reported native context window from one model-list JSON element.
 *
 * Numbers and numeric strings are accepted; JSON null, objects, booleans, non-numeric text,
 * zero, negative values, and values beyond [Int] range stay unknown. Malformed metadata must
 * neither break model discovery nor invent a context window — every OpenAI-compatible endpoint
 * mixes plain `{"id": ...}` entries with richer `context_length` objects, so the field is read
 * as a raw [JsonElement] and decoded leniently here instead of failing whole-object parsing.
 */
internal fun JsonElement?.asReportedContextWindowTokens(): Int? {
    val primitive = this as? JsonPrimitive ?: return null
    val parsed = primitive.content.trim().toLongOrNull() ?: return null
    return parsed.takeIf { it in 1..Int.MAX_VALUE.toLong() }?.toInt()
}
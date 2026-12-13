package com.newoether.agora.api.openai

import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Closed, typed tools can use strict mode. Preserve external schemas and open maps verbatim. */
internal fun ToolParameters.strictResponsesSchema(): JsonObject? {
    if (schema != null || type != "object" || !properties.values.all { it.isClosed() }) return null
    val group = choice ?: return closedObject(properties, required)
    val branches = group.alternatives.map { keys ->
        closedObject(properties.filterKeys { it in keys }, keys.toList())
    }
    val target = buildJsonObject { put("anyOf", JsonArray(branches)) }
    return closedObject(properties - group.alternatives.flatten().toSet(), required, group.name to target)
}

private fun ToolProperty.isClosed(): Boolean = when (type) {
    "array" -> items?.isClosed() == true
    "object" -> properties?.values?.all { it.isClosed() } == true
    "integer", "number", "string", "boolean" -> true
    else -> false
}

private fun closedObject(
    fields: Map<String, ToolProperty>,
    required: List<String>,
    extra: Pair<String, JsonObject>? = null,
): JsonObject = buildJsonObject {
    val properties = buildJsonObject {
        extra?.let { put(it.first, it.second) }
        fields.forEach { (key, value) -> put(key, value.strictField(key !in required)) }
    }
    put("type", "object")
    put("properties", properties)
    put("required", JsonArray(properties.keys.map(::JsonPrimitive)))
    put("additionalProperties", false)
}

private fun ToolProperty.strictField(nullable: Boolean): JsonObject = buildJsonObject {
    if (type == "object") {
        closedObject(properties.orEmpty(), required.orEmpty()).forEach { (key, value) -> put(key, value) }
    }
    val kind = JsonPrimitive(type)
    put("type", if (nullable) JsonArray(listOf(kind, JsonPrimitive("null"))) else kind)
    put("description", description)
    items?.let { put("items", it.strictField(nullable = false)) }
}

/** Null denotes omission only for optional fields declared by the local tool. */
internal fun ToolParameters.executionArguments(args: JsonObject): JsonObject? {
    if (schema != null || !properties.values.all { it.isClosed() }) return args
    val group = choice
    val flat = if (group == null) args else {
        val keys = group.alternatives.flatten().toSet()
        val legacy = args.filterKeys { it in keys }.filterValues { it != JsonNull }
        val target = if (group.name in args) {
            if (legacy.isNotEmpty()) return null
            args[group.name] as? JsonObject ?: return null
        } else JsonObject(legacy)
        if (target.keys !in group.alternatives || target.values.any { it == JsonNull }) return null
        JsonObject((args - keys - group.name) + target)
    }
    return flat.withoutOmitted(properties, required)
}

private fun JsonObject.withoutOmitted(fields: Map<String, ToolProperty>, required: List<String>) =
    buildJsonObject {
        this@withoutOmitted.forEach { (key, value) ->
            val property = fields[key]
            if (property == null) put(key, value)
            else if (value != JsonNull || key in required) put(key, property.normalize(value))
        }
    }

private fun ToolProperty.normalize(value: JsonElement): JsonElement = when {
    value is JsonArray && items != null -> JsonArray(value.map { requireNotNull(items).normalize(it) })
    value is JsonObject && properties != null -> value.withoutOmitted(properties.orEmpty(), required.orEmpty())
    else -> value
}

package com.newoether.agora.remote.tools

import com.newoether.agora.remote.RemoteSource
import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.tool.routerStringForPresentation
import kotlinx.serialization.json.*

internal class RemoteToolFailure(
    val code: String,
    val next: String = "none",
    val reason: String? = null,
) : Exception(code)

internal fun invalid(): Nothing = throw RemoteToolFailure("invalid_arguments")
internal fun stale(): Nothing = throw RemoteToolFailure("stale_target", "refresh")
internal fun denied(): Nothing = throw RemoteToolFailure("not_authorized")
internal fun offline(): Nothing = throw RemoteToolFailure("offline", "refresh")
internal fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
internal fun JsonObject.optional(key: String) = get(key)?.jsonPrimitive?.content

/** Interpret only the closed input vocabulary in the bundled catalog. */
internal object RemoteToolCatalog {
    const val SEARCH = "remote_search_tools"
    const val CALL = "remote_call_tool"
    private val resource = requireNotNull(javaClass.getResourceAsStream("/agora/remote/remote.v1.json"))
        .bufferedReader().use { Json.parseToJsonElement(it.readText()).jsonObject }

    private fun entries(key: String) = resource.getValue(key).jsonArray.associate {
        it.jsonObject.string("name") to it.jsonObject
    }

    private val operations = entries("actions")
    private val roots = entries("entrypoints")
    val definitions = roots.map { (name, item) ->
        ToolDefinition(function = ToolFunction(name = name, description = item.string("description"),
            parameters = ToolParameters(properties = emptyMap(), schema = item.getValue("parameters").jsonObject)))
    }

    fun presentationName(arguments: String?, parsed: JsonObject? = null): String? {
        val name = if (parsed == null) routerStringForPresentation(arguments, "name")
            else (parsed["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return name?.takeIf { it in operations }
    }

    fun parse(name: String, text: String): JsonObject {
        if (text.length > 100_000) invalid()
        val schema = roots[name]?.get("parameters")?.jsonObject ?: invalid()
        val args = try { Json.parseToJsonElement(text).jsonObject } catch (_: IllegalArgumentException) { invalid() }
        if (!accepts(schema, args)) invalid()
        if (name == CALL) {
            val operation = operations[args.string("name")] ?: invalid()
            if (!accepts(operation.getValue("input_schema").jsonObject, args.getValue("arguments"))) invalid()
        }
        return args
    }

    private fun accepts(schema: JsonObject, value: JsonElement): Boolean {
        schema["allOf"]?.let { options -> if (!options.jsonArray.all { accepts(it.jsonObject, value) }) return false }
        schema["anyOf"]?.let { options -> if (options.jsonArray.none { accepts(it.jsonObject, value) }) return false }
        schema["oneOf"]?.let { choices -> return choices.jsonArray.count { accepts(it.jsonObject, value) } == 1 }
        schema["not"]?.let { if (accepts(it.jsonObject, value)) return false }
        if (schema.keys == setOf("not")) return true
        schema["const"]?.let { return it == value }
        schema["enum"]?.let { return value in it.jsonArray }
        if (value is JsonObject) schema["dependentRequired"]?.jsonObject?.forEach { (key, fields) ->
            if (key in value && fields.jsonArray.any { it.jsonPrimitive.content !in value }) return false
        }
        if (schema["properties"] != null || schema["required"] != null || schema.optional("type") == "object") {
            if (value !is JsonObject) return false
            if (schema["required"]?.jsonArray?.any { it.jsonPrimitive.content !in value } == true) return false
            val fields = schema["properties"]?.jsonObject
            return value.all { (key, field) ->
                fields?.get(key)?.let { accepts(it.jsonObject, field) }
                    ?: (schema["additionalProperties"] != JsonPrimitive(false))
            }
        }
        if (schema.optional("type") == "array") {
            if (value !is JsonArray || value.size !in schema.string("minItems").toInt()..schema.string("maxItems").toInt()) return false
            if (schema["uniqueItems"] == JsonPrimitive(true) && value.distinct().size != value.size) return false
            return value.all { accepts(schema.getValue("items").jsonObject, it) }
        }
        if (value !is JsonPrimitive || value is JsonNull) return false
        return when (schema.optional("type")) {
            "boolean" -> !value.isString && value.booleanOrNull != null
            "integer" -> !value.isString && value.intOrNull?.let {
                it in schema.string("minimum").toInt()..schema.string("maximum").toInt()
            } == true
            "string" -> {
                val text = value.content
                value.isString && text.codePointCount(0, text.length) in
                    (schema.optional("minLength")?.toInt() ?: 0)..schema.string("maxLength").toInt() &&
                    schema.optional("pattern")?.let { Regex(it).containsMatchIn(text) } != false
            }
            else -> false
        }
    }

    fun search(query: String, settings: RemoteToolSettings): Map<String, JsonObject> {
        val q = query.trim().lowercase()
        val words = q.split(Regex("[^a-z0-9]+")).filter { it.length >= 3 }
        val aliases = mapOf(
            "list_devices" to "设备 电脑 机器 连接",
            "list_harnesses" to "终端 客户端 来源 在线",
            "list_conversations" to "会话 对话 标题 搜索",
            "get_conversation" to "状态 运行 详情 发送 停止 中断 追加",
            "read_messages" to "历史 正文 消息 读取 查看",
            "send_message" to "发 追加 输入 继续",
            "stop_turn" to "停 中断 终止 取消",
            "get_operation" to "回执 确认 结果 发送 停止",
        )
        val source = RemoteSource.entries.any { q.contains(it.family) || q.contains(it.id) }
        return operations.filter { (key, item) ->
            settings.policy(key) != RemotePolicy.DENY && when {
                q.isBlank() -> true
                q in operations -> key == q
                source && key.startsWith("list_") -> true
                else -> aliases.getValue(key).split(' ').any { q.contains(it) } ||
                    words.any { key.contains(it) || item.string("description").contains(it, ignoreCase = true) }
            }
        }.mapValues { (_, item) -> JsonObject(item - "output_schema") }
    }
}

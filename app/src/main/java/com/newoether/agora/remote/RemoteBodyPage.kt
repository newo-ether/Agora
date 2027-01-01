package com.newoether.agora.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** Projection fields only belong to tool history. Never persist them in timeline pages. */
@Serializable
internal data class RemoteBodyFields(
    val bodyRoles: String? = null, val scanLimited: Boolean = false,
    val bodySearch: Boolean = false, val textCursors: Map<String, String> = emptyMap(),
)

internal data class RemoteBodyPage(
    val page: RemoteConversationPage, val fields: RemoteBodyFields = RemoteBodyFields(),
)

internal fun Json.bodyPage(text: String, roles: String?, limit: Int, search: Boolean): RemoteBodyPage {
    val root = parseToJsonElement(text).jsonObject
    val fields = decodeFromJsonElement<RemoteBodyFields>(root)
    val page = decodeFromJsonElement<RemoteConversationPage>(root)
    require(fields.bodySearch == search && fields.bodyRoles == roles)
    require(!fields.scanLimited || page.nextCursor != null)
    require(page.messages.map { it.id }.distinct().size == page.messages.size)
    require(!search || fields.textCursors.isEmpty())
    require(fields.textCursors.all { (key, value) ->
        roles != null && value.isNotBlank() && value.length <= 24576 &&
            page.messages.any { it.id == key && it.textContinues }
    })
    if (roles != null) {
        val selected = roles.split(',')
        val bound = if (search) 240 else 4000
        require(page.messages.size <= limit && page.messages.all {
            it.activity == null && it.role in selected && it.text.codePointCount(0, it.text.length) <= bound
        })
    }
    val raw = root.getValue("messages").jsonArray
    val messages = page.messages.filterIndexed { i, message ->
        val compaction = raw[i].jsonObject["compaction"]
        message.id.isNotBlank() && (compaction == null || compaction == JsonNull)
    }
    return RemoteBodyPage(page.copy(messages = messages), fields)
}

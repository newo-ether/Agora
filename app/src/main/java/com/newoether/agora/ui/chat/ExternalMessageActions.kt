package com.newoether.agora.ui.chat

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessagePermissions

/** An external conversation owns hidden siblings. Never infer them from a single loaded page. */
internal class ExternalMessageActions(
    val permissions: (String) -> MessagePermissions,
    val edit: suspend (String, String) -> Boolean,
    val switch: (String, Int) -> Unit,
    val regenerate: (String) -> Boolean,
    val fork: (String) -> Unit,
    val share: (ChatMessage) -> Unit,
    val delete: (String, (Boolean) -> Unit) -> Boolean,
)

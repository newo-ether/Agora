package com.newoether.agora.webui

import com.newoether.agora.viewmodel.ConversationLifecycleController
import com.newoether.agora.viewmodel.MessageGenerationController

/** Drawer protocol only; application controllers retain metadata and generation ownership. */
internal fun routeConversationMenu(
    command: WebSyncCommand,
    session: WebUiChatSession,
    lifecycle: ConversationLifecycleController,
    generation: MessageGenerationController,
) {
    val id = command.conversationId?.takeIf(String::isNotBlank) ?: return
    when (command.type) {
        "pin" -> command.enabled?.let { lifecycle.setPinned(id, it) }
        "conversation_title" -> generation.generateTitle(id, session, includeReply = true)
        "conversation_rename" -> command.text?.trim()?.takeIf(String::isNotEmpty)?.let { lifecycle.rename(id, it) }
    }
}

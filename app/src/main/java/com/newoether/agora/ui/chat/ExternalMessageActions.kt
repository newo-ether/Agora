package com.newoether.agora.ui.chat

import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.RunMessagePresentation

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

internal data class MessagePermissions(
    val revision: String? = null,
    val edit: Boolean = false,
    val regenerate: Boolean = false,
    val fork: Boolean = false,
    val delete: Boolean = false,
    val branchIndex: Int = 0,
    val branchCount: Int = 1,
    val pending: Boolean = false,
    // Keep the native layout while the desktop cannot issue a writable revision.
    // This is a presentation hint, never an authorization.
    val agoraDesktop: Boolean = false,
) {
    val showRegenerate get() = agoraDesktop || regenerate
    val showFork get() = agoraDesktop || fork
    val showDelete get() = agoraDesktop || delete

    fun project(id: String, base: RunMessagePresentation?) = (base ?: RunMessagePresentation()).copy(
        showActions = revision != null || base?.showActions == true,
        showBranchSelector = branchCount > 1,
        branchIndex = branchIndex, totalBranches = branchCount,
        branchAnchorMessageId = id, deleteTargetMessageId = id,
    )
}

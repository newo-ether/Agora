package com.newoether.agora.model

/** External display hints. Only the native owner can authorize a mutation. */
internal data class MessagePermissions(
    val revision: String? = null,
    val edit: Boolean = false,
    val regenerate: Boolean = false,
    val fork: Boolean = false,
    val delete: Boolean = false,
    val branchIndex: Int = 0,
    val branchCount: Int = 1,
    val pending: Boolean = false,
    val agoraDesktop: Boolean = false,
    val historyOnly: Boolean = false,
) {
    val showRegenerate get() = agoraDesktop || regenerate
    val showFork get() = agoraDesktop || fork
    val showDelete get() = agoraDesktop || delete

    companion object {
        val HistoryOnly = MessagePermissions(historyOnly = true, pending = true)
    }
}

/** Use hydrated text for Copy while retaining structural targets from the selected path. */
internal fun ChatMessage.presentActions(
    base: RunMessagePresentation?,
    permissions: MessagePermissions?,
    selectionMode: Boolean,
): RunMessagePresentation {
    if (selectionMode) return RunMessagePresentation()
    val ownsActions = base?.showActions == true || permissions?.revision != null
    val copyText = if (ownsActions) {
        (if (participant == Participant.MODEL) copyTextWithCitations() else text).takeIf(String::isNotBlank)
    } else null
    if (permissions == null) return (base ?: RunMessagePresentation()).copy(copyText = copyText)
    // A loaded page cannot reveal hidden siblings or the root of a remote branch.
    return RunMessagePresentation(
        showActions = participant == Participant.USER || (ownsActions && !permissions.historyOnly),
        copyText = copyText,
        showBranchSelector = permissions.branchCount > 1,
        branchIndex = permissions.branchIndex,
        totalBranches = permissions.branchCount,
        branchAnchorMessageId = id,
        deleteTargetMessageId = id,
    )
}

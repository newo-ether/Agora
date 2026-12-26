package com.newoether.agora.remote

import kotlinx.serialization.Serializable

/** The graph revision is only valid on the session and native owner that issued it. */
@Serializable
internal data class RemoteMessageActions(
    val messageId: String,
    val revision: String,
    val regenerate: Boolean = false,
    val fork: Boolean = false,
    val edit: Boolean = false,
    val delete: Boolean = false,
    val branchIndex: Int = 0,
    val branchCount: Int = 1,
) {
    fun allows(action: String, text: String? = null): Boolean = when (action) {
        "edit" -> edit && !text.isNullOrBlank()
        "regenerate" -> regenerate
        "delete" -> delete
        "fork" -> fork
        "next" -> branchIndex + 1 < branchCount
        "previous" -> branchIndex > 0
        else -> false
    } && (action == "edit" || text == null)
}

@Serializable
internal data class RemoteMessageActionReceipt(val accepted: Boolean, val turnId: String? = null, val sessionId: String? = null)

internal fun RemoteMessageGroup.actionGrant(): RemoteMessageActions? {
    val last = nodes.lastOrNull() ?: return null
    return last.actions?.takeIf {
        it.messageId.isNotBlank() && it.messageId == (last.nativeId ?: last.id) &&
            it.revision.isNotBlank() && it.revision.length <= 512 && it.branchIndex in 0 until it.branchCount &&
            (last.role == "assistant" || !(it.regenerate || it.fork)) && (last.role == "user" || !it.edit)
    }
}

internal fun RemoteState.admitsMessageAction(owner: String, rowId: String, grant: RemoteMessageActions): Boolean =
    verifiedSessionAccess && !isDraft && accessOwner == owner && controls.messageActions && capabilities.live &&
        runtime?.status in setOf("idle", "ready") && !controlling && !controlPending && !isStopping &&
        messageGroups.singleOrNull { it.stub.id == rowId }?.actionGrant() == grant

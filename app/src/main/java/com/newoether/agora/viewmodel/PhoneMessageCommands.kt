package com.newoether.agora.viewmodel

import com.newoether.agora.data.ConversationDeletionTarget

/** Dispatch on the current selection. The runtime retains command and persistence ownership. */
internal class PhoneMessageCommands(
    private val chatRuntime: ChatRuntime,
    private val phoneClient: ChatClient,
    private val selectionController: ConversationSelectionController,
    private val conversationUi: ConversationUiStateAssembler,
) {
    private val generationController get() = chatRuntime.messageGeneration
    private val currentConversationId get() = selectionController.currentConversationId

    /**
     * Deletes a message and all its descendants (BFS cascade).
     * Hidden tool_/result_ children are included in the cascade.
     * Attachments, embeddings, and branch selections are cleaned up.
     * Returns the count of deleted messages (for the confirmation dialog).
     */
    fun deleteMessage(
        messageId: String,
        onResult: ((Boolean) -> Unit)? = null,
    ): Int {
        if (selectionController.isSwitching.value) {
            onResult?.invoke(false)
            return 0
        }
        return generationController.deleteMessage(
            origin = phoneClient,
            conversationId = currentConversationId.value,
            messageId = messageId,
            snapshot = conversationUi.renderStore.allMessages,
            onResult = onResult,
        )
    }

    fun stopGeneration() = chatRuntime.generationStop.stop(currentConversationId.value, phoneClient)

    fun regenerate(messageId: String): Boolean = generationController.regenerate(
        origin = phoneClient,
        conversationId = currentConversationId.value,
        messageId = messageId,
        modelId = selectionController.currentActiveModel.value,
        visiblePath = conversationUi.messages.value.toList(),
    )

    fun switchBranch(parentId: String?, currentMessageId: String, direction: Int) =
        selectionController.switchBranch(parentId, currentMessageId, direction)

    suspend fun editMessage(messageId: String, newText: String): Boolean =
        generationController.editMessage(
            origin = phoneClient,
            conversationId = currentConversationId.value,
            messageId = messageId,
            newText = newText,
            modelId = selectionController.currentActiveModel.value,
            visiblePath = conversationUi.messages.value.toList(),
        )

}

/** Metadata and branch sharing retain their originating phone client and explicit target. */
internal class PhoneConversationCommands(
    private val chatRuntime: ChatRuntime,
    private val phoneClient: ChatClient,
) {
    fun forkConversationFrom(messageId: String? = null, onResult: (Boolean) -> Unit = {}): Boolean =
        chatRuntime.conversationForkShare.fork(phoneClient, messageId, onResult = onResult)

    fun shareGeneration(assistantMessageId: String) =
        chatRuntime.conversationForkShare.shareGeneration(phoneClient, assistantMessageId)

    fun shareMessages(messageIds: Set<String>) =
        chatRuntime.conversationForkShare.shareMessages(phoneClient, messageIds)

    fun renameConversation(id: String, newTitle: String) =
        chatRuntime.conversationLifecycle.rename(id, newTitle)

    fun setConversationPinned(id: String, pinned: Boolean) =
        chatRuntime.conversationLifecycle.setPinned(id, pinned)

    fun generateTitle(conversationId: String) =
        chatRuntime.messageGeneration.generateTitle(conversationId, phoneClient, includeReply = true)

    internal fun deleteLocalConversation(target: ConversationDeletionTarget, onResult: (Boolean) -> Unit): Boolean =
        chatRuntime.conversationLifecycle.deleteLocal(phoneClient, target, onResult)

    internal fun deleteConversation(
        id: String, expectedMessageIds: Set<String>, onResult: (Boolean) -> Unit,
    ): Boolean = chatRuntime.conversationLifecycle.delete(phoneClient, id, expectedMessageIds, onResult)
}

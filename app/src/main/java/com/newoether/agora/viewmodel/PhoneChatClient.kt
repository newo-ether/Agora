package com.newoether.agora.viewmodel

import com.newoether.agora.service.AppForegroundTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Phone effects only. No process job is started or cancelled by this adapter. */
internal class PhoneChatClient(
    private val selectionController: ConversationSelectionController,
    private val conversationUi: ConversationUiStateAssembler,
    private val conversationWorkspaces: ConversationWorkspaceStore,
    private val scrollRequests: ScrollRequestCoordinator,
    override val branchTransitions: BranchReplacementTransitionCoordinator,
    private val scope: CoroutineScope,
    private val emitSnackbar: (String) -> Unit,
    private val displayText: (String) -> String,
    private val accepted: (String, String) -> Unit,
    private val frozen: (String) -> Boolean,
) : ChatClient {
    private val currentConversationId get() = selectionController.currentConversationId

    private val _conversationShareText = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    val conversationShareText = _conversationShareText
        .map { displayText(it) }

    private val _firstMessageCommitted = MutableSharedFlow<String>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )
    val firstMessageCommitted = _firstMessageCommitted.asSharedFlow()

    override val openConversationId: String? get() = currentConversationId.value
    override val renderStore: ConversationRenderStore get() = conversationUi.renderStore
    override fun isConversationVisible(conversationId: String): Boolean =
        AppForegroundTracker.isInForeground &&
            AppForegroundTracker.isChatPresented &&
            currentConversationId.value == conversationId

    override suspend fun awaitProjectedPath(conversationId: String, messageId: String) {
        combine(conversationUi.messages, currentConversationId) { path, openConversationId ->
            openConversationId != conversationId || path.any { it.id == messageId }
        }.first { projectedOrClosed -> projectedOrClosed }
    }

    override fun requestScrollToBottomAfter(
        conversationId: String,
        messageId: String,
        attachedOnly: Boolean,
    ) = scrollRequests.requestAbsoluteBottomAfter(conversationId, messageId, attachedOnly)

    override fun onSendAccepted(conversationId: String, messageId: String) {
        // Feedback belongs to the conversation on screen. A send from the new-chat page
        // qualifies because that page becomes this very conversation, but its id is only
        // published after acceptance, so it is matched via isNewChatMode rather than by id.
        val currentId = currentConversationId.value
        val targetsOpenConversation = currentId == conversationId ||
            (currentId == null && selectionController.isNewChatMode.value)
        if (targetsOpenConversation) accepted(conversationId, messageId)
    }

    override suspend fun applyCommittedNewConversationState(conversationId: String) =
        conversationWorkspaces.applyCommittedNewConversationState(conversationId)

    override suspend fun publishAcceptedNewConversation(
        conversationId: String,
        modelId: String,
        entryId: Long,
    ): Boolean = withContext(Dispatchers.Main.immediate) {
        val selected = selectionController.publishAcceptedConversationIfOriginStillOpen(
            conversationId,
            modelId,
            entryId,
        )
        if (selected) {
            // The send's own bottom scroll handles the first message; skip the open scroll.
            scrollRequests.suppressNextOpenScroll = true
            _firstMessageCommitted.tryEmit(conversationId)
        }
        selected
    }

    override suspend fun beginTreeMutation(conversationId: String, scrollToTarget: Boolean) =
        selectionController.beginTreeMutation(conversationId, scrollToTarget)

    override fun settleTreeMutation(requestId: Long?, targetMessageId: String?) =
        selectionController.markTreeMutationReady(requestId, targetMessageId)

    override fun failTreeMutation(requestId: Long?) = selectionController.failTreeMutation(requestId)

    override fun showSnackbar(message: String) = emitSnackbar(message)

    override fun openConversation(conversationId: String) {
        scope.launch { selectionController.selectConversation(conversationId) }
    }

    override fun showShareText(text: String) {
        _conversationShareText.tryEmit(text)
    }

    override fun settleDeletedConversation(conversationId: String, parentConversationId: String?) =
        selectionController.settleDeletedSelectedConversation(conversationId, parentConversationId)

    override fun isSubmissionFrozen(conversationId: String): Boolean =
        frozen(conversationId)

    override fun onGenerationActivityChanged(conversationId: String, active: Boolean) =
        if (active) conversationUi.markActive(conversationId) else conversationUi.markIdle(conversationId)
}

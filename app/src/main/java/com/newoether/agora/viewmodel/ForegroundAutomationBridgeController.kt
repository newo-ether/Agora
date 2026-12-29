package com.newoether.agora.viewmodel

import com.newoether.agora.automation.TaskExecutionEngine.BridgeOutcome
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant

internal typealias ForegroundSendBridge = suspend (
    conversationId: String,
    userText: String,
    modelId: String,
    requestKind: String,
) -> BridgeOutcome

/**
 * Owns the runtime's foreground automation bridge registration. A Loop cycle is delegated to the
 * regular Send path only while some client has its conversation open; otherwise the engine runs
 * it headlessly.
 */
internal class ForegroundAutomationBridgeController(
    private val isConversationOpen: (String) -> Boolean,
    private val send: suspend (
        conversationId: String,
        userText: String,
        modelId: String,
        requestKind: String,
    ) -> AutomationSendOutcome,
    private val loadMessage: suspend (String) -> MessageEntity?,
    private val attach: (owner: Any, bridge: ForegroundSendBridge) -> Unit,
    private val detach: (owner: Any) -> Unit,
) : AutoCloseable {
    private var activeOwner: Any? = null

    @Synchronized
    fun start() {
        if (activeOwner != null) return
        val owner = Any()
        attach(owner) { conversationId, text, modelId, kind ->
            sendIfVisible(owner, conversationId, text, modelId, kind)
        }
        activeOwner = owner
    }

    @Synchronized
    override fun close() {
        val owner = activeOwner ?: return
        activeOwner = null
        detach(owner)
    }

    private suspend fun sendIfVisible(
        owner: Any,
        conversationId: String,
        userText: String,
        modelId: String,
        requestKind: String,
    ): BridgeOutcome {
        // A callback captured by the worker before detach must never delegate through a later start.
        if (!isConversationOpen(conversationId) || synchronized(this) { activeOwner !== owner }) {
            return BridgeOutcome.NotDelegated
        }
        val delivered = when (
            val outcome = send(conversationId, userText, modelId, requestKind)
        ) {
            AutomationSendOutcome.SlotBusy -> return BridgeOutcome.Busy()
            is AutomationSendOutcome.Delivered -> outcome
        }
        // Resolve the exact row created by this Send. A tail lookup can race branch changes or
        // guidance draining and incorrectly attribute an older assistant row to this Loop cycle.
        val modelMessage = loadMessage(delivered.modelMessageId)
            ?.takeIf {
                it.id == delivered.modelMessageId && it.runId == delivered.runId &&
                    it.conversationId == conversationId && it.participant == Participant.MODEL
            }
            ?: return BridgeOutcome.Failed("Generation row disappeared")
        return if (modelMessage.status == MessageStatus.SUCCESS) {
            BridgeOutcome.Completed(modelMessage.id, modelMessage.text)
        } else {
            BridgeOutcome.Failed(
                modelMessage.text.takeIf { it.isNotBlank() } ?: "Generation failed",
            )
        }
    }
}

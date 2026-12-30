package com.newoether.agora.viewmodel

import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.RunEffect
import kotlinx.coroutines.sync.withLock

internal sealed interface SendPlacement {
    data class Direct(
        val uiToken: Long,
        val runId: String,
        val inputEffect: RunEffect.PersistAcceptedInput,
    ) : SendPlacement
    data class Queued(val messageId: String) : SendPlacement
    data class QueuedAndDrain(
        val messageId: String,
        val claim: QueuedDrainClaim,
    ) : SendPlacement
    data object RetryAfterRelease : SendPlacement

    /**
     * The slot was busy and the caller asked for a direct-only send, so NOTHING was persisted.
     *
     * Distinct from [RetryAfterRelease], which waits for the slot to free up. A direct-only caller
     * must never wait: an automation caller already holds the conversation lock that the current
     * slot owner may be blocked on, so waiting there deadlocks the whole conversation.
     */
    data object Rejected : SendPlacement
}

/**
 * Result of delegating one automation (Loop) cycle to the foreground send path.
 *
 * [SlotBusy] means nothing was persisted and nothing generated, so the caller reports a typed busy
 * cycle outcome. It must not fall back to a second headless writer. It is never a partial success:
 * a direct-only send either owns the slot for the whole turn or does not run at all.
 */
internal sealed interface AutomationSendOutcome {
    data object SlotBusy : AutomationSendOutcome

    /** [modelMessageId] is the row this very send created, not a re-derived conversation tail. */
    data class Delivered(val modelMessageId: String, val runId: String) : AutomationSendOutcome
}

/** Only durable Compact success may release any automatic queue or loop handoff. */
internal fun automaticCompactAllowsHandoff(status: MessageStatus?): Boolean =
    status == MessageStatus.SUCCESS

/** Dictates whether a send scrolls unconditionally or only while the user is at the bottom. */
internal enum class SendScrollPolicy {
    /** Always request absolute-bottom scroll (manual send, queue drain). */
    FORCE,
    /** Request absolute-bottom scroll only when the viewport is already at the bottom (loop cycle). */
    ATTACHED_ONLY,
}

/** Only the reducer may choose direct input, admission behind the current run, or a retry. */
internal suspend fun resolveSendPlacement(
    state: ConversationGenerationState,
    proposedRunId: String,
    directOnly: Boolean,
    drain: QueuedGuidanceDrainExecutor,
    markStage: (String) -> Unit,
    enqueueAcceptedGuidance: suspend (String) -> QueuedSend,
): SendPlacement {
    val sendEffectId = "send-$proposedRunId"
    while (true) {
        markStage("await-queue-lock")
        val decision = state.queueMutationMutex.withLock {
            val pendingQueue = state.queuedSends.value
            markStage("await-mailbox")
            val transition = state.commands.requestSend(
                proposedRunId = proposedRunId,
                effectId = sendEffectId,
                directOnly = directOnly,
                hasPendingGuidance = if (directOnly) state.hasPendingOrClaimedGuidance()
                    else pendingQueue.isNotEmpty(),
            )
            check(transition.accepted)
            when (val effect = transition.effects.single()) {
                is RunEffect.PersistAcceptedInput -> SendPlacement.Direct(
                    uiToken = effect.identity.ownerToken,
                    runId = effect.identity.runId,
                    inputEffect = effect,
                )
                is RunEffect.DrainGuidanceFirst -> {
                    // A previously accepted batch may still be waiting for its asynchronous
                    // handoff. Never let a newer Direct send leapfrog the FIFO batch.
                    check(!directOnly)
                    val queued = enqueueAcceptedGuidance(pendingQueue.last().runId)
                    val lease = checkNotNull(state.claimQueuedSends())
                    val claim = drain.claimUnderLock(state, lease)
                    if (claim != null) {
                        SendPlacement.QueuedAndDrain(queued.id, claim)
                    } else {
                        SendPlacement.Queued(queued.id)
                    }
                }
                is RunEffect.AcceptGuidance -> {
                    // Reducer acceptance is the only placement authority. The guidance is
                    // memory-only, so a concurrent Room terminalization cannot attach it to
                    // the old Run. If settlement already won, immediately hand the FIFO
                    // batch back through a fresh normal Send rather than stranding it.
                    val queued = enqueueAcceptedGuidance(effect.identity.runId)
                    if (!state.generating.value) {
                        val lease = checkNotNull(state.claimQueuedSends())
                        val claim = drain.claimUnderLock(state, lease)
                        if (claim != null) {
                            SendPlacement.QueuedAndDrain(queued.id, claim)
                        } else {
                            SendPlacement.Queued(queued.id)
                        }
                    } else {
                        SendPlacement.Queued(queued.id)
                    }
                }
                is RunEffect.AwaitRunRelease -> SendPlacement.RetryAfterRelease
                is RunEffect.RejectSendBusy -> SendPlacement.Rejected
                else -> error(
                    "SendRequested emitted unexpected effect ${effect.javaClass.simpleName}",
                )
            }
        }
        if (decision == SendPlacement.RetryAfterRelease) {
            markStage("await-run-release")
            state.awaitSendAvailable()
        } else {
            return decision
        }
    }
}

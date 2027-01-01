package com.newoether.agora.remote

import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/** The existing send/receipt lifecycle, bound to the admitted access path and canonical draft. */
internal class RemoteSubmission(
    private val scope: CoroutineScope,
    private val mutableState: MutableStateFlow<RemoteState>,
    private val clientFor: (RemoteState) -> FiloClient?,
    private val sameSource: (RemoteState, FiloClient) -> Boolean,
    private val selectionEpoch: () -> Long,
    private val visible: () -> Boolean,
    private val refresh: () -> Unit,
    private val attachmentStore: RemoteAttachmentStore?,
    private val scrollRequests: ScrollRequestCoordinator,
    private val report: (String, Exception, Boolean) -> RemoteFailure?,
    private val notify: (RemoteNotice) -> Unit,
    private val settingsConflict: (RemoteState) -> Boolean,
) {
    private val replyWait = RemoteReplyWait(scope, mutableState)

    private var pendingResume: Job? = null

    private var pendingEdit: Pair<String, () -> Unit>? = null

    fun resetPresentation() {
        pendingEdit = null
        pendingResume?.cancel()
        pendingResume = null
        replyWait.clear()
    }

    private suspend fun awaitLiveComposer(snapshot: RemoteState, owner: String, attempt: RemoteAttempt): Boolean {
        val held = snapshot.resuming ?: return true
        val job = currentCoroutineContext().job
        pendingResume = job
        var admitted = false
        try {
            val live = mutableState.first { !visible() || it.resuming == null || it.accessOwner != held.accessOwner ||
                it.drafts[owner] != snapshot.drafts[owner] || it.attachments[owner] != snapshot.attachments[owner] }
            admitted = visible() && attempt.scrollSelection == selectionEpoch() && live.owner == owner &&
                live.runtime != null && live.pauseControls() == held && live.drafts[owner] == snapshot.drafts[owner] &&
                live.attachments[owner] == snapshot.attachments[owner] && !live.controlling && !live.controlPending &&
                !live.isStopping && !live.settingsPending && !settingsConflict(live) &&
                (attempt.attachmentIds.isEmpty() || live.capabilities.uploads)
            return admitted
        } finally {
            if (pendingResume === job) pendingResume = null
            val latest = mutableState.value
            if (!admitted && latest.attempts[owner]?.clientId == attempt.clientId) {
                val previous = snapshot.attempts[owner]
                mutableState.value = latest.copy(attempts = if (previous == null) latest.attempts - owner
                    else latest.attempts + (owner to previous))
            }
        }
    }

    fun send(onAccepted: (() -> Unit)? = null) {
        val snapshot = mutableState.value
        if (!visible() || snapshot.controlling || snapshot.controlPending || snapshot.isStopping || snapshot.settingsPending ||
            settingsConflict(snapshot) || !snapshot.canSubmit) return
        val owner = snapshot.owner ?: return
        val client = clientFor(snapshot) ?: return
        val text = snapshot.drafts[owner].orEmpty()
        val attachments = snapshot.attachments[owner].orEmpty()
        val previous = snapshot.attempts[owner]
        if ((text.isBlank() && attachments.isEmpty()) || previous?.delivery in
            setOf(RemoteDelivery.SUBMITTING, RemoteDelivery.ACCEPTED) ||
            previous?.delivery == RemoteDelivery.UNKNOWN && previous.accessKey != snapshot.attemptAccessKey) return
        if (attachments.isNotEmpty() && !snapshot.capabilities.uploads) return
        if (attachments.any { it.importState != com.newoether.agora.model.AttachmentImportState.READY }) {
            report("send_failed", RemoteAttachmentException("Finish or remove pending attachments before sending"), true)
            return
        }
        val selected = selectionEpoch()
        val attempt = RemoteAttempt(UUID.randomUUID().toString(), text, RemoteDelivery.SUBMITTING,
            accessKey = snapshot.attemptAccessKey, scrollSelection = selected,
            attachmentIds = attachments.mapTo(mutableSetOf()) { it.localId },
            idleUserTail = snapshot.messageGroups.lastOrNull()?.takeIf {
                snapshot.runtime?.isRunning != true && snapshot.resuming?.turn == null && it.nodes.lastOrNull()?.role == "user"
            }?.stub?.id,
            receiptKind = if (snapshot.selectedAdapter.verifiedSource?.usesClaudeMod == true && !snapshot.isDraft) "submitted_observed" else "")
        replyWait.clear()
        pendingEdit = onAccepted?.let { attempt.clientId to it }
        mutableState.value = mutableState.value.copy(attempts = snapshot.attempts + (owner to attempt))
        fun stillSubmitting(): Boolean {
            val current = mutableState.value.attempts[owner]
            return current?.clientId == attempt.clientId && current.delivery == RemoteDelivery.SUBMITTING &&
                sameSource(snapshot, client)
        }
        scope.launch {
            var uploadComplete = false
            try {
                // Revalidate a resumed tap before any upload or message request.
                if (!awaitLiveComposer(snapshot, owner, attempt)) return@launch
                val uploads = attachments.map {
                    if (!stillSubmitting()) return@launch
                    client.upload(it)
                }
                if (!stillSubmitting()) return@launch
                uploadComplete = true
                var acceptedTurnId: String?
                val sendReceipt: RemoteSendReceipt?
                val startsTurn = snapshot.selectedAdapter.usesDesktopTurnGrant &&
                    (snapshot.isDraft || snapshot.capabilities.idleSend && snapshot.runtime?.isRunning != true && snapshot.resuming?.turn == null)
                if (snapshot.isDraft) {
                    val settings = requireNotNull(snapshot.settingsModel).let {
                        val fields = snapshot.capabilities.settings
                        RemoteSettings(it.id, snapshot.selectedEffort?.takeIf { "effort" in fields },
                            snapshot.selectedServiceTier?.takeIf { "serviceTier" in fields },
                            updateServiceTier = "serviceTier" in fields && it.serviceTiers != null,
                            composer = snapshot.draftSettings.composer?.takeIf { patch ->
                                patch.expectedModel == it.id && snapshot.nativeComposer != null
                            })
                    }
                    val permission = snapshot.chosenDraftPermission
                    val created = client.create(text, attempt.clientId, uploads.map { it.id },
                        if (permission == null) settings else settings.copy(draftPermission = permission))
                    if (!stillSubmitting()) return@launch
                    if (!snapshot.selectedAdapter.legacy) {
                        val access = requireNotNull(created.access)
                        require(access.nativeScopeId.isNotBlank() && access.nativeScopeId == snapshot.selectedAdapter.nativeScopeId &&
                            access.canonicalSessionRef.isNotBlank() && access.binding.isNotBlank())
                    }
                    sendReceipt = created.creationReceipt
                    acceptedTurnId = created.acceptedTurnId
                    val createdState = snapshot.copy(session = created, draftSessionId = null)
                    // Scoped session IDs can be reused. Only a verified native owner can inherit
                    // the composer. Legacy canonicalOwner already uses the original ID namespace.
                    val canonical = createdState.canonicalOwner(created)
                    mutableState.value = mutableState.value.copy(sessionOwners = mutableState.value.sessionOwners +
                        (canonical to owner))
                    if (selected == selectionEpoch() && mutableState.value.accessOwner == snapshot.accessOwner &&
                        mutableState.value.attempts[owner]?.clientId == attempt.clientId) {
                        mutableState.value = mutableState.value.copy(session = created, presentation = mutableState.value.presentation.copy(model = snapshot.selectedModel))
                        refresh()
                    }
                } else {
                    // Navigation never transfers an admitted write to a different native route.
                    sendReceipt = client.sendReceipt(snapshot.session!!.id, text, attempt.clientId, uploads.map { it.id })
                    acceptedTurnId = sendReceipt.turnId.takeIf { it.isNotBlank() }
                }
                if (!sameSource(snapshot, client)) return@launch
                val current = mutableState.value.attempts[owner]
                if (current?.clientId == attempt.clientId && current.delivery == RemoteDelivery.SUBMITTING) {
                    mutableState.value = mutableState.value.copy(attempts = mutableState.value.attempts +
                        (owner to current.copy(delivery = if (sendReceipt?.state == "unconfirmed") RemoteDelivery.UNKNOWN else RemoteDelivery.ACCEPTED,
                            turnId = acceptedTurnId.takeUnless { sendReceipt?.state == "submitted" },
                            receiptKind = if (startsTurn && !acceptedTurnId.isNullOrBlank()) "started" else sendReceipt?.kind.orEmpty())))
                    confirm(owner, attempt, sendReceipt?.let { listOf(RemoteInputReceipt(it.clientId, it.turnId, it.messageId, it.kind, it.state)) }.orEmpty())
                    if ((startsTurn || sendReceipt?.state == "submitted" || !snapshot.capabilities.live) &&
                        !snapshot.isDraft && selected == selectionEpoch() && mutableState.value.owner == owner) refresh()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val rejected = !uploadComplete || error is FiloInputException ||
                    error is FiloHttpException && error.status in setOf(400, 401, 403, 404, 409, 413, 415, 429)
                if (!rejected && stillSubmitting() && !snapshot.isDraft && !snapshot.selectedAdapter.legacy && snapshot.verifiedSessionAccess &&
                    selected == selectionEpoch() && sameSource(snapshot, client) && mutableState.value.owner == owner) {
                    // A transport failure can follow a committed turn. Check the latest native
                    // receipt once without ever sending the input again.
                    try {
                        val page = client.conversation(snapshot.session!!.id)
                        val access = page.access
                        if (stillSubmitting() && access != null && access.binding.isNotBlank() &&
                            access.nativeScopeId == snapshot.selectedAdapter.nativeScopeId &&
                            access.canonicalSessionRef == snapshot.session.access?.canonicalSessionRef) {
                            val recoveredPage = mutableState.value
                            if (recoveredPage.owner == owner && recoveredPage.confirmationPath == attempt.accessKey) {
                                val latest = if (page.queued.any { it.matches(attempt) })
                                    recoveredPage.copy(queued = page.queued) else recoveredPage
                                publishPage(latest, page.inputReceipts + page.nodes.filter {
                                    it.role == "user" && it.clientId == attempt.clientId
                                }.map { RemoteInputReceipt(attempt.clientId, it.turnId, it.id) })
                            }
                            val recovered = mutableState.value.attempts[owner]
                            if (recovered?.clientId == attempt.clientId &&
                                (recovered.releasesComposer || recovered.delivery == RemoteDelivery.ACCEPTED)) {
                                if (selected == selectionEpoch() && visible() && mutableState.value.owner == owner) refresh()
                                return@launch
                            }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Keep the original unconfirmed outcome. */ }
                }
                if (!stillSubmitting()) return@launch
                if (rejected && pendingEdit?.first == attempt.clientId) pendingEdit = null
                val failure = report("send_failed", error, false)
                if (!sameSource(snapshot, client)) return@launch
                val current = mutableState.value.attempts[owner]
                if (current?.clientId == attempt.clientId && current.delivery == RemoteDelivery.SUBMITTING) {
                    if (failure != null) notify(RemoteNotice("send_failed", failure, selected,
                        remoteErrorDetail(error).takeIf { rejected }, if (rejected) remoteErrorCode(error) else "delivery_unconfirmed"))
                    mutableState.value = mutableState.value.copy(
                        failure = if (selected == selectionEpoch() && mutableState.value.owner == owner &&
                            mutableState.value.accessOwner == snapshot.accessOwner &&
                            failure == RemoteFailure.SESSION_BUSY) failure else mutableState.value.failure,
                        attempts = mutableState.value.attempts +
                            (owner to current.copy(delivery = if (rejected) RemoteDelivery.REJECTED else RemoteDelivery.UNKNOWN)))
                    // A transition can still win after the tap. Re-read only the original
                    // selection on conflict. Never replay a write with a replacement grant.
                    if (error is FiloHttpException && error.status == 409 && !snapshot.isDraft &&
                        snapshot.selectedAdapter.usesDesktopTurnGrant && selected == selectionEpoch() &&
                        mutableState.value.accessOwner == snapshot.accessOwner && visible()) refresh()
                }
            }
        }
    }

    private fun confirm(owner: String, attempt: RemoteAttempt, receipts: List<RemoteInputReceipt>) {
        val snapshot = mutableState.value
        if (snapshot.owner == owner && snapshot.attempts[owner]?.clientId == attempt.clientId) {
            publishPage(snapshot, receipts)
        }
    }

    /** Publish the projected row, composer and attempt together, even when HTTP and live events race. */
    fun publishPage(snapshot: RemoteState, receipts: List<RemoteInputReceipt>) {
        val settled = reconcile(snapshot, receipts)
        mutableState.value = replyWait.project(settled, selectionEpoch())
        val attempt = settled.attempts[settled.owner] ?: return
        val (clientId, cancel) = pendingEdit ?: return
        if (clientId == attempt.clientId && (attempt.delivery == RemoteDelivery.ACCEPTED || attempt.releasesComposer)) {
            pendingEdit = null
            cancel()
        }
    }

    // Never use the displayed text: another device or the next send can have the same draft.
    private fun RemoteQueuedMessage.matches(attempt: RemoteAttempt) =
        id.isNotBlank() && clientId.isNotBlank() && clientId == attempt.clientId

    private fun reconcile(snapshot: RemoteState, receipts: List<RemoteInputReceipt>): RemoteState {
        val owner = snapshot.owner ?: return snapshot
        val current = snapshot.attempts[owner] ?: return snapshot
        if (current.accessKey != snapshot.confirmationPath || current.delivery == RemoteDelivery.DELIVERED) return snapshot
        val queued = current.delivery == RemoteDelivery.QUEUED || snapshot.queued.any { it.matches(current) }
        val observation = receipts.firstOrNull { it.clientId == current.clientId && it.kind == "submitted_observed" }
        if (!queued && observation != null && observation.state !in setOf("submitted", "observed")) {
            val delivery = if (observation.state == "rejected") RemoteDelivery.REJECTED else RemoteDelivery.UNKNOWN
            return snapshot.copy(attempts = snapshot.attempts +
                (owner to current.copy(delivery = delivery, receiptKind = observation.kind)))
        }
        val receipt = receipts.firstOrNull { it.clientId == current.clientId &&
            (it.kind == "submitted_observed" && it.state == "observed" && (it.turnId.isNotBlank() || it.messageId.isNotBlank()) ||
                it.kind == "" && it.turnId.isNotBlank() && it.messageId.isNotBlank() && (current.turnId == null || current.turnId == it.turnId)) }
        val turn = receipt?.turnId?.takeIf { it.isNotBlank() } ?: current.turnId
        val messageId = receipt?.messageId?.takeIf { it.isNotBlank() } ?: current.observedMessageId
        val message = snapshot.nodes.firstOrNull { node ->
            node.role == "user" && (turn == null || turn == node.turnId) &&
                (node.clientId == current.clientId || node.clientId.isNullOrBlank() && current.receiptKind == "started" && turn != null)
        }
        // Queue ownership releases the composer independently of a later scroll target.
        // A generic submitted receipt alone is not evidence that the source exposes a queue.
        val pending = current.copy(
            receiptKind = receipt?.kind ?: observation?.kind ?: current.receiptKind,
            turnId = turn, observedMessageId = messageId)
        val target = snapshot.entranceTarget(pending, message)
        if (target == null && !queued && receipt == null && observation == null && message == null) return snapshot
        val next = when {
            target != null -> pending.copy(delivery = RemoteDelivery.DELIVERED, scrollSelection = null)
            queued -> pending.copy(delivery = RemoteDelivery.QUEUED)
            else -> pending.copy(delivery = RemoteDelivery.ACCEPTED)
        }
        if (target != null && visible() && current.scrollSelection == selectionEpoch()) {
            replyWait.begin(snapshot, target, next, selectionEpoch())
            scrollRequests.requestAbsoluteBottomAfter(owner, target)
        }
        val updated = snapshot.copy(attempts = snapshot.attempts + (owner to next))
        if (!next.releasesComposer || current.releasesComposer) return updated
        val (consumed, kept) = snapshot.attachments[owner].orEmpty().partition { it.localId in current.attachmentIds }
        attachmentStore.reclaimDraftFiles(consumed)
        return updated.copy(
            attachments = if (kept.isEmpty()) snapshot.attachments - owner else snapshot.attachments + (owner to kept),
            drafts = if (!current.draftEdited && snapshot.drafts[owner] == current.text) snapshot.drafts - owner else snapshot.drafts,
        )
    }

    private fun RemoteState.entranceTarget(attempt: RemoteAttempt, message: RemoteMessageNode?): String? {
        val turn = attempt.turnId
        val id = attempt.observedMessageId
        val group = messageGroups.firstOrNull { group ->
            group.nodes.any { node ->
                if (message != null) node.id == message.id
                else node.role == "user" && node.clientId.isNullOrBlank() && (turn == null || node.turnId == turn) &&
                    (if (id != null) id == node.id || id == node.nativeId
                    else attempt.receiptKind == "submitted_observed" && turn != null)
            }
        }
        if (group != null) return group.stub.id
        // A bounded page can already have advanced past the confirmed input. Only
        // follow an answer from that same turn, never the previous conversation tail.
        if (historyCursor == null || id == null || turn == null) return null
        return messageGroups.lastOrNull()?.takeIf { group ->
            group.stub.runId == turn && group.nodes.any {
                it.role == "assistant" && it.turnId == turn && it.compaction == null && it.visibleInTimeline()
            }
        }?.stub?.id
    }
}

package com.newoether.agora.remote

import com.newoether.agora.viewmodel.ScrollRequestCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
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
    fun send() {
        val snapshot = mutableState.value
        if (!visible() || snapshot.controlling || snapshot.controlPending || snapshot.isStopping || snapshot.settingsPending ||
            settingsConflict(snapshot) || !snapshot.canSend) return
        val owner = snapshot.owner ?: return
        val client = clientFor(snapshot) ?: return
        val text = snapshot.drafts[owner].orEmpty()
        val attachments = snapshot.attachments[owner].orEmpty()
        val previous = snapshot.attempts[owner]
        if ((text.isBlank() && attachments.isEmpty()) || previous?.delivery in
            setOf(RemoteDelivery.SUBMITTING, RemoteDelivery.ACCEPTED) ||
            previous?.delivery == RemoteDelivery.UNKNOWN && previous.accessKey != snapshot.attemptAccessKey) return
        if (snapshot.isDraft && snapshot.capabilities.models && snapshot.settingsModel == null) {
            report("models_failed", FiloInputException(), true)
            return
        }
        if (attachments.isNotEmpty() && !snapshot.capabilities.uploads) return
        if (attachments.any { it.importState != com.newoether.agora.model.AttachmentImportState.READY }) {
            report("send_failed", RemoteAttachmentException("Finish or remove pending attachments before sending"), true)
            return
        }
        val selected = selectionEpoch()
        val attempt = RemoteAttempt(UUID.randomUUID().toString(), text, RemoteDelivery.SUBMITTING,
            accessKey = snapshot.attemptAccessKey,
            receiptKind = if (snapshot.selectedAdapter.family == "claude" && !snapshot.isDraft) "submitted_observed" else "")
        mutableState.value = snapshot.copy(attempts = snapshot.attempts + (owner to attempt))
        scope.launch {
            var uploadComplete = false
            try {
                if (!sameSource(snapshot, client)) return@launch
                val uploads = attachments.map { client.upload(it) }
                uploadComplete = true
                if (!sameSource(snapshot, client)) throw FiloInputException()
                var acceptedTurnId: String?
                var sendReceipt: RemoteSendReceipt? = null
                val startsTurn = snapshot.selectedAdapter.id == "codex-desktop" && (snapshot.isDraft || snapshot.capabilities.idleSend && snapshot.runtime?.isRunning != true)
                if (snapshot.isDraft) {
                    val settings = snapshot.settingsModel?.let {
                        RemoteSettings(it.id, snapshot.selectedEffort, snapshot.selectedServiceTier,
                            updateServiceTier = it.serviceTiers != null)
                    }
                    val permission = snapshot.draftPermission?.takeIf { it.first == owner }?.second
                    val created = client.create(text, attempt.clientId, uploads.map { it.id },
                        if (permission == null) settings else (settings ?: RemoteSettings()).copy(draftPermission = permission))
                    if (!sameSource(snapshot, client)) return@launch
                    if (!snapshot.selectedAdapter.legacy) {
                        val access = requireNotNull(created.access)
                        require(access.nativeScopeId == snapshot.selectedAdapter.nativeScopeId &&
                            access.canonicalSessionRef.isNotBlank())
                    }
                    acceptedTurnId = created.acceptedTurnId
                    val createdState = snapshot.copy(session = created, draftSessionId = null)
                    val key = snapshot.sessionKey(created.id)
                    val canonical = createdState.canonicalOwner(created)
                    mutableState.value = mutableState.value.copy(sessionOwners = mutableState.value.sessionOwners +
                        (key to owner) + (canonical to owner))
                    if (selected == selectionEpoch() && mutableState.value.accessOwner == snapshot.accessOwner &&
                        mutableState.value.attempts[owner]?.clientId == attempt.clientId) {
                        mutableState.value = mutableState.value.copy(session = created, lastKnownModel = snapshot.selectedModel)
                        refresh()
                    }
                } else {
                    // Navigation never transfers an admitted write to a different native route.
                    if (snapshot.selectedAdapter.family == "claude" || snapshot.selectedAdapter.id == "codex-desktop") {
                        sendReceipt = client.sendReceipt(snapshot.session!!.id, text, attempt.clientId, uploads.map { it.id })
                        acceptedTurnId = sendReceipt.turnId.takeIf { it.isNotBlank() }
                    } else acceptedTurnId = client.send(snapshot.session!!.id, text, attempt.clientId, uploads.map { it.id })
                }
                if (!sameSource(snapshot, client)) return@launch
                val current = mutableState.value.attempts[owner]
                if (current?.clientId == attempt.clientId && current.delivery == RemoteDelivery.SUBMITTING) {
                    mutableState.value = mutableState.value.copy(attempts = mutableState.value.attempts +
                        (owner to current.copy(delivery = if (sendReceipt?.state == "unconfirmed") RemoteDelivery.UNKNOWN else RemoteDelivery.ACCEPTED,
                            turnId = acceptedTurnId, receiptKind = if (startsTurn && !acceptedTurnId.isNullOrBlank()) "started" else sendReceipt?.kind.orEmpty())))
                    confirm(owner, attempt, sendReceipt?.let { listOf(RemoteInputReceipt(it.clientId, it.turnId, it.messageId, it.kind, it.state)) }.orEmpty())
                    if (startsTurn && !snapshot.isDraft && selected == selectionEpoch() && mutableState.value.owner == owner) refresh()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val rejected = !uploadComplete || error is FiloInputException ||
                    error is FiloHttpException && error.status in setOf(400, 401, 403, 404, 409, 413, 415, 429)
                if (!rejected && !snapshot.isDraft && snapshot.selectedAdapter.id == "codex-desktop" &&
                    selected == selectionEpoch() && sameSource(snapshot, client) && mutableState.value.owner == owner) {
                    // A transport failure can follow a committed turn. Check the latest native
                    // receipt once without ever sending the input again.
                    try {
                        val page = client.conversation(snapshot.session!!.id)
                        if (sameSource(snapshot, client) && page.access?.canonicalSessionRef == snapshot.session.access?.canonicalSessionRef) {
                            confirm(owner, attempt, page.inputReceipts + page.nodes.filter {
                                it.role == "user" && it.clientId == attempt.clientId
                            }.map { RemoteInputReceipt(attempt.clientId, it.turnId, it.id) })
                            if (mutableState.value.attempts[owner]?.delivery == RemoteDelivery.DELIVERED) {
                                refresh()
                                return@launch
                            }
                        }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* Keep the original unconfirmed outcome. */ }
                }
                val failure = report("send_failed", error, false)
                if (!sameSource(snapshot, client)) return@launch
                val current = mutableState.value.attempts[owner]
                if (current?.clientId == attempt.clientId && current.delivery == RemoteDelivery.SUBMITTING) {
                    if (failure != null) notify(RemoteNotice("send_failed", failure, selected,
                        remoteErrorDetail(error).takeIf { rejected }, if (rejected) remoteErrorCode(error) else "delivery_unconfirmed"))
                    mutableState.value = mutableState.value.copy(
                        failure = if (mutableState.value.owner == owner && mutableState.value.accessOwner == snapshot.accessOwner &&
                            failure == RemoteFailure.SESSION_BUSY) failure else mutableState.value.failure,
                        attempts = mutableState.value.attempts +
                            (owner to current.copy(delivery = if (rejected) RemoteDelivery.REJECTED else RemoteDelivery.UNKNOWN)))
                    // A transition can still win after the tap. Re-read only the original
                    // selection on conflict. Never replay a write with a replacement grant.
                    if (error is FiloHttpException && error.status == 409 && !snapshot.isDraft &&
                        snapshot.selectedAdapter.id == "codex-desktop" && selected == selectionEpoch() &&
                        mutableState.value.accessOwner == snapshot.accessOwner && visible()) refresh()
                }
            }
        }
    }

    fun confirm(owner: String, attempt: RemoteAttempt, receipts: List<RemoteInputReceipt> = emptyList()) {
        val snapshot = mutableState.value
        val current = snapshot.attempts[owner]?.takeIf { it.clientId == attempt.clientId } ?: return
        if (current.delivery == RemoteDelivery.DELIVERED || snapshot.owner != owner ||
            current.accessKey != snapshot.confirmationPath) return
        val observation = receipts.firstOrNull { it.clientId == current.clientId && it.kind == "submitted_observed" }
        if (observation != null && observation.state == "submitted") {
            // The Claude native queue took the prompt exactly like pressing Enter
            // in the terminal, so it is delivered; run the observed-path cleanup.
            snapshot.attachments[owner].orEmpty().forEach { attachmentStore?.remove(it) }
            mutableState.value = snapshot.copy(attachments = snapshot.attachments - owner,
                drafts = if (snapshot.drafts[owner] == attempt.text) snapshot.drafts - owner else snapshot.drafts,
                attempts = snapshot.attempts + (owner to current.copy(delivery = RemoteDelivery.DELIVERED,
                    receiptKind = observation.kind)))
            val queuedTarget = snapshot.messageGroups.lastOrNull()?.stub?.id
            if (queuedTarget != null) scrollRequests.requestAbsoluteBottomAfter(owner, queuedTarget)
            return
        }
        if (observation != null && observation.state != "observed") {
            val delivery = when {
                observation.state == "rejected" -> RemoteDelivery.REJECTED
                else -> RemoteDelivery.UNKNOWN
            }
            mutableState.value = snapshot.copy(attempts = snapshot.attempts +
                (owner to current.copy(delivery = delivery, receiptKind = observation.kind)))
            return
        }
        val message = snapshot.nodes.firstOrNull { it.role == "user" && (it.clientId == attempt.clientId ||
            current.receiptKind == "started" && it.clientId.isNullOrBlank() && it.turnId == current.turnId) &&
            (current.turnId == null || current.turnId == it.turnId) }
        val receipt = receipts.firstOrNull { it.clientId == current.clientId &&
            (it.kind == "submitted_observed" && it.state == "observed" && (it.turnId.isNotBlank() || it.messageId.isNotBlank()) ||
                it.kind == "" && it.turnId.isNotBlank() && it.messageId.isNotBlank() && (current.turnId == null || current.turnId == it.turnId)) }
        if (message == null && receipt == null) return
        snapshot.attachments[owner].orEmpty().forEach { attachmentStore?.remove(it) }
        mutableState.value = snapshot.copy(attachments = snapshot.attachments - owner,
            drafts = if (snapshot.drafts[owner] == attempt.text) snapshot.drafts - owner else snapshot.drafts,
            attempts = snapshot.attempts + (owner to current.copy(delivery = RemoteDelivery.DELIVERED, receiptKind = receipt?.kind ?: current.receiptKind)))
        val target = message?.let { it.nativeId ?: it.id } ?: snapshot.messageGroups.lastOrNull()?.stub?.id
        if (target != null) scrollRequests.requestAbsoluteBottomAfter(owner, target)
    }
}

package com.newoether.agora.viewmodel

import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.model.SelectedAttachment
import java.io.File
import kotlinx.coroutines.withContext

/** Called with the owner mutex held. The previous generation stays valid until persistence succeeds. */
internal suspend fun commitDeliveryLocked(
    session: ComposerOwnerSession, drafts: ComposerDraftController, capability: AttachmentPolicy,
    ownerId: String, attachmentId: String, link: Boolean, pages: Set<Int>?, frames: Int?, intervalMs: Long?,
    reload: suspend () -> Unit,
): SelectedAttachment? {
    if (session.frozenSubmissionId != null || attachmentId in session.transientAttachmentIds) {
        return null
    }
    val current = session.state.value
    val item = current.attachments.firstOrNull { it.localId == attachmentId && it.canReconfigure() }
        ?: return null

    if (link && !capability.links) return null
    if (!link && (!item.canEmbed() || item.type != "file" && !capability.vision)) return null
    if (!link && item.type == "pdf" &&
        (pages.isNullOrEmpty() || pages.any { it !in 0 until (item.pageCount ?: 0) })
    ) return null
    if (!link && item.type == "video" &&
        (frames == null || frames < 2 || intervalMs == null || intervalMs !in 0..Long.MAX_VALUE / 1000)
    ) return null
    if (link && item.storage.isLocalSandbox && item.importState != AttachmentImportState.FAILED) {
        return null
    }
    val source = File(checkNotNull(item.draftOriginal))
    val size = withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (source.isFile && source.canRead()) source.length() else null
    } ?: return null
    val replacement = item.asProcessing().copy(
        storage = if (link) com.newoether.agora.model.AttachmentStorage.LOCAL_SANDBOX_PENDING
            else com.newoether.agora.model.AttachmentStorage.APP_PRIVATE,
        localPath = source.absolutePath, sandboxPath = null, imageArtifacts = emptyList(),
        pixelWidth = null, pixelHeight = null, mimeType = item.originalMimeType ?: item.mimeType,
        fileSize = size, selectedPages = pages?.takeIf { !link && item.type == "pdf" },
        originalPages = if (!link && item.type == "pdf") pages else item.originalPages,
        frameCount = if (!link && item.type == "video") frames else item.frameCount,
        sliceIntervalMs = if (!link && item.type == "video") intervalMs else item.sliceIntervalMs,
    )
    val next = durableAttachmentProjection(session.durable, current, attachmentId, replacement)
    val result = drafts.persist(ownerId, session.durable.revision, current.text, next)
    if (!result.succeeded || !result.matchesRequested) {
        if (result.succeeded) reload()
        return null
    }
    session.durable = session.durable.copy(text = current.text, revision = result.revision, attachments = next)
    session.publish(current.replaceAttachment(replacement).copy(
        revision = result.revision, pdfPreviewProgress = current.pdfPreviewProgress - attachmentId,
    ))
    return replacement
}

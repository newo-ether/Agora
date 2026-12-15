package com.newoether.agora.webui

import com.newoether.agora.viewmodel.ConversationComposerController

internal suspend fun applyAttachmentCommand(
    command: WebSyncCommand, composers: ConversationComposerController, owner: String,
) {
    val id = command.attachmentId ?: return
    val attachment = composers.state(owner).value.attachments.firstOrNull { it.localId == id }
        ?: return
    when (command.type) {
        "attachment_link", "attachment_embed" -> composers.changeDelivery(
            owner, id, command.type == "attachment_link", command.pages.toSet(), command.frameCount, command.intervalMs,
        )
        "attachment_remove" -> composers.remove(owner, id)
        "attachment_retry" -> composers.retry(owner, id)
        "attachment_pdf" -> {
            val pages = command.pages.toSet()
            if (attachment.type == "pdf" && !attachment.storage.isLocalSandbox && attachment.importState == com.newoether.agora.model.AttachmentImportState.PROCESSING &&
                attachment.selectedPages == null && pages.isNotEmpty() && pages.all { it in 0 until (attachment.pageCount ?: 0) }) {
                composers.configurePdf(owner, id, pages)
            }
        }
        "attachment_video" -> {
            val frames = command.frameCount
            val interval = command.intervalMs
            if (attachment.type == "video" && attachment.importState == com.newoether.agora.model.AttachmentImportState.PROCESSING &&
                attachment.storage != com.newoether.agora.model.AttachmentStorage.LOCAL_SANDBOX_PENDING &&
                attachment.frameCount == null && frames != null && frames >= 2 && interval != null && interval in 0..Long.MAX_VALUE / 1000) {
                composers.configureVideo(owner, id, frames, interval)
            }
        }
    }
}

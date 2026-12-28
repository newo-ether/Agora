package com.newoether.agora.viewmodel

import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.model.AttachmentItem
import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.Participant
import com.newoether.agora.model.RunEffectIdentity
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

/**
 * Stable ID of a user image attachment, derived from its completed artifact's file name.
 *
 * The name is fixed when the artifact is published on first send, so replay, Regenerate and
 * retries see the same ID without a stored field. It is never a content digest
 * (image-processing.md). Legacy URI references have no ID.
 */
internal fun imageAttachmentId(path: String): String? {
    if (!path.startsWith("/")) return null
    val stem = File(path).nameWithoutExtension.filter(Char::isLetterOrDigit).lowercase()
    return stem.takeIf(String::isNotEmpty)?.let { "img_" + it.takeLast(12) }
}

/** Ordinary (non-Sandbox) user image items with the artifact path the Provider receives. */
internal fun userImageAttachments(
    entity: MessageEntity,
    metadata: AttachmentMeta?,
): List<Pair<AttachmentItem, String>> {
    if (entity.participant != Participant.USER || metadata == null) return emptyList()
    return metadata.items.mapNotNull { item ->
        if (item.type != "image" || item.storage.isLocalSandbox || item.unavailable) return@mapNotNull null
        val path = item.imageArtifacts.firstOrNull()?.path?.takeIf(String::isNotBlank)
            ?: item.imageIndex?.let(entity.images::getOrNull)
        path?.takeIf { imageAttachmentId(it) != null }?.let { item to it }
    }
}

/**
 * API-only text that lets the model name an image in tool arguments. It never depends on settings
 * or runtime state. A bare ID alone was not enough: models passed it without knowing it resolves.
 */
internal fun imageAttachmentReference(item: AttachmentItem, path: String): String =
    "\n\n[Image attachment ${item.fileName ?: "image"}: attachment_id=${imageAttachmentId(path)}. " +
        "Pass this ID as a tool's image value to send the image itself.]"

/** Artifact path per requested ID; IDs that match nothing, or two distinct artifacts, are omitted. */
internal fun userImageAttachmentPaths(
    entities: List<MessageEntity>,
    attachmentIds: Set<String>,
): Map<String, String> =
    entities.asSequence().flatMap { entity ->
        val metadata = entity.attachmentMeta?.let { json ->
            runCatching { Json.decodeFromString<AttachmentMeta>(json) }.getOrNull()
        }
        userImageAttachments(entity, metadata).asSequence().map { it.second }
    }.distinct().mapNotNull { path -> imageAttachmentId(path)?.takeIf(attachmentIds::contains)?.let { it to path } }
        .groupBy({ it.first }, { it.second }).mapNotNull { (id, paths) -> paths.singleOrNull()?.let { id to it } }
        .toMap()

/**
 * Ownership boundary for MCP image arguments: the calling Run's Provider path.
 *
 * The path is anchored on the Run's newest durable row, as dispatch anchors its request, and never
 * on the UI branch selection. Other conversations, other branches and images before the latest
 * Compact do not resolve, and a resolved file must stay inside app-private storage.
 */
internal suspend fun findRunImageAttachments(
    conversations: ConversationRepository,
    loader: DurableSelectedContextLoader,
    privateRoot: File,
    identity: RunEffectIdentity,
    attachmentIds: Set<String>,
): Map<String, File> {
    val anchor = conversations.getMessagesForRuns(listOf(identity.runId))
        .filter { it.conversationId == identity.conversationId }
        .maxWithOrNull(compareBy(MessageEntity::runSequence, MessageEntity::timestamp))
        ?: return emptyMap()
    val entities = loader.load(
        DurableSelectedContextRequest(
            conversationId = identity.conversationId,
            anchorMessageId = anchor.id,
            includeStoredTranscriptions = false,
        ),
    ).entities
    val paths = userImageAttachmentPaths(entities, attachmentIds)
    return withContext(Dispatchers.IO) {
        val root = privateRoot.canonicalPath + File.separator
        paths.mapNotNull { (id, path) ->
            File(path).canonicalFile.takeIf { it.path.startsWith(root) }?.let { id to it }
        }.toMap()
    }
}

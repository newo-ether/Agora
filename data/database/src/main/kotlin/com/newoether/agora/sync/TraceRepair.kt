package com.newoether.agora.sync

import com.newoether.agora.data.local.DatabaseConstants
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.ImageArtifact
import com.newoether.agora.model.MessageSegment
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Repair only typed local attachment references and fields that were elided by older peers.
// Retain provider-private state and live device bindings that never belonged in a SyncChat.
internal fun MessageEntity.repaired(
    paths: Map<String, String>,
    original: TreeContent?,
    originalText: String,
): MessageEntity {
    fun path(raw: String): String {
        val replacement = paths[raw.removePrefix("file://")] ?: return raw
        return if (raw.startsWith("file://")) "file://$replacement" else replacement
    }
    fun repair(image: ImageArtifact) = image.copy(path = path(image.path))
    val segments = toolCallJson?.takeIf(String::isNotBlank)?.let { raw ->
        Json.encodeToString(Json.decodeFromString<List<MessageSegment>>(raw).mapIndexed { i, local ->
            val segment = original?.segments?.get(i) ?: local
            local.copy(
                content = segment.content,
                toolName = segment.toolName,
                toolArgs = segment.toolArgs,
                toolResult = segment.toolResult,
                toolCallId = segment.toolCallId,
                toolTarget = segment.toolTarget,
                toolDisplayName = segment.toolDisplayName,
                toolResultText = segment.toolResultText,
                toolStructuredResult = segment.toolStructuredResult,
                toolTranscription = segment.toolTranscription,
                errorCode = segment.errorCode,
                toolImages = local.toolImages.map(::repair),
            )
        })
    }
    val meta = attachmentMeta?.takeIf(String::isNotBlank)?.let { raw ->
        val existing = Json.decodeFromString<AttachmentMeta>(raw)
        Json.encodeToString(existing.copy(items = existing.items.mapIndexed { i, local ->
            val item = original?.attachmentMeta?.items?.get(i) ?: local
            local.copy(
                originalUri = local.originalUri?.let(::path),
                fileName = item.fileName,
                mimeType = item.mimeType,
                transcription = item.transcription,
                imageArtifacts = local.imageArtifacts.map(::repair),
            )
        }))
    }
    val updated = copy(
        text = originalText, thoughts = original?.thoughts ?: thoughts, thoughtTitle = original?.thoughtTitle ?: thoughtTitle,
        images = images.map(::path), toolCallJson = segments, attachmentMeta = meta,
        inputTokenCount = original?.inputTokenCount ?: inputTokenCount,
        cachedInputTokenCount = original?.cachedInputTokenCount ?: cachedInputTokenCount,
        cacheWriteInputTokenCount = original?.cacheWriteInputTokenCount ?: cacheWriteInputTokenCount,
        uncachedInputTokenCount = original?.uncachedInputTokenCount ?: uncachedInputTokenCount,
        outputTokenCount = original?.outputTokenCount ?: outputTokenCount,
        reasoningTokenCount = original?.reasoningTokenCount ?: reasoningTokenCount,
        generationDurationMs = original?.generationDurationMs ?: generationDurationMs,
    )
    require(segments == null || segments.toByteArray().size <= DatabaseConstants.MAX_PERSISTED_SEGMENTS_BYTES)
    val size = listOfNotNull(segments, meta, updated.text, updated.thoughts, updated.thoughtTitle, modelName)
        .sumOf { it.toByteArray().size } + updated.images.sumOf { it.toByteArray().size }
    require(size <= 1_500_000)
    return updated
}

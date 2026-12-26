package com.newoether.agora.sync

import com.newoether.agora.data.local.DatabaseConstants
import com.newoether.agora.data.local.MessageEntity
import com.newoether.agora.data.local.SyncMessageRow
import com.newoether.agora.model.AttachmentItem
import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.ImageArtifact
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.model.ModelConstants
import com.newoether.agora.model.Participant
import com.newoether.agora.model.sync.SyncMessage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

// Reuse validated references only for the exact immutable wire row. Never retain
// parsed tool arguments or results. An absent weak key just costs another decode.
internal data class DetailLinks(val kind: String?, val prefix: String, val media: Set<String>, val calls: Set<String>)
private val checked = java.util.WeakHashMap<SyncMessage, DetailLinks>()

internal fun rememberLinks(row: SyncMessage, links: DetailLinks) {
    synchronized(checked) {
        if (checked.size >= 16384) checked.clear()
        checked[row] = links
    }
}

internal fun SyncMessage.checkedLinks(): DetailLinks {
    synchronized(checked) { checked[this]?.let { return it } }
    val body = TreeContent.parse(this, true)
    val links = DetailLinks(body.kind, body.prefix, body.paths().mapTo(hashSetOf(), ::mediaHash),
        body.segments.mapNotNullTo(hashSetOf()) { it.toolRoundId })
    rememberLinks(this, links)
    return links
}

private val kinds = mapOf(
    "tool" to ModelConstants.TOOL_MSG_PREFIX,
    "result" to ModelConstants.RESULT_MSG_PREFIX,
    "compact" to ModelConstants.COMPACT_MSG_PREFIX,
)
private val states = setOf("succeeded", "empty", "failed", "stopped")
private val segmentTypes = setOf("answer", "thought", "tool", "citation", "transcription", "error")

internal fun SyncMessageRow.portableText(): String = text

private fun String.displayName(): String {
    val name = substringAfterLast('/').substringAfterLast('\\')
    require(':' !in name && '\u0000' !in name && name != "." && name != "..")
    return name
}

private fun MessageSegment.portable(includeTarget: Boolean): MessageSegment {
    require(type in segmentTypes)
    return MessageSegment(
        type = type,
        content = content,
        toolName = toolName,
        toolArgs = toolArgs,
        toolResult = toolResult,
        toolCallId = toolCallId,
        durationMs = durationMs,
        toolState = toolState?.let { if (it in states) it else "stopped" },
        toolDisplayName = toolDisplayName,
        toolTarget = toolTarget.takeIf { includeTarget },
        toolResultText = toolResultText,
        toolStructuredResult = toolStructuredResult,
        toolImages = toolImages,
        toolTranscription = toolTranscription,
        toolRoundId = toolRoundId,
        errorCode = errorCode,
    )
}

private fun AttachmentItem.portable(): AttachmentItem {
    require(type in setOf("image", "video", "pdf", "file", "audio"))
    val copyOriginal = storage == AttachmentStorage.APP_PRIVATE &&
        (originalUri?.startsWith("file://") == true || originalUri?.startsWith("/") == true)
    return AttachmentItem(
        originalUri = originalUri.takeIf { copyOriginal },
        type = type,
        fileName = fileName?.displayName(),
        mimeType = mimeType,
        imageIndex = imageIndex,
        pageCount = pageCount,
        pixelWidth = pixelWidth,
        pixelHeight = pixelHeight,
        textContent = textContent,
        transcription = transcription,
        fileSize = fileSize,
        unavailable = unavailable || (!copyOriginal && type in setOf("file", "video", "audio") && textContent == null),
        imageArtifacts = imageArtifacts,
    )
}

// No provider continuation items, credentials, tool target, launcher, source or task metadata.
@Serializable
internal data class TreeContent(
    val kind: String? = null,
    val thoughts: String? = null,
    val thoughtTitle: String? = null,
    val thoughtTimeMs: Long? = null,
    val tokenCount: Int = 0,
    val consumedAtPass: Int? = null,
    val segments: List<MessageSegment> = emptyList(),
    val images: List<String> = emptyList(),
    val attachmentMeta: AttachmentMeta? = null,
    val inputTokenCount: Int? = null,
    val cachedInputTokenCount: Int? = null,
    val cacheWriteInputTokenCount: Int? = null,
    val uncachedInputTokenCount: Int? = null,
    val outputTokenCount: Int? = null,
    val reasoningTokenCount: Int? = null,
    val generationDurationMs: Long? = null,
) {
    val prefix: String get() = kind?.let(kinds::getValue).orEmpty()
    fun encoded(): String? = if (this == TreeContent()) null else Json.encodeToString(this)

    fun mapPaths(map: (String) -> String, round: (String) -> String): TreeContent {
        fun artifact(value: ImageArtifact): ImageArtifact {
            require(!value.unavailable && value.sizeBytes in 0..FILE_LIMIT)
            require(value.mimeType.startsWith("image/") && value.mimeType.length <= 128)
            require((value.width ?: 0) >= 0 && (value.height ?: 0) >= 0)
            return value.copy(path = map(value.path), policyVersion = 0)
        }
        return copy(
            images = images.map(map),
            segments = segments.map { item ->
                item.copy(
                    toolRoundId = item.toolRoundId?.let(round),
                    toolImages = item.toolImages.map(::artifact),
                )
            },
            attachmentMeta = attachmentMeta?.let { meta ->
                AttachmentMeta(meta.items.map { item ->
                    item.copy(
                        originalUri = item.originalUri?.let(map),
                        imageArtifacts = item.imageArtifacts.map(::artifact),
                    )
                })
            },
        )
    }

    fun paths(): Set<String> = buildSet {
        mapPaths({ path -> add(path); path }, { it })
    }

    fun applyTo(message: MessageEntity, media: IncomingMedia, localIds: Map<String, String>): MessageEntity {
        val content = mapPaths(media::resolve, localIds::getValue)
        val toolJson = content.segments.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }
        require(toolJson == null || toolJson.toByteArray().size <= DatabaseConstants.MAX_PERSISTED_SEGMENTS_BYTES)
        val attachments = content.attachmentMeta?.let { meta ->
            Json.encodeToString(AttachmentMeta(meta.items.map {
                it.copy(originalUri = it.originalUri?.let { path -> "file://$path" })
            }))
        }
        val rowBytes = listOfNotNull(toolJson, attachments, message.text, thoughts, thoughtTitle, message.modelName)
            .sumOf { it.toByteArray().size } + content.images.sumOf { it.toByteArray().size }
        require(rowBytes <= 1_500_000)
        return message.copy(
            thoughts = thoughts, thoughtTitle = thoughtTitle, thoughtTimeMs = thoughtTimeMs,
            tokenCount = tokenCount, consumedAtPass = consumedAtPass ?: message.consumedAtPass.takeIf { kind != "result" },
            images = content.images, attachmentMeta = attachments, toolCallJson = toolJson,
            inputTokenCount = inputTokenCount ?: message.inputTokenCount,
            cachedInputTokenCount = cachedInputTokenCount ?: message.cachedInputTokenCount,
            cacheWriteInputTokenCount = cacheWriteInputTokenCount ?: message.cacheWriteInputTokenCount,
            uncachedInputTokenCount = uncachedInputTokenCount ?: message.uncachedInputTokenCount,
            outputTokenCount = outputTokenCount ?: message.outputTokenCount,
            reasoningTokenCount = reasoningTokenCount ?: message.reasoningTokenCount,
            generationDurationMs = generationDurationMs ?: message.generationDurationMs,
        )
    }

    companion object {
        fun read(row: SyncMessageRow, includeTarget: Boolean = false): TreeContent = TreeContent(
            kind = kinds.entries.firstOrNull { row.id.startsWith(it.value) }?.key,
            thoughts = row.thoughts,
            thoughtTitle = row.thoughtTitle,
            thoughtTimeMs = row.thoughtTimeMs,
            tokenCount = row.tokenCount,
            consumedAtPass = row.consumedAtPass?.takeIf { it != 0 },
            inputTokenCount = row.inputTokenCount.takeIf { includeTarget },
            cachedInputTokenCount = row.cachedInputTokenCount.takeIf { includeTarget },
            cacheWriteInputTokenCount = row.cacheWriteInputTokenCount.takeIf { includeTarget },
            uncachedInputTokenCount = row.uncachedInputTokenCount.takeIf { includeTarget },
            outputTokenCount = row.outputTokenCount.takeIf { includeTarget },
            reasoningTokenCount = row.reasoningTokenCount.takeIf { includeTarget },
            generationDurationMs = row.generationDurationMs.takeIf { includeTarget },
            images = row.images,
            attachmentMeta = row.attachmentMeta?.takeIf(String::isNotBlank)?.let {
                AttachmentMeta(Json.decodeFromString<AttachmentMeta>(it).items.map(AttachmentItem::portable))
            },
            segments = row.toolCallJson?.takeIf(String::isNotBlank)?.let {
                Json.decodeFromString<List<MessageSegment>>(it).map { segment -> segment.portable(includeTarget) }
            }.orEmpty(),
        )

        fun parse(message: SyncMessage, includeTarget: Boolean = false): TreeContent {
            val raw = message.detail ?: return TreeContent()
            val data = Json.decodeFromString<TreeContent>(raw)
            require(data.kind == null || data.kind in kinds && message.role == (if (data.kind == "result") 0 else 1))
            require(data.tokenCount >= 0 && (data.thoughtTimeMs ?: 0L) >= 0)
            require(includeTarget || data == data.v2())
            require((data.generationDurationMs ?: 0) >= 0)
            require(listOfNotNull(
                data.inputTokenCount, data.cachedInputTokenCount, data.cacheWriteInputTokenCount,
                data.uncachedInputTokenCount, data.outputTokenCount, data.reasoningTokenCount,
            ).all { it >= 0 })
            require(data.consumedAtPass == null || data.consumedAtPass >= 0 && message.role == 0)
            require(data.segments.all { it.portable(includeTarget) == it && (it.durationMs ?: 0L) >= 0 })
            require(data.attachmentMeta?.items.orEmpty().all { item ->
                item.originalUri?.let(::mediaHash)
                item.storage == AttachmentStorage.APP_PRIVATE && item.sandboxPath == null &&
                    item.warning == null && item.type in setOf("image", "video", "pdf", "file", "audio") &&
                    item.fileName == item.fileName?.displayName() && (item.fileSize ?: 0L) >= 0 &&
                    (item.pixelWidth ?: 0) >= 0 && (item.pixelHeight ?: 0) >= 0 &&
                    (item.imageIndex ?: 0) in 0..data.images.size && (item.pageCount ?: 0) in 0..8192
            })
            data.paths().forEach(::mediaHash)
            return data
        }
    }
}

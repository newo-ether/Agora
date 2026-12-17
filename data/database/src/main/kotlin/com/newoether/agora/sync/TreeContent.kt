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

private val kinds = mapOf(
    "tool" to ModelConstants.TOOL_MSG_PREFIX,
    "result" to ModelConstants.RESULT_MSG_PREFIX,
    "compact" to ModelConstants.COMPACT_MSG_PREFIX,
)
private val states = setOf("succeeded", "empty", "failed", "stopped")
private val segmentTypes = setOf("answer", "thought", "tool", "citation", "transcription", "error")
private val sensitive = Regex(
    """(?i)(?:\b[a-z]:[\\/]|\\\\|file:|content://|(?:^|[\s"'=:])/(?:[^/]|$)|\bbearer\s+|\bsk-[\w-]{8,}|""" +
        """\b(?:authorization|api[_ -]?key|access[_ -]?token|refresh[_ -]?token|password|passwd|cookie|""" +
        """secret|credential|private[_ -]?key|token)["']?\s*[:=]|-----BEGIN [A-Z ]*PRIVATE KEY)""",
)

internal fun String.filtered(replacement: String = "[redacted]"): String =
    if (sensitive.containsMatchIn(this)) replacement else this

internal fun SyncMessageRow.portableText(): String {
    val isTool = id.startsWith(ModelConstants.RESULT_MSG_PREFIX) || id.startsWith(ModelConstants.TOOL_MSG_PREFIX) ||
        (participant == Participant.USER && !toolCallJson.isNullOrBlank() &&
            Json.decodeFromString<List<MessageSegment>>(toolCallJson).any { it.toolResult != null })
    return if (isTool) text.filtered() else text
}

private fun String.displayName(): String {
    val name = substringAfterLast('/').substringAfterLast('\\')
    require(':' !in name && '\u0000' !in name && name != "." && name != "..")
    return name.filtered()
}

private fun MessageSegment.portable(): MessageSegment {
    require(type in segmentTypes)
    return MessageSegment(
        type = type,
        content = if (type in setOf("tool", "thought", "error")) content.filtered() else content,
        toolName = toolName?.filtered(),
        toolArgs = toolArgs?.filtered("{}"),
        toolResult = toolResult?.filtered(),
        toolCallId = toolCallId?.filtered(),
        durationMs = durationMs,
        toolState = toolState?.let { if (it in states) it else "stopped" },
        toolDisplayName = toolDisplayName?.filtered(),
        toolResultText = toolResultText?.filtered(),
        toolStructuredResult = toolStructuredResult?.filtered("{}"),
        toolImages = toolImages,
        toolTranscription = toolTranscription?.filtered(),
        toolRoundId = toolRoundId,
        errorCode = errorCode?.filtered(),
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
        mimeType = mimeType?.filtered(),
        imageIndex = imageIndex,
        pageCount = pageCount,
        pixelWidth = pixelWidth,
        pixelHeight = pixelHeight,
        textContent = textContent,
        transcription = transcription?.filtered(),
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
) {
    val prefix: String get() = kind?.let(kinds::getValue).orEmpty()
    fun encoded(): String? = if (this == TreeContent()) null else Json.encodeToString(this)

    fun mapPaths(map: (String) -> String, round: (String) -> String): TreeContent {
        fun artifact(value: ImageArtifact): ImageArtifact {
            require(!value.unavailable && value.sizeBytes in 0..FILE_LIMIT)
            require(value.mimeType.startsWith("image/") && value.mimeType.length <= 128)
            require(value.mimeType == value.mimeType.filtered() && (value.width ?: 0) >= 0 && (value.height ?: 0) >= 0)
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
        )
    }

    companion object {
        fun read(row: SyncMessageRow): TreeContent = TreeContent(
            kind = kinds.entries.firstOrNull { row.id.startsWith(it.value) }?.key,
            thoughts = row.thoughts?.filtered(),
            thoughtTitle = row.thoughtTitle?.filtered(),
            thoughtTimeMs = row.thoughtTimeMs,
            tokenCount = row.tokenCount,
            consumedAtPass = row.consumedAtPass?.takeIf { it != 0 },
            images = row.images,
            attachmentMeta = row.attachmentMeta?.takeIf(String::isNotBlank)?.let {
                AttachmentMeta(Json.decodeFromString<AttachmentMeta>(it).items.map(AttachmentItem::portable))
            },
            segments = row.toolCallJson?.takeIf(String::isNotBlank)?.let {
                Json.decodeFromString<List<MessageSegment>>(it).map(MessageSegment::portable)
            }.orEmpty(),
        )

        fun parse(message: SyncMessage): TreeContent {
            val raw = message.detail ?: return TreeContent()
            val data = Json.decodeFromString<TreeContent>(raw)
            require(data.kind == null || data.kind in kinds && message.role == (if (data.kind == "result") 0 else 1))
            require(data.thoughts == data.thoughts?.filtered() && data.thoughtTitle == data.thoughtTitle?.filtered())
            require(data.tokenCount >= 0 && (data.thoughtTimeMs ?: 0L) >= 0)
            require(data.consumedAtPass == null || data.consumedAtPass >= 0 && message.role == 0)
            require(data.segments.all { it.portable() == it && (it.durationMs ?: 0L) >= 0 })
            require(data.attachmentMeta?.items.orEmpty().all { item ->
                item.originalUri?.let(::mediaHash)
                item.storage == AttachmentStorage.APP_PRIVATE && item.sandboxPath == null &&
                    item.warning == null && item.type in setOf("image", "video", "pdf", "file", "audio") &&
                    item.fileName == item.fileName?.displayName() && item.mimeType == item.mimeType?.filtered() &&
                    item.transcription == item.transcription?.filtered() && (item.fileSize ?: 0L) >= 0 &&
                    (item.pixelWidth ?: 0) >= 0 && (item.pixelHeight ?: 0) >= 0 &&
                    (item.imageIndex ?: 0) in 0..data.images.size && (item.pageCount ?: 0) in 0..8192
            })
            if (data.kind == "tool" || data.kind == "result" ||
                (message.role == 0 && data.segments.any { it.toolResult != null })
            ) require(message.text == message.text.filtered())
            data.paths().forEach(::mediaHash)
            return data
        }
    }
}

package com.newoether.agora.mcp

import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.tool.ToolImageStore
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Key of the object the model writes inside mcp_call_tool arguments to send a user image. */
internal const val MCP_ATTACHMENT_MARKER = "\$agora_attachment"
internal const val MAX_MCP_ATTACHMENTS_PER_CALL = 10
private const val ENCODING = "encoding"
private const val DATA_URI = "data_uri"
private val ENCODINGS = setOf("base64", DATA_URI)

/** Shape of [com.newoether.agora.viewmodel.imageAttachmentId]; only a resolvable match is replaced. */
private val BARE_ID = Regex("img_[a-z0-9]{1,12}")

/**
 * Resolves attachment IDs among the user images on the calling Run's Provider path. IDs that do not
 * resolve are absent from the result.
 */
typealias McpImageAttachmentLookup =
    suspend (identity: RunEffectIdentity, attachmentIds: Set<String>) -> Map<String, File>

private data class Marker(val id: String, val encoding: String)

/**
 * Replaces attachment references with the completed artifact bytes immediately before dispatch.
 *
 * A reference is a marker object, or a string that is exactly the ID of an image on the Run's path
 * (models paste the ID they were shown). Both default to a data: URL, which carries its MIME type
 * and is what URL-style image parameters accept. A bare string that resolves to nothing is sent
 * unchanged. The persisted tool call keeps the reference, so history, replay and tool cards never
 * carry the payload. Bytes are sent as stored (image-processing.md). A marker that cannot be
 * honoured throws [IllegalArgumentException] with a model-facing message; nothing is dispatched.
 * [identity] is read only when a reference candidate is present.
 */
internal suspend fun substituteMcpAttachments(
    arguments: JsonObject,
    identity: () -> RunEffectIdentity?,
    lookup: McpImageAttachmentLookup?,
): JsonObject {
    val objects = arguments.markerObjects().toList()
    val bareIds = arguments.bareIds().toSet()
    if (objects.isEmpty() && bareIds.isEmpty()) return arguments
    val markers = objects.map { reference ->
        requireNotNull(reference.marker()) {
            "Each attachment reference must be {\"$MCP_ATTACHMENT_MARKER\":\"<attachment_id>\"} " +
                "with an optional \"encoding\" of base64 or data_uri and no other fields"
        }
    }
    val markerIds = markers.map(Marker::id).toSet()
    require((markerIds + bareIds).size <= MAX_MCP_ATTACHMENTS_PER_CALL) {
        "At most $MAX_MCP_ATTACHMENTS_PER_CALL attachments can be sent in one call"
    }
    val run = identity()
    if (run == null || lookup == null) {
        require(markerIds.isEmpty()) { "Attachment references require an active tool run" }
        return arguments
    }
    // One path load per call resolves every candidate together.
    val found = try {
        lookup(run, markerIds + bareIds)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        // A concurrent history change stays a tool error instead of failing the whole Run.
        throw IllegalArgumentException("Attachments could not be resolved: ${error.message}", error)
    }
    markerIds.firstOrNull { it !in found }?.let { id ->
        throw IllegalArgumentException(
            "Unknown attachment_id '$id'. Only images the user attached in this conversation's " +
                "current context can be sent",
        )
    }
    if (found.isEmpty()) return arguments
    var total = 0L
    val images = found.mapValues { (id, file) ->
        val bytes = try {
            withContext(Dispatchers.IO) { readBounded(file) }
        } catch (error: IOException) {
            throw IllegalArgumentException("Attachment '$id' is unavailable: ${error.message}", error)
        }
        val mime = requireNotNull(sniffImageMime(bytes)) {
            "Attachment '$id' is not a PNG, JPEG, GIF or WebP image"
        }
        total += bytes.size
        require(total <= ToolImageStore.MAX_IMAGE_BYTES) {
            "Attachments in one call exceed ${ToolImageStore.MAX_IMAGE_BYTES / (1024 * 1024)} MB"
        }
        mime to bytes
    }
    val encoded = (markers + images.keys.map { Marker(it, DATA_URI) }).distinct().associateWith { marker ->
        val (mime, bytes) = images.getValue(marker.id)
        val base64 = Base64.getEncoder().encodeToString(bytes)
        if (marker.encoding == DATA_URI) "data:$mime;base64,$base64" else base64
    }
    return arguments.replaceReferences(encoded) as JsonObject
}

private fun JsonElement.markerObjects(): Sequence<JsonObject> = when (this) {
    is JsonObject -> if (MCP_ATTACHMENT_MARKER in this) sequenceOf(this)
        else values.asSequence().flatMap { it.markerObjects() }
    is JsonArray -> asSequence().flatMap { it.markerObjects() }
    is JsonPrimitive -> emptySequence()
}

private fun JsonElement.bareIds(): Sequence<String> = when (this) {
    is JsonObject -> if (MCP_ATTACHMENT_MARKER in this) emptySequence()
        else values.asSequence().flatMap { it.bareIds() }
    is JsonArray -> asSequence().flatMap { it.bareIds() }
    is JsonPrimitive -> stringOrNull()?.takeIf(BARE_ID::matches)?.let { sequenceOf(it) }.orEmpty()
}

private fun JsonObject.marker(): Marker? {
    if (keys.any { it != MCP_ATTACHMENT_MARKER && it != ENCODING }) return null
    val id = this[MCP_ATTACHMENT_MARKER].stringOrNull()?.takeIf(String::isNotBlank) ?: return null
    val encoding = if (ENCODING in this) this[ENCODING].stringOrNull() else DATA_URI
    return Marker(id, encoding?.takeIf { it in ENCODINGS } ?: return null)
}

private fun JsonElement?.stringOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Unresolved bare strings have no entry and stay as written. */
private fun JsonElement.replaceReferences(encoded: Map<Marker, String>): JsonElement = when (this) {
    is JsonObject -> marker()?.let { JsonPrimitive(encoded.getValue(it)) }
        ?: JsonObject(mapValues { it.value.replaceReferences(encoded) })
    is JsonArray -> JsonArray(map { it.replaceReferences(encoded) })
    is JsonPrimitive -> stringOrNull()?.let { encoded[Marker(it, DATA_URI)] }?.let(::JsonPrimitive) ?: this
}

/** Artifacts are immutable once published, but the bound must hold even if one is replaced. */
private fun readBounded(file: File): ByteArray {
    if (!file.isFile) throw IOException("file is missing")
    if (file.length() !in 1..ToolImageStore.MAX_IMAGE_BYTES) throw IOException("file size is out of bounds")
    return file.inputStream().use { input ->
        val output = ByteArrayOutputStream(file.length().toInt())
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (output.size() + count > ToolImageStore.MAX_IMAGE_BYTES) {
                throw IOException("file size is out of bounds")
            }
            output.write(buffer, 0, count)
        }
        output.toByteArray()
    }
}

/** MIME from magic bytes; a stored extension or recorded MIME can be wrong for legacy files. */
internal fun sniffImageMime(bytes: ByteArray): String? {
    fun starts(vararg prefix: Int, at: Int = 0) = bytes.size >= at + prefix.size &&
        prefix.indices.all { bytes[at + it] == prefix[it].toByte() }
    return when {
        starts(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
        starts(0xFF, 0xD8, 0xFF) -> "image/jpeg"
        starts(0x47, 0x49, 0x46, 0x38) -> "image/gif"
        starts(0x52, 0x49, 0x46, 0x46) && starts(0x57, 0x45, 0x42, 0x50, at = 8) -> "image/webp"
        else -> null
    }
}

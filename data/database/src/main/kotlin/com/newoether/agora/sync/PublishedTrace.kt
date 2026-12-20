package com.newoether.agora.sync

import com.newoether.agora.data.local.SyncDetail
import com.newoether.agora.model.Participant
import com.newoether.agora.model.sync.SyncMessage

// Only for recognizing an immutable projection published by 2.3.8. Never apply these
// rules to a new message, a newly shared chat or the contents of an incoming trace.
private val legacySensitive = Regex(
    """(?i)(?:\b[a-z]:[\\/]|\\\\|file:|content://|(?:^|[\s"'=:])/(?:[^/]|$)|\bbearer\s+|\bsk-[\w-]{8,}|""" +
        """\b(?:authorization|api[_ -]?key|access[_ -]?token|refresh[_ -]?token|password|passwd|cookie|""" +
        """secret|credential|private[_ -]?key|token)["']?\s*[:=]|-----BEGIN [A-Z ]*PRIVATE KEY)""",
)

private fun String.legacy(replacement: String = "[redacted]") =
    if (legacySensitive.containsMatchIn(this)) replacement else this

private fun TreeContent.legacyProjection() = copy(
    thoughts = thoughts?.legacy(),
    thoughtTitle = thoughtTitle?.legacy(),
    segments = segments.map { segment ->
        segment.copy(
            content = when (segment.type) {
                "tool", "thought", "error" -> segment.content.legacy()
                else -> segment.content
            },
            toolName = segment.toolName?.legacy(),
            toolArgs = segment.toolArgs?.legacy("{}"),
            toolResult = segment.toolResult?.legacy(),
            toolCallId = segment.toolCallId?.legacy(),
            toolDisplayName = segment.toolDisplayName?.legacy(),
            toolResultText = segment.toolResultText?.legacy(),
            toolStructuredResult = segment.toolStructuredResult?.legacy("{}"),
            toolTranscription = segment.toolTranscription?.legacy(),
            errorCode = segment.errorCode?.legacy(),
        )
    },
    attachmentMeta = attachmentMeta?.copy(items = attachmentMeta.items.map {
        it.copy(fileName = it.fileName?.legacy(), mimeType = it.mimeType?.legacy(), transcription = it.transcription?.legacy())
    }),
)

// Literal placeholders in new traces must never qualify for legacy projection matching.
// Version only affected local fingerprints. Neither the saved wire nor the shared ID changes.
internal fun traceFingerprint(text: String, detail: String?): String {
    val digest = commitment(detail)
    val placeholder = text == "[redacted]" || detail?.let { "[redacted]" in it || "{}" in it } == true
    return if (placeholder) "raw:$digest" else digest
}

internal fun SyncDetail.publishedTrace(
    message: SyncMessage,
    body: TreeContent,
    previousDigest: String?,
    updates: MutableList<SyncDetail>,
): SyncMessage? {
    val current = traceFingerprint(message.text, message.detail)
    if (fingerprint == current && message.digest() == previousDigest) return message.copy(detail = wire)
    if (current.startsWith("raw:") && fingerprint == current.removePrefix("raw:") && message.digest() == previousDigest) {
        updates += copy(fingerprint = current)
        return message.copy(detail = wire)
    }
    if (fingerprint.startsWith("raw:") || previousDigest == null) return null
    val pinned = "legacy:" + commitment(message.text, message.detail)
    if (fingerprint.startsWith("legacy:")) {
        if (fingerprint != pinned) return null
    } else if (commitment(body.legacyProjection().encoded()) != fingerprint) return null

    val toolText = body.kind == "tool" || body.kind == "result" ||
        (message.role == Participant.USER.ordinal && body.segments.any { it.toolResult != null })
    val published = message.copy(text = if (toolText) message.text.legacy() else message.text, detail = wire)
    if (published.digest() != previousDigest) return null
    // Pin the actual local contents on first match, so a later edit between two
    // values that 2.3.8 would have redacted identically creates a real revision.
    if (fingerprint != pinned) updates += copy(fingerprint = pinned)
    return published
}

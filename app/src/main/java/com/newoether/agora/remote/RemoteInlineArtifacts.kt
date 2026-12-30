package com.newoether.agora.remote

private val standaloneArtifact = Regex("""(!?)\[([^\]\r\n]*)\]\((.+)\)""")

/** Filo presents a Codex VIS directive as [filename](<workspace path>).
 * Only map it to an existing authenticated slot. Never send its destination to the worker.
 * Also avoid promoting a second standalone download link for the same embedded media.
 */
internal fun RemoteMessage.withInlineArtifacts(): RemoteMessage {
    if (role != "assistant" || phase == "commentary" || artifacts.isEmpty()) return this
    val files = artifacts.take(16).toMutableList()
    val media = files.filter { it.mime.startsWith("video/") || it.mime.startsWith("audio/") }
        .mapNotNull { it.inlineLink }.toSet()
    if (media.isEmpty() && files.none { it.mime == "text/html" }) return this
    var fence: String? = null
    val embedded = mutableSetOf<String>()
    var changed = false
    val body = text.lineSequence().map { line ->
        if (line.startsWith("    ") || line.startsWith('\t')) return@map line
        val trimmed = line.trim()
        val marker = trimmed.firstOrNull()
        if (marker == '`' || marker == '~') {
            val run = trimmed.takeWhile { it == marker }
            if (fence == null && run.length >= 3) fence = run
            else if (fence != null && trimmed == run && run.startsWith(fence!!)) fence = null
            return@map line
        }
        if (fence != null) return@map line
        val match = standaloneArtifact.matchEntire(trimmed) ?: return@map line
        val (image, label, raw) = match.destructured
        val dest = raw.removeSurrounding("<", ">")
        if (dest in media) {
            if (!embedded.add(dest) && image.isEmpty()) {
                changed = true
                return@map ""
            }
            // Only a matching native slot can turn an ordinary file link into an inline player.
            val index = artifacts.indexOfFirst { it.inlineLink == dest }
            if (image.isEmpty() || dest != raw || files[index].inlineLink != dest) {
                val slot = "filo-media-$index-${id.hashCode().toUInt()}." + files[index].name.substringAfterLast('.')
                files[index] = files[index].copy(inlineLink = slot)
                changed = true
                return@map "![]($slot)"
            }
        }
        if (image.isNotEmpty() || dest == raw || label != dest.substringAfterLast('/')) return@map line
        val index = files.indices.singleOrNull { files[it].mime == "text/html" && files[it].name == label }
            ?: return@map line
        val slot = "filo-vis-$index-${id.hashCode().toUInt()}.html"
        files[index] = files[index].copy(inlineLink = slot)
        changed = true
        "![]($slot)"
    }.joinToString("\n")
    // A link inside prose is not a player. Keep its verified attachment visible below
    // the answer, without rewriting the prose or treating the desktop path as local.
    files.forEachIndexed { index, file ->
        val link = file.inlineLink
        if (link != null && link.startsWith("shell://", ignoreCase = true) && link in media && link !in embedded) {
            files[index] = file.copy(inlineLink = null)
        }
    }
    return when {
        changed -> copy(text = body, artifacts = files, streamingTextDeltas = emptyList())
        files != artifacts.take(16) -> copy(artifacts = files)
        else -> this
    }
}

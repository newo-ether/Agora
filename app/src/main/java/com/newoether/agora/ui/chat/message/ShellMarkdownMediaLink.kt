package com.newoether.agora.ui.chat.message

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Scheme for a Markdown image whose bytes live on a configured shell device. */
internal const val SHELL_MEDIA_SCHEME = "shell://"

/** Device name the shell tools use for the on-device sandbox. */
internal const val LOCAL_SANDBOX_SERVER = "Local Sandbox"

/**
 * One parsed `shell://<server>/<path>` destination. [server] matches a shell device name
 * case-insensitively; [path] is the absolute path on that device.
 */
internal data class ShellMediaLink(val server: String, val path: String) {
    /** Identity of the file across spellings that differ only in server case or angle brackets. */
    val key: String get() = "${server.lowercase()}\u0000$path"
}

/**
 * Parses `shell://<server>/<path>`. Both parts are percent-decoded as UTF-8, so a space is `%20`.
 * A path whose first segment is a drive (`F:/out/a.png`) stays a Windows path; any other path is
 * absolute from `/`. Returns null for every other link and for malformed escapes.
 */
internal fun parseShellMediaLink(link: String): ShellMediaLink? {
    val raw = link.trim().removeSurrounding("<", ">")
    if (!raw.regionMatches(0, SHELL_MEDIA_SCHEME, 0, SHELL_MEDIA_SCHEME.length, ignoreCase = true)) return null
    val rest = raw.substring(SHELL_MEDIA_SCHEME.length)
    val slash = rest.indexOf('/')
    if (slash <= 0) return null
    val server = percentDecodePath(rest.substring(0, slash))?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val tail = percentDecodePath(rest.substring(slash + 1)) ?: return null
    if (tail.isBlank() || '\u0000' in tail) return null
    val drive = tail.length >= 2 && tail[0].isLetter() && tail[1] == ':'
    val path = if (drive || tail.startsWith('/')) tail else "/$tail"
    return ShellMediaLink(server, path)
}

// Drive paths are identities for peer display copies only. They grant no local file access.
private fun String.windowsMediaPath() = length > 3 &&
    (this[0] in 'A'..'Z' || this[0] in 'a'..'z') && this[1] == ':' &&
    (this[2] == '/' || this[2] == '\\') && none { it.isISOControl() } &&
    ".." !in replace('\\', '/').split('/')

/** The same supported destination set determines native and browser occurrence ordinals. */
internal fun markdownImageSnapshotKey(link: String): String? {
    if (markdownVideoLink(link) != null || markdownAudioLink(link) != null || markdownHtmlLink(link) != null) return null
    val raw = link.trim().removeSurrounding("<", ">")
    if (raw.windowsMediaPath()) return "windows:$raw"
    if (HTTP_MARKDOWN_IMAGE.matches(raw)) return raw
    return when (val destination = resolveMarkdownDestination(raw)) {
        is MarkdownDestination.File -> destination.identity()
        is MarkdownDestination.Device -> destination.identity()
        else -> null
    }
}

/**
 * Whether an embedded Markdown image is fetched over the network and should report download
 * progress (and tap-to-retry on failure). Phone-local files and Local Sandbox rootfs files load
 * directly from disk without network progress UI.
 */
internal fun markdownImageRequiresDownload(link: String): Boolean {
    if (markdownVideoLink(link) != null || markdownAudioLink(link) != null || markdownHtmlLink(link) != null) {
        return false
    }
    val raw = link.trim().removeSurrounding("<", ">")
    if (raw.windowsMediaPath() || HTTP_MARKDOWN_IMAGE.matches(raw)) return true
    return when (val destination = resolveMarkdownDestination(raw)) {
        is MarkdownDestination.Web -> true
        is MarkdownDestination.Device -> !destination.link.server.equals(LOCAL_SANDBOX_SERVER, ignoreCase = true)
        is MarkdownDestination.File, null -> false
    }
}

private val VIDEO_EXTENSIONS = setOf("mp4", "m4v", "webm", "mov", "mkv", "avi", "3gp", "ogv")
private val AUDIO_EXTENSIONS = setOf("mp3", "wav", "ogg", "oga", "opus", "m4a", "aac", "flac", "amr")
private val HTML_EXTENSIONS = setOf("html", "htm")

/**
 * A shell, HTTP(S) or local storage Markdown destination whose file name declares a video
 * container. Video destinations render as a player card and never join the image snapshot store.
 */
internal fun markdownVideoLink(link: String): String? = markdownMediaLinkWithExtensions(link, VIDEO_EXTENSIONS)

/**
 * A shell, HTTP(S) or local storage Markdown destination whose file name declares an audio
 * container. Audio destinations render as an inline audio card and never join the image snapshot store.
 */
internal fun markdownAudioLink(link: String): String? = markdownMediaLinkWithExtensions(link, AUDIO_EXTENSIONS)

/**
 * A local storage or `shell://` Markdown destination whose file name declares an HTML document.
 * Remote HTTP(S) URLs stay ordinary links and are never embedded as HTML previews.
 */
internal fun markdownHtmlLink(link: String): String? {
    val raw = link.trim().removeSurrounding("<", ">")
    if (raw.isEmpty()) return null
    val extension = raw.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
    if (extension !in HTML_EXTENSIONS) return null
    val supported = parseShellMediaLink(raw) != null ||
        resolveMarkdownDestination(raw) is MarkdownDestination.File
    return raw.takeIf { supported }
}

private fun markdownMediaLinkWithExtensions(link: String, extensions: Set<String>): String? {
    val raw = link.trim().removeSurrounding("<", ">")
    if (raw.isEmpty()) return null
    val extension = raw.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
    if (extension !in extensions) return null
    val supported = (extensions == VIDEO_EXTENSIONS && raw.windowsMediaPath()) ||
        parseShellMediaLink(raw) != null || HTTP_MARKDOWN_IMAGE.matches(raw) ||
        resolveMarkdownDestination(raw) is MarkdownDestination.File
    return raw.takeIf { supported }
}

private val HTTP_MARKDOWN_IMAGE = Regex("""https?://[^\s/?#]+(?:[/?#][^\s]*)?""", RegexOption.IGNORE_CASE)

/**
 * Strict RFC 3986 percent decoding for a path written by hand; `+` stays literal because these are
 * paths, not forms. Returns null when an escape is malformed, so callers can keep the raw spelling.
 */
internal fun percentDecodePath(value: String): String? {
    if ('%' !in value) return value
    val bytes = ByteArrayOutputStream(value.length)
    var index = 0
    while (index < value.length) {
        val char = value[index]
        if (char == '%') {
            if (index + 2 >= value.length) return null
            val high = Character.digit(value[index + 1], 16)
            val low = Character.digit(value[index + 2], 16)
            if (high < 0 || low < 0) return null
            bytes.write(high * 16 + low)
            index += 3
        } else {
            // Copy the literal run at once so surrogate pairs encode as one code point.
            val end = value.indexOf('%', index).takeIf { it >= 0 } ?: value.length
            bytes.write(value.substring(index, end).toByteArray(Charsets.UTF_8))
            index = end
        }
    }
    return try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes.toByteArray()))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }
}

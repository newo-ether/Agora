package com.newoether.agora.ui.chat.message

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

/** Per-card documents and explicit image capabilities; never a general filesystem URL router. */
internal class HtmlPreviewDocument(
    source: String, declaredImages: List<String> = emptyList(), val visualization: Boolean = false,
) {
    val origin = "https://${UUID.randomUUID()}.preview.agora.invalid"
    val rootUrl = "$origin/index.html"
    val frameUrl = "$origin/frame.html"
    val images: Map<String, String>
    val embeddedMedia: List<VisualizationAsset>
    val html: String

    init {
        require(source.length <= if (visualization) 2 * 1024 * 1024 else MAX_SOURCE_CHARS) { "HTML preview is too large" }
        val references = linkedMapOf<String, String>()
        fun capability(link: String): String? {
            val existing = references.entries.firstOrNull { it.value == link }?.key
            return when {
                existing != null -> existing
                parseShellMediaLink(link) == null || references.size >= MAX_IMAGES -> null
                else -> "$origin/image/${references.size}".also { references[it] = link }
            }
        }
        require(declaredImages.size <= MAX_IMAGES) { "Too many HTML images" }
        declaredImages.forEach { require(capability(it) != null) { "Invalid HTML image" } }
        html = if (visualization) source else rewriteHtmlPreviewImages(source, ::capability)
        images = references.toMap()
        embeddedMedia = if (visualization) visualizationAssets(source) else emptyList()
    }

    val contentPolicy: String = if (visualization) {
        "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
            "img-src data: blob:; media-src data: blob:; font-src data:; base-uri 'none'; " +
            "form-action 'none'; sandbox allow-scripts"
    } else "default-src 'none'; " +
        "script-src 'unsafe-inline' ${LIBRARY_ORIGINS.joinToString(" ")}; " +
        "style-src 'unsafe-inline' ${LIBRARY_ORIGINS.joinToString(" ")}; " +
        "img-src data: blob: $origin/image/ https://tile.openstreetmap.org; " +
        "font-src data: ${LIBRARY_ORIGINS.joinToString(" ")}; " +
        "connect-src 'none'; frame-src 'none'; worker-src 'none'; object-src 'none'; " +
        "base-uri 'none'; form-action 'none'; sandbox allow-scripts"

    val wrapperPolicy: String = "default-src 'none'; script-src 'unsafe-inline'; " +
        "style-src 'unsafe-inline'; frame-src $frameUrl; base-uri 'none'; form-action 'none'"

    val connectionPolicy: String = "(response-origin ${
        (LIBRARY_ORIGINS + "https://tile.openstreetmap.org").joinToString(" ") { "\"$it\"" }
    });webrtc=block"

    fun frame(background: String, foreground: String): String = """
        <!doctype html><html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <meta name="referrer" content="no-referrer">
        <style>html,body{margin:0;background:$background;color:$foreground;font-family:system-ui,sans-serif}body{padding:12px;box-sizing:border-box}img,canvas,svg{max-width:100%}</style>
        ${if (visualization) visualizationStyles(background, foreground) else ""}
        </head><body>$html</body></html>
    """.trimIndent()

    fun wrapper(background: String): String = """
        <!doctype html><html><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <meta name="referrer" content="no-referrer">
        <style>html,body{margin:0;width:100%;height:100%;background:$background}iframe{display:block;width:100%;height:100%;border:0}</style>
        </head><body><iframe sandbox="allow-scripts" referrerpolicy="no-referrer" src="$frameUrl"></iframe></body></html>
    """.trimIndent()

    companion object {
        const val MAX_SOURCE_CHARS = 512 * 1024
        const val MAX_IMAGES = 16
        const val MAX_RESOURCE_BYTES = 8 * 1024 * 1024
        const val MAX_TOTAL_BYTES = 32 * 1024 * 1024
        val LIBRARY_ORIGINS = listOf(
            "https://cdnjs.cloudflare.com", "https://cdn.jsdelivr.net",
            "https://unpkg.com", "https://esm.sh",
        )
    }
}

/** Only static library suffixes and numeric OSM tile paths, never arbitrary URLs or credentials. */
internal fun allowedHtmlResource(url: String): Boolean {
    val parsed = url.toHttpUrlOrNull() ?: return false
    if (parsed.scheme != "https" || parsed.port != 443 || parsed.username.isNotEmpty() ||
        parsed.password.isNotEmpty() || parsed.query != null || parsed.fragment != null) return false
    if (parsed.host == "tile.openstreetmap.org") {
        return Regex("/[0-9]{1,2}/[0-9]{1,10}/[0-9]{1,10}\\.png").matches(parsed.encodedPath)
    }
    if ("https://${parsed.host}" !in HtmlPreviewDocument.LIBRARY_ORIGINS) return false
    val path = parsed.encodedPath.lowercase()
    return path.endsWith(".js") || path.endsWith(".mjs") || path.endsWith(".css") ||
        path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ttf")
}

internal fun htmlPreviewLanguage(language: String?): Boolean =
    language?.lowercase() in setOf("html", "html-preview")

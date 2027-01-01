package com.newoether.agora.ui.chat.message

import com.newoether.agora.model.MessageSegment
import com.newoether.agora.remote.tools.RemoteToolCatalog

internal fun remoteToolDisplayName(segment: MessageSegment): String? {
    val stored = segment.toolDisplayName?.takeIf(String::isNotBlank)
    if (stored != null) return routerDisplayName(stored)
    // A long arguments object can push the name beyond the streaming prefix.
    val parsed = if (segment.toolResult != null || segment.toolStructuredResult != null) {
        ToolPresentationResolver.resolve(segment).arguments
    } else null
    return routerDisplayName(RemoteToolCatalog.presentationName(segment.toolArgs, parsed))
}

private val MCP_PUBLIC_TOOL_NAME =
    Regex("""^mcp_[A-Za-z0-9]+_(.+)_[0-9a-fA-F]{6}$""")
private val TOOL_NAME_SEPARATOR = Regex("""[\s._-]+""")
private val TOOL_PATH_INITIAL = Regex("""(?<=/)\p{Ll}""")

/**
 * New calls use [resolvedName]. The public-name decoder is intentionally fallback-only for
 * history written before provider presentation metadata was persisted.
 */
internal fun mcpToolDisplayName(
    publicName: String?,
    resolvedName: String?,
): String? {
    val remoteName = resolvedName
        ?.takeIf { it.isNotBlank() }
        ?: publicName
            ?.let(MCP_PUBLIC_TOOL_NAME::matchEntire)
            ?.groupValues
            ?.getOrNull(1)
    return routerDisplayName(remoteName)
}

private fun routerDisplayName(name: String?): String? =
    name?.trim()
        ?.split(TOOL_NAME_SEPARATOR)
        ?.filter(String::isNotBlank)
        ?.joinToString(" ") { word ->
            word.replaceFirstChar { char ->
                if (char.isLowerCase()) char.uppercaseChar() else char
            }
        }
        ?.replace(TOOL_PATH_INITIAL) { it.value.uppercase() }
        ?.takeIf(String::isNotBlank)

internal fun fallbackToolDisplayName(toolName: String): String =
    toolName.split("_").joinToString(" ") { word ->
        word.replaceFirstChar { it.uppercaseChar() }
    }.replace(TOOL_PATH_INITIAL) { it.value.uppercase() }

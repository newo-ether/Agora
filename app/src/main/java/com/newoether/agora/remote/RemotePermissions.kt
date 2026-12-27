package com.newoether.agora.remote

import kotlinx.serialization.Serializable

/** Names are localized by the app. A native catalog can only narrow its own family's presets. */
@Serializable
internal data class RemotePermissionCatalog(val modes: List<String> = emptyList(), val default: String? = null) {
    fun intersect(other: RemotePermissionCatalog?): RemotePermissionCatalog {
        if (other == null) return this
        val common = modes.intersect(other.modes.toSet()).toList()
        return RemotePermissionCatalog(common, default?.takeIf { it in common && it == other.default })
    }
}

// "ask" was the original wire value for both workspace writes in DSH and on-request in Codex.
// They have different meanings and labels. Auto review is not a Codex Guardian grant.
internal enum class RemotePermission(val wire: String) {
    ASK("ask"), GUARDIAN("guardian"), FULL("full"),
    READ_ONLY("read-only"), WORKSPACE_WRITE("ask"), FULL_ACCESS("full"), AUTO_REVIEW("auto");

    companion object {
        private val codex = listOf(ASK, GUARDIAN, FULL)
        private val deepSeek = listOf(READ_ONLY, WORKSPACE_WRITE, FULL_ACCESS, AUTO_REVIEW)
        private val legacyDeepSeek = listOf(WORKSPACE_WRITE, FULL_ACCESS)

        fun choices(family: String, catalog: RemotePermissionCatalog?): List<RemotePermission> {
            val presets = when (family) {
                "codex" -> codex
                "deepseek" -> if (catalog == null) legacyDeepSeek else deepSeek
                else -> return emptyList()
            }
            return if (catalog == null) presets else presets.filter { it.wire in catalog.modes }
        }
    }
}

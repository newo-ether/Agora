package com.newoether.agora.remote

import kotlinx.serialization.Serializable

internal enum class RemoteSource(val id: String, val family: String, val origin: String, val original: Boolean = false, val catalog: Int = 1) {
    CODEX_DESKTOP("codex-desktop", "codex", "desktop", true),
    CODEX_CLI("codex-cli", "codex", "cli", true),
    CLAUDE_CODE("claude-code", "claude", "cli", true),
    CLAUDE_DESKTOP("claude-desktop", "claude", "desktop", true),
    AGORA("agora-desktop", "agora", "desktop"),
    OPENCODE("opencode", "opencode", "cli"),
    OPENCODE_ADMIN("opencode-admin", "opencode", "cli", catalog = 2),
    DEEPSEEK("deepseek-harness", "deepseek", "cli"),
    OPENCODE_DESKTOP("opencode-desktop", "opencode", "desktop", catalog = 2),
    DEEPSEEK_SERVICE("deepseek-service", "deepseek", "service", catalog = 2),
    DEEPSEEK_DESKTOP("deepseek-desktop", "deepseek", "desktop", catalog = 2),
    ANTIGRAVITY_DESKTOP("antigravity-desktop", "antigravity", "desktop", catalog = 2),
    ANTIGRAVITY_CLI("antigravity-cli", "antigravity", "cli", catalog = 2);

    // These describe native semantics, never a substitute for negotiated grants.
    val usesClaudeMod: Boolean get() = this == CLAUDE_CODE || this == CLAUDE_DESKTOP
    val supportsNextTurnSettings: Boolean get() =
        usesClaudeMod || this == ANTIGRAVITY_CLI || this == ANTIGRAVITY_DESKTOP

    val usesCodexMessages: Boolean get() = this == CODEX_DESKTOP || this == CODEX_CLI

    companion object {
        private val byId = entries.associateBy { it.id }
        fun find(id: String) = byId[id]

        // Protocol 2 without discovery has the Codex Desktop presentation only.
        // Never substitute this identity when validating or routing a request.
        fun forPresentation(id: String?) = when (id) {
            null, RemoteAdapter.LEGACY_DESKTOP -> CODEX_DESKTOP
            else -> find(id)
        }
    }
}

@Serializable
internal data class RemoteControls(
    val compact: Boolean = false,
    val permission: Boolean = false,
    val answer: Boolean = false,
    val restore: Boolean = false,
    val messageActions: Boolean = false, val composer: Boolean = false,
) {
    fun intersect(other: RemoteControls) = RemoteControls(compact && other.compact,
        permission && other.permission, answer && other.answer, restore && other.restore,
        messageActions && other.messageActions, composer && other.composer)
}

/** Authenticated protocol-2 discovery; absent capabilities never grant a native operation. */
@Serializable
internal data class RemoteCapabilities(
    val create: Boolean = false, val history: Boolean = false, val live: Boolean = false,
    val idleSend: Boolean = false, val activeSend: String = "unsupported", val stop: Boolean = false,
    val settings: List<String> = emptyList(), val rename: Boolean = false, val archive: Boolean = false,
    val uploads: Boolean = false, val models: Boolean = false, val usage: Boolean = false,
    val lazyMessages: Boolean = false, val historyMode: String = "bounded",
    val codexControls: Boolean = false,
    val controls: RemoteControls? = null,
    val permissionCatalog: RemotePermissionCatalog? = null,
    // Source discovery only. A session binding cannot promote a history catalog to a live roster.
    val liveTerminalCatalog: Boolean = false,
) {
    // Only original sources have compatibility grants from before explicit controls.
    fun controlsFor(id: String): RemoteControls {
        controls?.let { return it }
        return when (RemoteSource.find(id)) {
            RemoteSource.CODEX_DESKTOP -> legacyCodexControls()
            RemoteSource.CODEX_CLI -> if (live && codexControls) legacyCodexControls() else RemoteControls()
            RemoteSource.CLAUDE_DESKTOP -> RemoteControls(restore = archive)
            else -> RemoteControls()
        }
    }

    private fun legacyCodexControls() = RemoteControls(
        compact = true, permission = true, answer = live && activeSend == "native-steer",
    )

    fun intersect(other: RemoteCapabilities) = RemoteCapabilities(
        controls = when {
            controls == null && other.controls == null -> null
            else -> controls?.intersect(other.controls ?: RemoteControls()) ?: RemoteControls()
        },
        permissionCatalog = permissionCatalog?.intersect(other.permissionCatalog) ?: other.permissionCatalog,
        codexControls = codexControls && other.codexControls,
        create = create && other.create, history = history && other.history, live = live && other.live,
        idleSend = idleSend && other.idleSend,
        activeSend = if (activeSend == "native-steer" && other.activeSend == "native-steer") "native-steer" else "unsupported",
        stop = stop && other.stop, settings = settings.intersect(other.settings.toSet()).toList(),
        rename = rename && other.rename, archive = archive && other.archive, uploads = uploads && other.uploads,
        models = models && other.models, usage = usage && other.usage, lazyMessages = lazyMessages && other.lazyMessages,
        historyMode = if (historyMode == "complete" && other.historyMode == "complete") "complete" else "bounded",
    )

    companion object {
        val legacy = RemoteCapabilities(true, true, true, true, "native-steer", true,
            listOf("model", "effort", "serviceTier"), true, true, true, true, true, true, "complete")
    }
}

@Serializable
internal data class RemoteAdapter(
    val id: String, val family: String, val origin: String, val state: String,
    val error: String? = null, val nativeScopeId: String = "",
    val capabilities: RemoteCapabilities = RemoteCapabilities(),
    val bodyHistory: Boolean = false,
) {
    val legacy: Boolean get() = id == LEGACY_DESKTOP
    val source: RemoteSource? get() = RemoteSource.find(id)
    val verifiedSource: RemoteSource? get() = source?.takeIf { family == it.family && origin == it.origin }
    // Only negotiated Codex Desktop routes can change their grant between idle and active turns.
    // Never apply this to the legacy Desktop presentation or to another Codex client.
    val usesDesktopTurnGrant: Boolean get() = source == RemoteSource.CODEX_DESKTOP
    val canHostDraft: Boolean get() = origin == "desktop" || source == RemoteSource.DEEPSEEK_SERVICE
    val status: RemoteDeviceStatus get() = remoteNativeStatus(state)
    companion object {
        const val LEGACY_DESKTOP = "legacyDesktop"
        fun legacy(status: RemoteDeviceStatus) = RemoteAdapter(LEGACY_DESKTOP, "codex", "desktop",
            when (status) {
                RemoteDeviceStatus.CONNECTED -> "connected"
                RemoteDeviceStatus.CONNECTING -> "connecting"
                RemoteDeviceStatus.ERROR -> "unavailable"
                RemoteDeviceStatus.IDLE -> "disconnected"
            }, capabilities = RemoteCapabilities.legacy)
    }
}

@Serializable
internal data class RemoteSessionAccess(
    val nativeScopeId: String, val canonicalSessionRef: String, val binding: String,
    val capabilities: RemoteCapabilities = RemoteCapabilities(),
) {
    fun matchesScope(scope: String): Boolean = nativeScopeId.isNotBlank() && nativeScopeId == scope &&
        canonicalSessionRef.isNotBlank() && binding.isNotBlank()
}

/** A captured route is never inferred from a canonical conversation or the currently selected source. */
internal data class RemoteAccessPath(
    val adapterId: String, val binding: String? = null, val nativeScopeId: String = "",
) {
    init {
        require(adapterId.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}")))
        require(binding == null || binding.isNotBlank() && binding.length <= 8192 && binding.none { it.isISOControl() })
    }
    fun route(path: String): String = "v1/adapters/$adapterId/" + path.removePrefix("v1/")
}

internal fun remoteNativeStatus(state: String?): RemoteDeviceStatus = when (state) {
    "connected" -> RemoteDeviceStatus.CONNECTED
    "connecting" -> RemoteDeviceStatus.CONNECTING
    "unavailable" -> RemoteDeviceStatus.ERROR
    else -> RemoteDeviceStatus.IDLE
}

internal fun remoteIdentity(vararg parts: String): String = parts.joinToString("") { "${it.length}:$it" }

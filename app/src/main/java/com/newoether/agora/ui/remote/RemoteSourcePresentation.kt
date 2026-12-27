package com.newoether.agora.ui.remote

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteAdapter
import com.newoether.agora.remote.RemoteDeviceStatus
import com.newoether.agora.remote.isOpenCodeTerminal

@Composable
internal fun remoteSourceName(source: RemoteAdapter): String = stringResource(remoteSourceNameRes(source.id))

@StringRes
internal fun remoteSourceNameRes(id: String): Int = when (id) {
    "agora-desktop" -> R.string.remote_source_agora
    "opencode", "opencode-admin" -> R.string.remote_source_opencode
    "deepseek-harness", "deepseek-desktop", "deepseek-service" -> R.string.remote_source_deepseek
    "opencode-desktop" -> R.string.remote_source_opencode_desktop
    "antigravity-desktop" -> R.string.remote_source_antigravity_desktop
    "antigravity-cli" -> R.string.remote_source_antigravity_cli
    "codex-cli" -> R.string.remote_source_codex_cli
    "claude-code" -> R.string.remote_source_claude_code
    "claude-desktop" -> R.string.remote_source_claude_desktop
    "codex-desktop", RemoteAdapter.LEGACY_DESKTOP -> R.string.remote_source_codex_desktop
    else -> R.string.remote_source_unavailable
}

internal fun remoteSourceIcon(source: RemoteAdapter): Int =
    when (source.family) {
        "agora" -> R.drawable.provider_agora
        "opencode" -> R.drawable.provider_opencode
        "deepseek" -> R.drawable.provider_deepseek
        "antigravity" -> R.drawable.provider_antigravity
        "claude" -> R.drawable.provider_claude
        else -> R.drawable.provider_openai
    }

/** The native app and web can share a library. Only show one of their legacy bindings. */
private fun List<RemoteAdapter>.harnessInstances(selectedId: String): List<RemoteAdapter> {
    val user = filter { it.id == "deepseek-harness" || it.id == "deepseek-desktop" }
        .minWithOrNull(compareBy<RemoteAdapter> { it.status != RemoteDeviceStatus.CONNECTED }
            .thenBy { it.id != selectedId }.thenBy { it.id != "deepseek-desktop" })
    return listOfNotNull(user, firstOrNull { it.id == "deepseek-service" })
}

internal fun List<RemoteAdapter>.visibleRemoteSources(selectedId: String): List<RemoteAdapter> {
    val terminals = filter { it.isOpenCodeTerminal }
    val tab = terminals.firstOrNull { it.id == selectedId }
        ?: terminals.firstOrNull { it.status == RemoteDeviceStatus.CONNECTED } ?: terminals.firstOrNull()
    val visibleTabs = if (tab == null || terminals.size == 1) this else mapNotNull {
        when {
            !it.isOpenCodeTerminal -> it
            it.id != tab.id -> null
            terminals.any { source -> source.status == RemoteDeviceStatus.CONNECTED } -> tab.copy(state = "connected")
            else -> tab
        }
    }
    val instances = harnessInstances(selectedId)
    // Do not redirect an explicit selection when the service or user app disconnects.
    val visible = instances.firstOrNull { it.id == selectedId }
        ?: instances.firstOrNull { it.status == RemoteDeviceStatus.CONNECTED }
        ?: instances.firstOrNull() ?: return visibleTabs
    return visibleTabs.filter { it.family != "deepseek" || it.id == visible.id }
}

internal fun List<RemoteAdapter>.visibleRemoteInstances(selectedId: String): List<RemoteAdapter> {
    if (none { it.id == selectedId && it.family == "deepseek" }) return emptyList()
    return harnessInstances(selectedId).takeIf { it.size > 1 }.orEmpty()
}

@StringRes
internal fun remoteInstanceNameRes(id: String) = if (id == "deepseek-service")
    R.string.remote_instance_dsh_service else R.string.remote_instance_dsh_app

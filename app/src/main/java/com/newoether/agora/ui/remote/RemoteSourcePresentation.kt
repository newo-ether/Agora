package com.newoether.agora.ui.remote

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteAdapter
import com.newoether.agora.remote.RemoteDeviceStatus

@Composable
internal fun remoteSourceName(source: RemoteAdapter): String = stringResource(remoteSourceNameRes(source.id))

@StringRes
internal fun remoteSourceNameRes(id: String): Int = when (id) {
    "agora-desktop" -> R.string.remote_source_agora
    "opencode" -> R.string.remote_source_opencode
    "deepseek-harness", "deepseek-desktop" -> R.string.remote_source_deepseek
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

/** Older gateways could advertise both interfaces. Keep their bindings separate behind one chip. */
internal fun List<RemoteAdapter>.visibleRemoteSources(selectedId: String): List<RemoteAdapter> {
    val harness = filter { it.id == "deepseek-harness" || it.id == "deepseek-desktop" }
    if (harness.size < 2) return this
    val visible = harness.minWith(compareBy<RemoteAdapter> {
        it.status != RemoteDeviceStatus.CONNECTED
    }.thenBy { it.id != selectedId }.thenBy { it.id != "deepseek-desktop" })
    return filter { it !in harness || it.id == visible.id }
}

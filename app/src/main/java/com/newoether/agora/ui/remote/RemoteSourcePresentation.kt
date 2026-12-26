package com.newoether.agora.ui.remote

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteAdapter

@Composable
internal fun remoteSourceName(source: RemoteAdapter): String = stringResource(when (source.id) {
    "agora-desktop" -> R.string.remote_source_agora
    "opencode" -> R.string.remote_source_opencode
    "deepseek-harness" -> R.string.remote_source_deepseek
    "opencode-desktop" -> R.string.remote_source_opencode_desktop
    "deepseek-desktop" -> R.string.remote_source_deepseek_desktop
    "antigravity-desktop" -> R.string.remote_source_antigravity_desktop
    "antigravity-cli" -> R.string.remote_source_antigravity_cli
    "codex-cli" -> R.string.remote_source_codex_cli
    "claude-code" -> R.string.remote_source_claude_code
    "claude-desktop" -> R.string.remote_source_claude_desktop
    "codex-desktop", RemoteAdapter.LEGACY_DESKTOP -> R.string.remote_source_codex_desktop
    else -> R.string.remote_source_unavailable
})

internal fun remoteSourceIcon(source: RemoteAdapter): Int =
    when (source.family) {
        "agora" -> R.drawable.provider_agora
        "opencode" -> R.drawable.provider_opencode
        "deepseek" -> R.drawable.provider_deepseek
        "antigravity" -> R.drawable.provider_antigravity
        "claude" -> R.drawable.provider_claude
        else -> R.drawable.provider_openai
    }

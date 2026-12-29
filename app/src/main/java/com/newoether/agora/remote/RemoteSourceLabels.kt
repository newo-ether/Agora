package com.newoether.agora.remote

import androidx.annotation.StringRes
import com.newoether.agora.R

/** Notifications, notices and the source picker must name the same native client. */
@StringRes
internal fun remoteSourceNameRes(id: String): Int = when (RemoteSource.forPresentation(id)) {
    RemoteSource.CODEX_DESKTOP -> R.string.remote_source_codex_desktop
    RemoteSource.CODEX_CLI -> R.string.remote_source_codex_cli
    RemoteSource.CLAUDE_CODE -> R.string.remote_source_claude_code
    RemoteSource.CLAUDE_DESKTOP -> R.string.remote_source_claude_desktop
    RemoteSource.AGORA -> R.string.remote_source_agora
    RemoteSource.OPENCODE, RemoteSource.OPENCODE_ADMIN -> R.string.remote_source_opencode
    RemoteSource.OPENCODE_DESKTOP -> R.string.remote_source_opencode_desktop
    RemoteSource.DEEPSEEK, RemoteSource.DEEPSEEK_DESKTOP, RemoteSource.DEEPSEEK_SERVICE ->
        R.string.remote_source_deepseek
    RemoteSource.ANTIGRAVITY_DESKTOP -> R.string.remote_source_antigravity_desktop
    RemoteSource.ANTIGRAVITY_CLI -> R.string.remote_source_antigravity_cli
    null -> R.string.remote_source_unavailable
}

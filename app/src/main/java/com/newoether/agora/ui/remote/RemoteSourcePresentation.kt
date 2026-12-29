package com.newoether.agora.ui.remote

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.remote.RemoteAdapter
import com.newoether.agora.remote.RemoteDeviceStatus
import com.newoether.agora.remote.RemoteSource
import com.newoether.agora.remote.isOpenCodeTerminal
import com.newoether.agora.remote.remoteSourceNameRes

@Composable
internal fun remoteSourceName(source: RemoteAdapter): String = stringResource(remoteSourceNameRes(source.id))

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
    val user = filter { it.source == RemoteSource.DEEPSEEK || it.source == RemoteSource.DEEPSEEK_DESKTOP }
        .minWithOrNull(compareBy<RemoteAdapter> { it.status != RemoteDeviceStatus.CONNECTED }
            .thenBy { it.id != selectedId }.thenBy { it.source != RemoteSource.DEEPSEEK_DESKTOP })
    return listOfNotNull(user, firstOrNull { it.source == RemoteSource.DEEPSEEK_SERVICE })
}

// Disconnection must never silently redirect an explicit selection to another route.
private fun List<RemoteAdapter>.representative(selectedId: String) =
    firstOrNull { it.id == selectedId } ?: firstOrNull { it.status == RemoteDeviceStatus.CONNECTED } ?: firstOrNull()

internal val RemoteAdapter.sourceTabKey: String get() = if (family == RemoteSource.DEEPSEEK.family) family else id

internal fun List<RemoteAdapter>.visibleRemoteSources(selectedId: String): List<RemoteAdapter> {
    val terminals = filter { it.isOpenCodeTerminal }
    val tab = terminals.representative(selectedId)
    val visibleTabs = if (tab == null || terminals.size == 1) this else mapNotNull {
        when {
            !it.isOpenCodeTerminal -> it
            it.id != tab.id -> null
            terminals.any { source -> source.status == RemoteDeviceStatus.CONNECTED } -> tab.copy(state = "connected")
            else -> tab
        }
    }
    val visible = harnessInstances(selectedId).representative(selectedId) ?: return visibleTabs
    return visibleTabs.filter { it.sourceTabKey != visible.sourceTabKey || it.id == visible.id }
}

internal fun List<RemoteAdapter>.visibleRemoteInstances(selectedId: String): List<RemoteAdapter> {
    if (none { it.id == selectedId && it.family == RemoteSource.DEEPSEEK.family }) return emptyList()
    return harnessInstances(selectedId).takeIf { it.size > 1 }.orEmpty()
}

@StringRes
internal fun remoteInstanceNameRes(id: String) = if (id == RemoteSource.DEEPSEEK_SERVICE.id)
    R.string.remote_instance_dsh_service else R.string.remote_instance_dsh_app

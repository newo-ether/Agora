package com.newoether.agora.viewmodel

import com.newoether.agora.api.HttpClient
import com.newoether.agora.data.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Projects proxy settings into the process-scoped HTTP client configuration. */
internal class ProxySettingsSynchronizer(
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val apply: (HttpClient.ProxyConfig?) -> Unit,
) {
    fun start() {
        scope.launch {
            val changeSignals = listOf(
                settings.proxy.proxyEnabled.state.map(Boolean::toString),
                settings.proxy.proxyType.state,
                settings.proxy.proxyHost.state,
                settings.proxy.proxyPort.state,
                settings.proxy.proxyUsername.state,
                settings.proxy.proxyPassword.state,
                settings.proxy.proxyBypass.state,
            )
            combine(changeSignals) { it }.collect {
                apply(currentProxyConfig(settings))
            }
        }
    }
}

internal fun currentProxyConfig(settings: SettingsRepository): HttpClient.ProxyConfig? {
    val host = settings.proxy.proxyHost.state.value.trim()
    if (!settings.proxy.proxyEnabled.state.value || host.isEmpty()) return null
    return HttpClient.ProxyConfig(
        type = if (settings.proxy.proxyType.state.value.equals("socks5", ignoreCase = true)) {
            HttpClient.ProxyType.SOCKS
        } else {
            HttpClient.ProxyType.HTTP
        },
        host = host,
        port = settings.proxy.proxyPort.state.value.trim().toIntOrNull() ?: 0,
        username = settings.proxy.proxyUsername.state.value,
        password = settings.proxy.proxyPassword.state.value,
        bypass = settings.proxy.proxyBypass.state.value
            .split('\n', ',')
            .map(String::trim)
            .filter(String::isNotEmpty),
    )
}

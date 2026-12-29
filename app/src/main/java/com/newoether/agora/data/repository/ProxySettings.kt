package com.newoether.agora.data.repository

import com.newoether.agora.data.ProxyPreferences

internal class ProxySettings(
    store: ProxyPreferences,
    publication: SettingsFlowPublication,
) {
    val proxyEnabled = publication.editable(store.proxyEnabled, false, store::saveProxyEnabled)
    val proxyType = publication.editable(store.proxyType, "http", store::saveProxyType)
    val proxyHost = publication.editable(store.proxyHost, ProxyPreferences.DEFAULT_PROXY_HOST, store::saveProxyHost)
    val proxyPort = publication.editable(store.proxyPort, ProxyPreferences.DEFAULT_PROXY_PORT, store::saveProxyPort)
    val proxyUsername = publication.editable(store.proxyUsername, "", store::saveProxyUsername)
    val proxyPassword = publication.editable(store.proxyPassword, "", store::saveProxyPassword)
    val proxyBypass = publication.editable(
        store.proxyBypass, ProxyPreferences.DEFAULT_PROXY_BYPASS, store::saveProxyBypass,
    )
}

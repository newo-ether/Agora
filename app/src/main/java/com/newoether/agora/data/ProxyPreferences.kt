package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

internal class ProxyPreferences(private val store: DataStore<Preferences>) {
    companion object {
        const val DEFAULT_PROXY_HOST = "127.0.0.1"
        const val DEFAULT_PROXY_PORT = "7890"
        const val DEFAULT_PROXY_BYPASS =
            "localhost\n127.0.0.1\n10.0.0.0/8\n172.16.0.0/12\n192.168.0.0/16\n::1"
    }

    val proxyEnabled: Flow<Boolean> = store.data.map { it[PROXY_ENABLED] ?: false }

    suspend fun saveProxyEnabled(enabled: Boolean) { store.edit { it[PROXY_ENABLED] = enabled } }

    val proxyType: Flow<String> = store.data.map { it[PROXY_TYPE] ?: "http" }

    suspend fun saveProxyType(type: String) { store.edit { it[PROXY_TYPE] = type } }

    val proxyHost: Flow<String> = store.data.map { it[PROXY_HOST] ?: DEFAULT_PROXY_HOST }

    suspend fun saveProxyHost(host: String) { store.edit { it[PROXY_HOST] = host } }

    val proxyPort: Flow<String> = store.data.map { it[PROXY_PORT] ?: DEFAULT_PROXY_PORT }

    suspend fun saveProxyPort(port: String) { store.edit { it[PROXY_PORT] = port } }

    val proxyUsername: Flow<String> = store.data.map { it[PROXY_USERNAME] ?: "" }

    suspend fun saveProxyUsername(user: String) { store.edit { it[PROXY_USERNAME] = user } }

    val proxyPassword: Flow<String> = store.data.map { it[PROXY_PASSWORD] ?: "" }

    suspend fun saveProxyPassword(pass: String) { store.edit { it[PROXY_PASSWORD] = pass } }

    val proxyBypass: Flow<String> = store.data.map { it[PROXY_BYPASS] ?: DEFAULT_PROXY_BYPASS }

    suspend fun saveProxyBypass(bypass: String) { store.edit { it[PROXY_BYPASS] = bypass } }
}

package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.DebugLog
import com.newoether.agora.util.SecretCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class McpPreferences(
    private val store: DataStore<Preferences>,
    private val json: Json,
) {
    val mcpToolsEnabled = store.data.map { it[MCP_TOOLS_ENABLED] ?: DEFAULT_MCP_TOOLS_ENABLED }

    suspend fun saveMcpToolsEnabled(enabled: Boolean) {
        store.edit { it[MCP_TOOLS_ENABLED] = enabled }
    }

    val mcpServers: Flow<List<McpServerConfig>> = store.data.map { pref ->
        decode(pref).orEmpty()
    }

    private fun decode(prefs: Preferences): List<McpServerConfig>? {
        val raw = prefs[MCP_SERVERS_JSON] ?: return emptyList()
        return try {
            json.decodeFromString<List<McpServerConfig>>(SecretCrypto.decrypt(raw))
        } catch (_: IllegalArgumentException) {
            // The UI can display an empty list, but an unrelated edit must never erase this record.
            DebugLog.e("McpPreferences", "Cannot read the stored server list")
            null
        }
    }

    /** Only the archive importer may replace the whole list. */
    suspend fun saveMcpServers(servers: List<McpServerConfig>) {
        store.edit { it[MCP_SERVERS_JSON] = SecretCrypto.encrypt(json.encodeToString(servers)) }
    }

    suspend fun add(server: McpServerConfig): Boolean = editServers { servers ->
        servers.none { it.id == server.id } && servers.add(server)
    }

    suspend fun replace(expected: McpServerConfig, draft: McpServerConfig): Boolean =
        change(expected) { current ->
            if (current != expected || draft.id != current.id) return@change false
            set(indexOf(current), draft)
            true
        }

    suspend fun remove(expected: McpServerConfig): Boolean = change(expected) { current ->
        current == expected && remove(current)
    }

    suspend fun setEnabled(expected: McpServerConfig, enabled: Boolean): Boolean = change(expected) { current ->
        // Rapid switch events can still carry the previous enabled bit.
        if (current.copy(enabled = expected.enabled) != expected) return@change false
        set(indexOf(current), current.copy(enabled = enabled))
        true
    }

    private suspend fun change(
        expected: McpServerConfig,
        update: MutableList<McpServerConfig>.(McpServerConfig) -> Boolean,
    ): Boolean = editServers { servers ->
        val current = servers.singleOrNull { it.id == expected.id } ?: return@editServers false
        servers.update(current)
    }

    private suspend fun editServers(update: (MutableList<McpServerConfig>) -> Boolean): Boolean {
        var saved = false
        store.edit { prefs ->
            val servers = decode(prefs)?.toMutableList() ?: return@edit
            if (update(servers)) {
                val encoded = SecretCrypto.encrypt(json.encodeToString(servers))
                val stored = prefs[MCP_SERVERS_JSON]
                if (stored != null && SecretCrypto.isEncrypted(stored) && !SecretCrypto.isEncrypted(encoded)) {
                    return@edit
                }
                prefs[MCP_SERVERS_JSON] = encoded
                saved = true
            }
        }
        return saved
    }
}

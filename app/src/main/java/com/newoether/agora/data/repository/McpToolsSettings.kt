package com.newoether.agora.data.repository

import com.newoether.agora.data.DEFAULT_MCP_TOOLS_ENABLED
import com.newoether.agora.data.McpPreferences
import com.newoether.agora.data.McpServerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class McpSettings(
    private val store: McpPreferences,
    publication: SettingsFlowPublication,
    private val scope: CoroutineScope,
) {
    val enabled = publication.editable(
        store.mcpToolsEnabled, DEFAULT_MCP_TOOLS_ENABLED, store::saveMcpToolsEnabled,
    )
    val servers = publication.hot(store.mcpServers, emptyList())
    private val writes = Mutex()

    fun save(original: McpServerConfig?, server: McpServerConfig) = submit {
        if (original == null) store.add(server) else store.replace(original, server)
    }

    fun remove(server: McpServerConfig) = submit { store.remove(server) }

    fun setEnabled(server: McpServerConfig, value: Boolean) = submit { store.setEnabled(server, value) }

    // Accepted writes belong to the application. Only the result is observed by the open page.
    private fun submit(edit: suspend () -> Boolean) = scope.async(start = CoroutineStart.UNDISPATCHED) {
        ensureActive()
        writes.withLock {
            try {
                edit()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
        }
    }
}

package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/** Structural serializers only receive the credential-free view of this one persisted revision. */
internal class PortableToolSettings(shell: List<ShellDeviceConfig>, mcp: List<McpServerConfig>) {
    val devices = shell.map(ShellDeviceConfig::withoutSecrets)
    val servers = mcp.map(McpServerConfig::withoutSecrets)
}

internal class ToolArchiveSnapshot(
    val devices: List<ShellDeviceConfig>,
    val servers: List<McpServerConfig>,
) {
    init {
        devices.indexedById(ShellDeviceConfig::id)
        servers.indexedById(McpServerConfig::id)
    }

    val settings get() = PortableToolSettings(devices, servers)
}

internal class ToolKeyImport(secrets: NativeBackupSecrets, val replace: Boolean) {
    val devices = secrets.shellDevices
    val legacy = secrets.shellApiKeys
    val headers = secrets.mcpHeaders
}

internal class ToolArchiveStore(private val store: DataStore<Preferences>, private val json: Json) {
    suspend fun capture(): ToolArchiveSnapshot = store.data.first().let { prefs ->
        ToolArchiveSnapshot(prefs.devices(), prefs.servers())
    }

    private fun Preferences.devices() = checkNotNull(readShellDevices(json)) { "Unreadable device records" }
    private fun Preferences.servers() = checkNotNull(readMcpServers(json)) { "Unreadable MCP records" }

    /** Null means that Settings was skipped. Its records still constrain a secret-only import. */
    suspend fun restore(
        settings: JsonObject?,
        replaceSettings: Boolean?,
        allowLegacySecrets: Boolean,
        keys: ToolKeyImport?,
        warnings: MutableList<String>,
    ) {
        fun imports(field: String) = replaceSettings == true ||
            (replaceSettings == false && settings?.containsKey(field) == true)
        val shell = imports("shellDevices") ||
            keys != null && (keys.replace || keys.devices.isNotEmpty() || keys.legacy.isNotEmpty())
        val mcp = imports("mcpServers") ||
            keys != null && (keys.replace || keys.headers.isNotEmpty())
        if (!shell && !mcp) return
        val source = try {
            ArchivedTools(
                if (shell) settings?.get("shellDevices")?.let { json.decodeFromJsonElement<List<ShellDeviceConfig>>(it) } else null,
                if (mcp) settings?.get("mcpServers")?.let { json.decodeFromJsonElement<List<McpServerConfig>>(it) } else null,
                replaceSettings, allowLegacySecrets, keys,
            )
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("Invalid tool settings")
        }
        store.edit { prefs ->
            if (shell) {
                val current = prefs.devices()
                val next = source.devices(current, warnings)
                if (current != next) prefs.writeShellDevices(next, json)
            }
            if (mcp) {
                val current = prefs.servers()
                val next = source.servers(current, warnings)
                if (current != next) check(prefs.writeMcpServers(next, json)) {
                    "Could not save encrypted MCP settings"
                }
            }
        }
    }
}

private fun ShellDeviceConfig.sameConnection(other: ShellDeviceConfig): Boolean =
    type == other.type && when (type) {
        "ssh" -> sshHost == other.sshHost && sshPort == other.sshPort &&
            sshUser == other.sshUser && sshHostKey == other.sshHostKey
        "conch" -> serverUrl == other.serverUrl && conchPublicKey == other.conchPublicKey
        else -> false
    }

private fun McpServerConfig.sameConnection(other: McpServerConfig): Boolean =
    transport == other.transport && url == other.url

private fun <T> List<T>.indexedById(id: (T) -> String): LinkedHashMap<String, T> =
    associateByTo(linkedMapOf(), id).also {
        require(it.size == size && it.keys.none(String::isBlank)) { "Ambiguous tool identities" }
    }

private class ArchivedTools(
    devices: List<ShellDeviceConfig>?,
    servers: List<McpServerConfig>?,
    private val replaceSettings: Boolean?,
    private val legacy: Boolean,
    private val keys: ToolKeyImport?,
) {
    private val shell = devices?.indexedById(ShellDeviceConfig::id)
    private val mcp = servers?.indexedById(McpServerConfig::id)

    fun devices(current: List<ShellDeviceConfig>, warnings: MutableList<String>): List<ShellDeviceConfig> {
        val existing = current.indexedById(ShellDeviceConfig::id)
        val result = if (replaceSettings == true) linkedMapOf() else LinkedHashMap(existing)
        var retained = 0
        if (replaceSettings != null) for ((id, source) in shell.orEmpty()) {
            val old = existing[id]
            val same = old?.takeIf(source::sameConnection)
            if (old != null && same == null && keys?.replace != true && old != old.withoutSecrets()) {
                result[id] = old
                retained++
                continue
            }
            // No structural archive version was allowed to carry private keys or passphrases.
            result[id] = source.copy(
                apiKey = if (legacy) source.apiKey else same?.apiKey.orEmpty(),
                sshPassword = if (legacy) source.sshPassword else same?.sshPassword.orEmpty(),
                sshPrivateKey = same?.sshPrivateKey.orEmpty(),
                sshKeyPassphrase = same?.sshKeyPassphrase.orEmpty(),
            )
        }
        if (retained > 0) warnings += "kept $retained local shell binding(s) to preserve existing credentials"
        if (keys == null) return result.values.toList()
        val remaining = keys.devices.keys.toMutableSet()
        val names = keys.legacy.keys.toMutableSet()
        val counts = result.values.groupingBy { it.name.trim().lowercase() }.eachCount()
        val updated = result.values.map { device ->
            val byId = keys.devices[device.id]
            val byName = keys.legacy[device.name]
            val source = shell?.get(device.id)
            val matches = shell == null || source != null && device.sameConnection(source)
            when {
                byId != null && matches -> {
                    remaining.remove(device.id)
                    device.copy(
                        apiKey = byId.apiKey,
                        sshPassword = byId.sshPassword,
                        sshPrivateKey = byId.sshPrivateKey ?: if (keys.replace) "" else device.sshPrivateKey,
                        sshKeyPassphrase = byId.sshKeyPassphrase ?: if (keys.replace) "" else device.sshKeyPassphrase,
                    )
                }
                byId == null && byName != null && matches && counts[device.name.trim().lowercase()] == 1 &&
                    (source == null || source.name == device.name) -> {
                    names.remove(device.name)
                    (if (keys.replace) device.withoutSecrets() else device).copy(apiKey = byName)
                }
                byId == null && byName == null && keys.replace -> device.withoutSecrets()
                else -> device
            }
        }
        val ignored = remaining.size + names.size
        if (ignored > 0) warnings += "ignored $ignored shell credential record(s) without a matching device and endpoint"
        return updated
    }

    fun servers(current: List<McpServerConfig>, warnings: MutableList<String>): List<McpServerConfig> {
        val existing = current.indexedById(McpServerConfig::id)
        val result = if (replaceSettings == true) linkedMapOf() else LinkedHashMap(existing)
        var retained = 0
        if (replaceSettings != null) for ((id, source) in mcp.orEmpty()) {
            val old = existing[id]
            val same = old?.takeIf(source::sameConnection)
            if (old != null && same == null && keys?.replace != true && old.headers.isNotEmpty()) {
                result[id] = old
                retained++
            } else result[id] = source.copy(headers = if (legacy) source.headers else same?.headers.orEmpty())
        }
        if (retained > 0) warnings += "kept $retained local MCP binding(s) to preserve existing headers"
        if (keys == null) return result.values.toList()
        val remaining = keys.headers.keys.toMutableSet()
        val updated = result.values.map { server ->
            val headers = keys.headers[server.id]
            val source = mcp?.get(server.id)
            when {
                headers != null && (mcp == null || source != null && source.sameConnection(server)) -> {
                    remaining.remove(server.id)
                    server.copy(headers = headers)
                }
                headers == null && keys.replace -> server.withoutSecrets()
                else -> server
            }
        }
        if (remaining.isNotEmpty()) {
            warnings += "ignored ${remaining.size} MCP header record(s) without a matching server and endpoint"
        }
        return updated
    }
}

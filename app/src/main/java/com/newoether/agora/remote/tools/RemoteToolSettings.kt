package com.newoether.agora.remote.tools

import com.newoether.agora.remote.*
import com.newoether.agora.util.ShellCrypto
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun remoteKey(vararg parts: String) =
    ShellCrypto.sha256Hex(parts.joinToString("") { "${it.length}:$it" }.toByteArray())

internal fun newRemoteRef(kind: String) = "${kind}_${UUID.randomUUID()}"

@Serializable
internal enum class RemotePolicy {
    @SerialName("deny") DENY,
    @SerialName("ask") ASK,
    @SerialName("allow") ALLOW,
}

@Serializable
internal data class AllowedChats(
    val kind: String,
    @SerialName("session_keys") val keys: Set<String>? = null,
) {
    init {
        require(kind == "all" && keys == null || kind == "selected" && !keys.isNullOrEmpty())
    }
    fun includes(canonical: String) = kind == "all" || remoteKey(canonical) in keys.orEmpty()
}

@Serializable
internal data class HarnessGrant(
    @SerialName("pairing_key") val pairing: String,
    @SerialName("adapter_id") val adapter: String,
    @SerialName("scope_key") val scope: String,
    val conversations: AllowedChats,
) {
    init { require(pairing.isNotBlank() && scope.isNotBlank() && RemoteSource.find(adapter) != null) }

    fun matches(source: RemoteAdapter) = adapter == source.id && source.verifiedSource != null &&
        source.nativeScopeId.isNotBlank() && scope == remoteKey(source.nativeScopeId)
}

@Serializable
internal data class RemoteToolSettings(
    val version: Int = 1,
    val enabled: Boolean = false,
    val grants: List<HarnessGrant> = emptyList(),
    @SerialName("read_messages") val read: RemotePolicy = RemotePolicy.DENY,
    @SerialName("send_message") val send: RemotePolicy = RemotePolicy.ASK,
    @SerialName("stop_turn") val stop: RemotePolicy = RemotePolicy.ASK,
) {
    init {
        require(version == 1 && grants.distinctBy { it.pairing to it.adapter }.size == grants.size)
    }

    fun policy(name: String): RemotePolicy = when (name) {
        "read_messages" -> read
        "send_message" -> send
        "stop_turn" -> stop
        "get_operation" -> if (send == RemotePolicy.DENY && stop == RemotePolicy.DENY) RemotePolicy.DENY else RemotePolicy.ALLOW
        else -> RemotePolicy.ALLOW
    }
}

@Serializable
internal data class RemotePreferences(val revision: String, val settings: RemoteToolSettings)

internal fun File.savePrivateRecord(text: String) {
    val pending = File(parentFile, "$name.new")
    try {
        FileOutputStream(pending).use { out -> out.write(text.toByteArray()); out.fd.sync() }
        Files.move(pending.toPath(), toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(pending.toPath())
    }
}

/** Only local keys are stored. Pairing credentials stay in RemoteConnectionStore. */
internal class RemoteToolStore(
    private val file: File,
    internal val connections: RemoteConnectionStore,
    scope: CoroutineScope,
) {
    private val mutex = Mutex()
    private val defaults = RemotePreferences("", RemoteToolSettings())
    private val current = MutableStateFlow(defaults)
    val state = current.asStateFlow()
    private val loaded = scope.async(Dispatchers.IO) {
        current.value = try {
            if (file.exists()) Json.decodeFromString<RemotePreferences>(file.readText()) else defaults
        } catch (_: Exception) { defaults }
    }

    init {
        scope.launch {
            loaded.await()
            connections.revision.collect { pruneRemovedDevices() }
        }
    }

    suspend fun awaitReady() = loaded.await()

    fun revision(): String? = current.value.takeIf {
        it.settings.enabled && it.settings.grants.isNotEmpty() && it.revision.isNotBlank()
    }?.let { it.revision + ":" + connections.revision.value }

    suspend fun save(expected: RemotePreferences, settings: RemoteToolSettings): Boolean = withContext(Dispatchers.IO) {
        awaitReady()
        mutex.withLock {
            if (current.value != expected) return@withLock false
            val fresh = RemotePreferences(UUID.randomUUID().toString(), settings)
            try {
                file.savePrivateRecord(Json.encodeToString(fresh))
                current.value = fresh
                true
            } catch (_: java.io.IOException) { false }
        }
    }

    private suspend fun pruneRemovedDevices() {
        val before = current.value
        if (before.settings.grants.isEmpty()) return
        val paired = try { connections.load().map { it.cacheId }.toSet() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { return }
        val remaining = before.settings.grants.filter { it.pairing in paired }
        if (remaining != before.settings.grants) save(before, before.settings.copy(grants = remaining))
    }
}

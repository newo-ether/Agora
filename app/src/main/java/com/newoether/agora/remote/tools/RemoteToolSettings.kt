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
import kotlinx.serialization.json.*

internal fun remoteKey(vararg parts: String) =
    ShellCrypto.sha256Hex(parts.joinToString("") { "${it.length}:$it" }.toByteArray())

internal fun newRemoteRef(kind: String) = "${kind}_${UUID.randomUUID()}"

@Serializable
internal enum class RemotePolicy {
    @SerialName("deny") DENY,
    @SerialName("ask") ASK,
    @SerialName("allow") ALLOW,
}

// Older pairings have no cache ID. Bind them to the endpoint and credential together.
internal val RemoteConnection.toolPairingKey get() = cacheId.ifBlank { remoteKey("legacy", address, token) }

internal data class PairedToolDevice(val key: String, val name: String)

@Serializable
internal data class RemoteToolSettings(
    val version: Int = 2,
    val enabled: Boolean = false,
    @SerialName("device_keys") val deviceKeys: Set<String> = emptySet(),
    @SerialName("read_messages") val read: RemotePolicy = RemotePolicy.ALLOW,
    @SerialName("send_message") val send: RemotePolicy = RemotePolicy.ASK,
    @SerialName("stop_turn") val stop: RemotePolicy = RemotePolicy.ASK,
) {
    init {
        require(version == 2 && deviceKeys.none(String::isBlank))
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
internal data class RemotePreferences(
    val revision: String,
    val settings: RemoteToolSettings,
    val scopeRevision: String = revision,
    val actionRevisions: Map<String, String> = emptyMap(),
) {
    fun epoch(action: String) = actionRevisions[action] ?: scopeRevision

    fun updated(next: RemoteToolSettings): RemotePreferences {
        val id = UUID.randomUUID().toString()
        if (settings.enabled != next.enabled || settings.deviceKeys != next.deviceKeys)
            return RemotePreferences(id, next)
        val epochs = actionRevisions.toMutableMap()
        for (action in listOf("read_messages", "send_message", "stop_turn")) {
            if (settings.policy(action) != next.policy(action)) epochs[action] = id
        }
        return RemotePreferences(id, next, scopeRevision, epochs)
    }
}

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
    private val json = Json { encodeDefaults = true }
    // Publish the initial local directory before making an enabled preference visible.
    // Null denotes a storage error. A refresh never clears the last snapshot while reading.
    private val devices = MutableStateFlow<List<PairedToolDevice>?>(emptyList())
    val pairedDevices = devices.asStateFlow()
    private val initialPairingRevision = connections.revision.value
    private val loaded = scope.async(Dispatchers.IO) {
        devices.value = readPairings()
        current.value = try {
            if (file.exists()) decode(file.readText()) else defaults
        } catch (_: Exception) { defaults }
    }

    private fun decode(text: String): RemotePreferences {
        val settings = json.parseToJsonElement(text).jsonObject.getValue("settings").jsonObject
        // The scoped format omitted defaults, including its version. Never widen an old opt-in.
        if (settings["version"] == null || settings["version"] == JsonPrimitive(1)) {
            val policies = settings.filterKeys { it in setOf("read_messages", "send_message", "stop_turn") }
            return RemotePreferences("", json.decodeFromJsonElement<RemoteToolSettings>(JsonObject(policies)))
        }
        return json.decodeFromString<RemotePreferences>(text)
    }

    init {
        scope.launch(Dispatchers.IO) {
            loaded.await()
            connections.revision.collect { revision ->
                if (revision != initialPairingRevision) devices.value = readPairings()
                val paired = devices.value ?: return@collect
                val before = current.value
                val selected = before.settings.deviceKeys
                if (selected.isEmpty()) return@collect
                val remaining = selected.intersect(paired.map { it.key }.toSet())
                if (remaining != selected) save(before, before.settings.copy(deviceKeys = remaining))
            }
        }
    }

    private suspend fun readPairings(): List<PairedToolDevice>? = try {
        connections.load().map { PairedToolDevice(it.toolPairingKey, remoteDeviceName(it.name)) }
    } catch (_: java.io.IOException) {
        null
    }

    suspend fun awaitReady() = loaded.await()

    // A worker can be the first caller after process startup, before any settings UI exists.
    suspend fun admittedRevision(): String? {
        awaitReady()
        return revision()
    }

    // Keep the former startup suffix for existing receipts. Pairing edits are
    // checked during dispatch and no longer change unrelated receipt owners.
    fun revision(): String? = current.value.takeIf {
        it.settings.enabled && it.settings.deviceKeys.isNotEmpty() && it.scopeRevision.isNotBlank()
    }?.let { it.scopeRevision + ":0" }

    suspend fun save(expected: RemotePreferences, settings: RemoteToolSettings): Boolean = withContext(Dispatchers.IO) {
        awaitReady()
        mutex.withLock {
            if (current.value != expected) return@withLock false
            val fresh = expected.updated(settings)
            try {
                file.savePrivateRecord(json.encodeToString(fresh))
                current.value = fresh
                true
            } catch (_: java.io.IOException) { false }
        }
    }
}

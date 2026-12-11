package com.newoether.agora.remote

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Cache namespace for one device's catalog of one adapter source; mirrors the sessionKey shape so a
 * catalog never leaks across devices or across a device's adapters.
 */
internal fun remoteModelCatalogKey(deviceId: String, adapter: RemoteAdapter): String =
    "$deviceId/@models/" + remoteIdentity(adapter.id, adapter.nativeScopeId)

@Serializable
internal data class RemoteModelCatalogEntry(val models: List<RemoteModel>, val savedAt: Long = 0L)

/**
 * Durable stale-while-revalidate store for model catalogs. The contents are public model metadata,
 * so unlike RemoteConnectionStore this file stays unencrypted; a corrupt or unwritable file only
 * costs the next refresh and never the connection itself.
 */
internal class RemoteModelCatalogStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun load(): Map<String, RemoteModelCatalogEntry> = withContext(Dispatchers.IO) { read() }

    suspend fun save(key: String, models: List<RemoteModel>, savedAt: Long): Unit = withContext(Dispatchers.IO) {
        mutex.withLock { write(prune(read() + (key to RemoteModelCatalogEntry(models, savedAt)))) }
    }

    suspend fun removeDevice(id: String): Unit = withContext(Dispatchers.IO) {
        mutex.withLock { write(read().filterKeys { !it.startsWith("$id/") }) }
    }

    private fun prune(entries: Map<String, RemoteModelCatalogEntry>): Map<String, RemoteModelCatalogEntry> =
        if (entries.size <= MAX_ENTRIES) entries
        else entries.entries.sortedByDescending { it.value.savedAt }.take(MAX_ENTRIES).associate { it.key to it.value }

    private fun read(): Map<String, RemoteModelCatalogEntry> = try {
        if (!file.exists()) emptyMap()
        else json.decodeFromString(file.readText())
    } catch (_: Exception) { emptyMap() }

    private fun write(entries: Map<String, RemoteModelCatalogEntry>) {
        try {
            val encoded = json.encodeToString(entries).toByteArray(Charsets.UTF_8)
            val parent = file.parentFile ?: return
            Files.createDirectories(parent.toPath())
            val pending = File(parent, "${file.name}.new")
            try {
                FileOutputStream(pending).use { output -> output.write(encoded); output.fd.sync() }
                Files.move(pending.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally { Files.deleteIfExists(pending.toPath()) }
        } catch (_: Exception) { }
    }

    companion object {
        private const val MAX_ENTRIES = 32
        // Serializes file transactions across overlapping ViewModel lifetimes, as in RemoteConnectionStore.
        private val mutex = Mutex()
    }
}

/**
 * In-memory catalog cache in front of [RemoteModelCatalogStore]. Reads are synchronous so the
 * composer can publish a cached list without suspending; persistence happens off the main thread
 * and its failures are ignored by design.
 */
internal class RemoteModelCatalogCache(
    private val store: RemoteModelCatalogStore?,
    private val scope: CoroutineScope,
) {
    private val entries = mutableMapOf<String, List<RemoteModel>>()

    init {
        store?.let { disk -> scope.launch {
            runCatching { disk.load() }.getOrNull()?.forEach { (key, entry) ->
                // A fetch that landed while the disk read was in flight owns the newer list.
                if (key !in entries) entries[key] = entry.models
            }
        } }
    }

    fun cached(key: String): List<RemoteModel>? = entries[key]

    fun record(key: String, models: List<RemoteModel>) {
        entries[key] = models
        store?.let { disk -> scope.launch { runCatching { disk.save(key, models, System.currentTimeMillis()) } } }
    }

    fun forgetDevice(id: String) {
        entries.keys.removeAll { it.startsWith("$id/") }
        store?.let { disk -> scope.launch { runCatching { disk.removeDevice(id) } } }
    }
}

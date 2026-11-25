package com.newoether.agora.data.sync

import android.content.Context
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A converged deletion. Once recorded, the conversation id never comes back from an archive. */
@Serializable
internal data class ChatSyncTombstone(
    val id: String,
    val deletedAt: Long,
    val device: String = "",
)

/**
 * Deletions need an explicit signal because an archive only states what exists: a conversation
 * missing from another device's archive means "that device never had it", not "delete it".
 *
 * Tombstones are one small JSON file per deleted conversation in app storage and in the shared
 * `deleted/` folder. Deletion is permanent by design: a later edit on another device must not
 * resurrect a chat the user removed, and the predictable rule beats a timestamp race.
 */
internal class ChatSyncTombstones(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }
    private val directory: File
        get() = File(context.filesDir, RELATIVE_DIRECTORY).apply { mkdirs() }

    /** Known deletions on this device, id to deletion time. */
    fun loadLocal(): Map<String, Long> =
        directory.listFiles().orEmpty()
            .mapNotNull { file -> read(file)?.id?.let { it to file.lastModified() } }
            .toMap()

    fun read(id: String): ChatSyncTombstone? = read(File(directory, fileName(id)))

    fun record(ids: Collection<String>, deviceId: String) {
        val now = System.currentTimeMillis()
        for (id in ids) {
            val file = File(directory, fileName(id))
            if (file.exists()) continue
            write(file, ChatSyncTombstone(id = id, deletedAt = now, device = deviceId))
        }
    }

    /** Tombstones found in the shared folder that are not known locally yet. */
    fun readRemote(entry: RemoteSyncEntry, open: (RemoteSyncEntry) -> java.io.InputStream?): ChatSyncTombstone? {
        val raw = runCatching {
            open(entry)?.use { it.readBytes().decodeToString() } ?: return null
        }.getOrNull() ?: return null
        return runCatching { json.decodeFromString<ChatSyncTombstone>(raw) }.getOrNull()
            ?.takeIf { it.id.isNotBlank() }
    }

    /** Persists a remote deletion locally so later syncs do not rediscover it. */
    fun adopt(tombstone: ChatSyncTombstone): Boolean {
        val file = File(directory, fileName(tombstone.id))
        if (file.exists()) return false
        write(file, tombstone)
        return true
    }

    fun serialized(tombstone: ChatSyncTombstone): ByteArray = json.encodeToString(tombstone).toByteArray()

    private fun read(file: File): ChatSyncTombstone? =
        runCatching { json.decodeFromString<ChatSyncTombstone>(file.readText()) }.getOrNull()

    private fun write(file: File, tombstone: ChatSyncTombstone) {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        temporary.writeBytes(serialized(tombstone))
        if (!temporary.renameTo(file)) {
            temporary.copyTo(file, overwrite = true)
            temporary.delete()
        }
    }

    companion object {
        private const val RELATIVE_DIRECTORY = "chat-sync/deleted"

        fun fileName(id: String): String =
            id.encodeToByteArray().joinToString("") { "%02x".format(it.toInt() and 0xff) } + ".json"
    }
}

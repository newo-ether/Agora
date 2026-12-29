package com.newoether.agora.sync

import android.content.Context
import android.util.AtomicFile
import com.newoether.agora.data.local.AnswerBinding
import com.newoether.agora.data.local.SyncHistoryDao
import com.newoether.agora.model.AttachmentMeta
import com.newoether.agora.model.AttachmentStorage
import com.newoether.agora.model.sync.SyncBlob
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import org.json.JSONObject

/** Requests carry only message identities and a digest of a rendered occurrence.
 * Only an admitted local display copy can be served, never a path from the wire. */
internal class AnswerTransfers(
    context: Context,
    private val dao: SyncHistoryDao,
    private val store: RoomSyncStore,
    private val active: () -> String?,
) {
    companion object {
        const val PICTURE = 1
        const val POSTER = 2
        const val VIDEO = 3

        fun limit(kind: Int) = when (kind) {
            PICTURE -> 20L shl 20
            POSTER -> 2L shl 20
            VIDEO -> 128L shl 20
            else -> throw IllegalArgumentException()
        }

        fun slot(kind: Int, index: Int, link: String): String {
            val raw = link.trim().removeSurrounding("<", ">").replace("%20", " ").replace('\\', '/')
            return hash("$kind\n$index\n$raw".encodeToByteArray()).hex()
        }
    }

    class Pending(
        val owner: AnswerBinding, val kind: Int, val slot: String,
    ) {
        val done = CompletableDeferred<File?>()
        var waiters = 0
    }

    private data class Request(val pair: String, val owner: AnswerBinding, val slot: String)

    private val requests = mutableMapOf<Request, Pending>()
    fun page() = synchronized(requests) {
        requests.values.filterNot { it.done.isCompleted }.sortedByDescending { it.kind }.take(8)
    }

    private val receipts = File(context.noBackupFilesDir, "answer-bindings")
    private val pictures = File(context.filesDir, "markdown-media")
    private val videos = File(context.cacheDir, "markdown-video")
    private val images = File(context.filesDir, "images")
    private val home = File(context.filesDir, "sandbox-home")

    private fun receipt(id: String, slot: String, received: Boolean): AtomicFile {
        val key = hash("$id\n$slot".encodeToByteArray()).hex()
        return AtomicFile(File(receipts, if (received) "peer-$key" else "offer-$key"))
    }

    private fun safe(file: File, kind: Int): Boolean {
        if (!file.isFile || file.length() !in 1..limit(kind)) return false
        val base = when (kind) {
            VIDEO -> if (file.startsWith(home)) home else videos
            POSTER -> videos
            else -> pictures
        }
        // Android may alias the application directory. Reject links and traversal below it.
        return file.startsWith(base) && file.canonicalFile == base.canonicalFile.resolve(file.relativeTo(base))
    }

    @Synchronized
    private fun save(id: String, slot: String, kind: Int, file: File, received: Boolean) {
        if (!safe(file, kind)) return
        val record = receipt(id, slot, received)
        val json = JSONObject().put("file", file.path).put("size", file.length())
            .put("modified", file.lastModified()).put("kind", kind).toString()
        if (record.baseFile.isFile && record.baseFile.readText() == json) return
        receipts.mkdirs()
        val stream = record.startWrite()
        try {
            stream.write(json.encodeToByteArray())
            record.finishWrite(stream)
        } catch (e: Exception) {
            record.failWrite(stream)
            throw e
        }
    }

    @Synchronized
    private fun read(id: String, slot: String, kind: Int, received: Boolean): File? = runCatching {
        val record = receipt(id, slot, received)
        if (record.baseFile.length() !in 1..8192) return null
        val json = JSONObject(record.readFully().decodeToString())
        val file = File(json.getString("file"))
        file.takeIf { json.getInt("kind") == kind && safe(it, kind) &&
            it.length() == json.getLong("size") && it.lastModified() == json.getLong("modified") }
    }.getOrNull()

    fun publish(id: String, link: String, kind: Int, index: Int, file: File) {
        try { save(id, slot(kind, index, link), kind, file, false) } catch (_: IOException) { }
    }

    suspend fun pull(id: String, link: String, kind: Int, index: Int, fallback: Boolean = false): File? =
        withContext(Dispatchers.IO) {
            val slot = slot(kind, index, link)
            read(id, slot, kind, true)?.let { return@withContext it }
            val pair = active() ?: return@withContext null
            val owner = dao.answerByLocal(pair, id) ?: return@withContext null
            val imported = owner.runId.startsWith("peer_")
            if (!imported && !fallback) return@withContext null
            if (imported && fallback && kind == PICTURE) return@withContext null // already attempted
            if (!allowed(pair, owner)) return@withContext null
            val key = Request(pair, owner, slot)
            val item = synchronized(requests) {
                if (key !in requests && requests.size >= 64) return@withContext null
                requests.getOrPut(key) { Pending(owner, kind, slot) }.also { it.waiters++ }
            }
            try {
                withTimeoutOrNull(if (kind == VIDEO) 180000L else 24000L) { item.done.await() }
            } finally {
                synchronized(requests) {
                    if (--item.waiters == 0) requests.remove(key, item)
                }
            }
        }

    suspend fun allowed(pair: String, item: Pending): Boolean =
        allowed(pair, item.owner) && synchronized(requests) {
            !item.done.isCompleted && requests[Request(pair, item.owner, item.slot)] === item
        }

    suspend fun allowed(pair: String, owner: AnswerBinding): Boolean =
        active() == pair && store.isShared(pair, owner.root) &&
            (dao.answerByWire(pair, owner.root, owner.wireId) == owner ||
                dao.videoByWire(pair, owner.root, owner.wireId) == owner)

    // Only the original attachment published by the composer, never a path
    // supplied by a peer, a tool result, or an arbitrary sandbox link.
    private suspend fun userVideo(owner: AnswerBinding, slot: String): File? {
        val raw = dao.userVideoMeta(owner.localId) ?: return null
        val items = try { Json.decodeFromString<AttachmentMeta>(raw).items }
            catch (_: IllegalArgumentException) { return null }
        val item = items.withIndex().firstOrNull { (i, value) ->
            value.type == "video" && AnswerTransfers.slot(VIDEO, i, "user-video") == slot
        }?.value ?: return null
        if (item.unavailable || item.storage != AttachmentStorage.LOCAL_SANDBOX_RUNTIME) return null
        val relative = item.sandboxPath?.removePrefix("/home/agora/") ?: return null
        val parts = relative.split('/')
        if (parts.size != 3 || parts[0] != "attachments" || parts[2] != item.fileName ||
            parts.any { it.isBlank() || it == "." || it == ".." } || item.sandboxPath != "/home/agora/$relative") return null
        val file = File(home, relative)
        return try {
            file.takeIf { item.originalUri == "file://${it.path}" && safe(it, VIDEO) && it.length() == item.fileSize }
        } catch (_: IOException) { null }
    }

    suspend fun offer(pair: String, root: String, wire: String, slot: String, kind: Int): Pair<AnswerBinding, SyncBlob>? {
        val answer = dao.answerByWire(pair, root, wire)
        val owner = answer ?: (if (kind == VIDEO) dao.videoByWire(pair, root, wire) else null) ?: return null
        if (owner.runId.startsWith("peer_") || !allowed(pair, owner)) return null
        val file = if (answer == null) userVideo(owner, slot) ?: return null else {
            val source = dao.answerText(owner.localId) ?: return null
            val occurrence = com.newoether.agora.ui.chat.message.answerOccurrence(source, slot, kind) ?: return null
            val historical = if (kind == PICTURE)
                com.newoether.agora.ui.chat.message.historicalPicture(pictures, owner.localId, occurrence) else null
            historical ?: read(owner.localId, slot, kind, false) ?: return null
        }
        if (!safe(file, kind)) return null
        return try {
            owner to (measure(file, kind) ?: return null)
        } catch (_: IOException) { null }
    }

    // Hash exactly the bytes that would become the display copy. A later second read
    // could race replacement of the source after validation.
    private suspend fun measure(file: File, kind: Int, copy: File? = null): SyncBlob? {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        file.inputStream().use { input ->
            copy?.outputStream().use { output ->
                val buffer = ByteArray(262144)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > limit(kind)) return null
                    digest.update(buffer, 0, count)
                    output?.write(buffer, 0, count)
                }
            }
        }
        if (total == 0L || total != file.length()) return null
        return SyncBlob(digest.digest().hex(), total, file.path)
    }

    private fun target(kind: Int, digest: String) =
        File(if (kind == PICTURE) pictures else videos, "received-" + digest + if (kind == VIDEO) ".mp4" else ".img")

    suspend fun reuse(
        work: Pending, digest: String, length: Long, allowed: suspend () -> Boolean,
    ): File? {
        val output = target(work.kind, digest)
        val file = if (safe(output, work.kind)) output else {
            val hint = store.recentMedia(work.owner.root, digest) ?: return null
            val source = File(hint)
            if (source.parentFile != images.canonicalFile || source != source.canonicalFile || !source.isFile) return null
            source
        }
        if (file.length() != length) return null
        val tmp = if (output == file) null else {
            output.parentFile!!.mkdirs()
            File.createTempFile("reuse-", ".tmp", output.parentFile)
        }
        try {
            val verified = measure(file, work.kind, tmp) ?: return null
            if (verified.hash != digest || verified.size != length) return null
            requirePeerAccess(allowed)
            if (tmp != null && !tmp.renameTo(output)) return null
        } finally {
            tmp?.delete()
        }
        save(work.owner.localId, work.slot, work.kind, output, true)
        return output
    }

    fun accept(work: Pending, file: SyncBlob): File {
        val dir = if (work.kind == PICTURE) pictures else videos
        dir.mkdirs()
        val target = target(work.kind, file.hash)
        check(File(file.path).renameTo(target))
        save(work.owner.localId, work.slot, work.kind, target, true)
        return target
    }
}

package com.newoether.agora.remote

import com.newoether.agora.model.ToolImageAttachment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File

/** Private disposable files only; native images and ordinary durable tool media are untouched. */
internal class RemoteImageCache(private val directory: File, private val maxBytes: Long = 128L * 1024 * 1024) {
    private val slots = Semaphore(2)
    private val entries = LinkedHashMap<String, ToolImageAttachment>(16, .75f, true)
    private val lock = Any()

    private val downloads = mutableMapOf<String, Deferred<ToolImageAttachment>>()

    // A Compose observer restarts on every delta. Keep a single shared transfer
    // in the view model scope until the file is complete or the owner closes.
    suspend fun loadShared(scope: CoroutineScope, key: String, fetch: suspend () -> ToolImageAttachment): ToolImageAttachment {
        val download = synchronized(lock) {
            downloads[key] ?: scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                load(key) { restoreOrStore(key, fetch) }
            }.also { started ->
                downloads[key] = started
                started.invokeOnCompletion { synchronized(lock) { downloads.remove(key, started) } }
            }
        }
        return download.await()
    }

    // Only the scoped Remote ingress uses this index. Shell previews keep their own lifecycle.
    private suspend fun restoreOrStore(key: String, fetch: suspend () -> ToolImageAttachment): ToolImageAttachment {
        val prefix = "remote-" + com.newoether.agora.util.ShellCrypto.sha256Hex(key.toByteArray()) + "-"
        val existing = directory.listFiles { _, name -> name.startsWith(prefix) }?.firstOrNull()
        if (existing != null && existing.isFile) {
            val fields = existing.nameWithoutExtension.removePrefix(prefix).split('-')
            val size = existing.length()
            if (fields.size == 3 && size > 0 && fields[0].toLongOrNull() == size) {
                val mime = if (existing.extension == "jpg") "image/jpeg" else "image/" + existing.extension
                return ToolImageAttachment(existing.path, mime, size, fields[1].toIntOrNull(), fields[2].toIntOrNull())
            }
        }
        val image = fetch()
        val file = File(image.path)
        if (file.parentFile != directory || file.extension !in setOf("png", "jpg", "webp", "gif", "heic", "avif")) return image
        val name = prefix + "${image.sizeBytes}-${image.width}-${image.height}.${file.extension}"
        val saved = File(directory, name)
        return if (file.renameTo(saved)) image.copy(path = saved.path) else image
    }

    suspend fun load(key: String, fetch: suspend () -> ToolImageAttachment): ToolImageAttachment =
        withContext(Dispatchers.IO) {
            slots.withPermit {
                synchronized(lock) { entries[key]?.takeIf { File(it.path).isFile } }?.let { return@withPermit it }
                val image = fetch()
                synchronized(lock) {
                    entries[key] = image
                    File(image.path).setLastModified(System.currentTimeMillis())
                    val current = File(image.path).absolutePath
                    val recency = entries.values.mapIndexed { index, entry ->
                        File(entry.path).absolutePath to index
                    }.toMap()
                    val files = directory.listFiles().orEmpty()
                        .filter { it.isFile && !it.name.startsWith(".") }
                    var bytes = files.sumOf { it.length() }
                    var count = files.size
                    // Filesystem timestamp resolution cannot establish access order.
                    // Keep the image being returned, and count a victim only after deletion.
                    val victims = files.filter { it.absolutePath != current }.sortedWith(
                        compareBy<File> { recency[it.absolutePath] ?: -1 }
                            .thenBy { it.lastModified() }.thenBy { it.name },
                    )
                    for (old in victims) {
                        if (bytes <= maxBytes && count <= 64) break
                        val size = old.length()
                        if (old.delete()) { bytes -= size; count-- }
                    }
                    entries.entries.removeAll { !File(it.value.path).isFile }
                    image
                }
            }
        }
}

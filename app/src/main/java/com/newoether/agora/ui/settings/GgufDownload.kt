package com.newoether.agora.ui.settings

import com.newoether.agora.data.ModelDownloadSource
import com.newoether.agora.data.RecommendedGguf
import com.newoether.agora.speech.sha256
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

internal class GgufSpaceException : IOException()
internal class GgufIntegrityException : IOException()

internal data class DownloadedGguf(val path: String, val projectorPath: String = "")

internal class GgufDownload(
    private val directory: File,
    val model: RecommendedGguf,
    private val http: OkHttpClient = client,
) {
    private val part = File(directory, model.sha256 + ".part")
    private class Slot {
        val lock = Mutex()
        var verifiedBy: Any? = null
    }

    private val owner = Any()
    private val slot = synchronized(slots) { slots.getOrPut(part) { Slot() } }
    private val lock = slot.lock

    val projector: GgufDownload? = model.projectorFile()?.let { GgufDownload(directory, it, http) }

    suspend fun fetchSelection(
        includeProjector: Boolean,
        source: ModelDownloadSource = ModelDownloadSource.DEFAULT,
        progress: (Long) -> Unit,
    ) {
        val extra = projector?.takeIf { includeProjector }
        if (extra != null) withContext(Dispatchers.IO) {
            directory.mkdirs()
            val remaining = (model.size - part.length()).coerceAtLeast(0) +
                (extra.model.size - extra.part.length()).coerceAtLeast(0)
            if (directory.usableSpace < remaining + 64L * 1024 * 1024) throw GgufSpaceException()
        }
        val resumed = extra?.partialSize() ?: 0L
        fetch(source) { progress(it + resumed) }
        extra?.fetch(source) { progress(model.size + it) }
    }

    // Only hand off the pair if both verifications still belong to this download.
    fun claimSelection(filesDir: File, imports: LocalChatModelImports, includeProjector: Boolean): DownloadedGguf? {
        val extra = projector?.takeIf { includeProjector }
        val vision = extra?.claim(filesDir, imports)
        if (extra != null && vision == null) return null
        val main = claim(filesDir, imports)
        if (main == null) {
            vision?.let { imports.discard(it.absolutePath) }
            return null
        }
        return DownloadedGguf(main.absolutePath, vision?.absolutePath.orEmpty())
    }

    private companion object {
        val slots = mutableMapOf<File, Slot>()
        val client by lazy { OkHttpClient.Builder().followSslRedirects(false).build() }
    }

    suspend fun partialSize() = withContext(Dispatchers.IO) { part.length() }
    suspend fun discard() = withContext(Dispatchers.IO) {
        lock.withLock {
            slot.verifiedBy = null
            part.delete()
        }
    }

    suspend fun fetch(source: ModelDownloadSource = ModelDownloadSource.DEFAULT, progress: (Long) -> Unit) = withContext(Dispatchers.IO) {
        lock.withLock {
            slot.verifiedBy = null
            directory.mkdirs()
            if (part.length() > model.size) part.delete()
            if (directory.usableSpace < model.size - part.length() + 64L * 1024 * 1024) {
                throw GgufSpaceException()
            }
            if (part.length() < model.size) transfer(source, progress)
            currentCoroutineContext().ensureActive()
            progress(model.size)
            val magic = ByteArray(4).also { bytes -> part.inputStream().use { it.read(bytes) } }
            if (!magic.contentEquals("GGUF".toByteArray()) || part.length() != model.size || sha256(part) != model.sha256) {
                part.delete()
                throw GgufIntegrityException()
            }
            slot.verifiedBy = owner
        }
    }

    // Only move the verified file into the draft while its editor still owns the result.
    fun claim(filesDir: File, imports: LocalChatModelImports): File? {
        if (!lock.tryLock()) return null
        try {
            if (slot.verifiedBy !== owner) return null
            slot.verifiedBy = null
            val result = File(filesDir, model.prefix + UUID.randomUUID() + ".gguf")
            if (part.length() != model.size || !part.renameTo(result)) return null
            if (imports.accept(result)) return result
            result.delete()
            return null
        } finally {
            lock.unlock()
        }
    }

    private suspend fun transfer(source: ModelDownloadSource, progress: (Long) -> Unit) = coroutineScope {
        val offset = part.length()
        val request = Request.Builder().url(model.url(source)).header("Accept-Encoding", "identity")
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()
        val call = http.newCall(request)
        val cancellation = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { response ->
                val append = response.code == 206 && offset > 0
                if (response.code != 200 && !append) throw IOException("HTTP ${response.code}")
                if (append && response.header("Content-Range") != "bytes $offset-${model.size - 1}/${model.size}") {
                    part.delete()
                    throw GgufIntegrityException()
                }
                val body = response.body
                var total = if (append) offset else 0L
                if (body.contentLength() >= 0 && body.contentLength() != model.size - total) {
                    throw GgufIntegrityException()
                }
                if (directory.usableSpace < model.size - total - (if (append) 0L else offset)) throw GgufSpaceException()
                val input = body.byteStream()
                java.io.FileOutputStream(part, append).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var last = 0L
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > model.size) throw GgufIntegrityException()
                        output.write(buffer, 0, count)
                        val now = System.nanoTime()
                        if (now - last >= 100_000_000) {
                            progress(total)
                            last = now
                        }
                    }
                    if (total != model.size) throw IOException("Incomplete download")
                }
            }
        } finally {
            cancellation.cancel()
        }
    }
}

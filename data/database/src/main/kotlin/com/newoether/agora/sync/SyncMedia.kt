package com.newoether.agora.sync

import android.content.Context
import com.newoether.agora.model.sync.SyncBlob
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val MEDIA_PREFIX = "agora-media:"
internal const val FILE_LIMIT = 128L * 1024 * 1024
internal const val TOTAL_LIMIT = 512L * 1024 * 1024
private val buckets = setOf("images", "tool-media", "attachments", "run-inputs", "fork-attachments")
// AttachmentImportProcessor stores managed previews directly under filesDir.
private val importedImage = Regex("""img_[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\.img""")
private val importedVideo = Regex("vid_import_[0-9a-fA-F-]{36}\\.[a-zA-Z0-9]{1,10}")

internal fun mediaHash(ref: String): String {
    require(ref.startsWith(MEDIA_PREFIX))
    return ref.removePrefix(MEDIA_PREFIX).also { require(validId(it)) }
}

private fun privateFile(context: Context, raw: String): File {
    val base = context.filesDir.canonicalFile
    val input = File(raw.removePrefix("file://"))
    val file = if (input.toPath().startsWith(context.filesDir.toPath())) {
        File(base, input.relativeTo(context.filesDir).path)
    } else input
    require(file.isAbsolute && file == file.canonicalFile && file.toPath().startsWith(base.toPath()))
    val relative = file.relativeTo(base)
    require(relative.toPath().getName(0).toString() in buckets ||
        importedImage.matches(relative.path) || importedVideo.matches(relative.path))
    require(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
    return file
}

private suspend fun measure(source: File, destination: File? = null): SyncBlob {
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    Files.newInputStream(source.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
        destination?.let(::FileOutputStream).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= FILE_LIMIT)
                digest.update(buffer, 0, count)
                output?.write(buffer, 0, count)
            }
            output?.fd?.sync()
        }
    }
    return SyncBlob(digest.digest().hexDigest(), total, (destination ?: source).path)
}

// Resolve all source files before entering the serialized Room transaction. The transaction
// re-reads every reference. A new path that appeared meanwhile must wait for the next snapshot.
internal class LocalMedia(private val context: Context?) {
    private val byName = mutableMapOf<String, SyncBlob>()
    private val files = linkedMapOf<String, SyncBlob>()
    private val used = linkedMapOf<String, SyncBlob>()
    private var total = 0L

    suspend fun index(name: String) {
        val path = name.removePrefix("file://")
        if (path in byName) return
        val blob = measure(privateFile(requireNotNull(context), path))
        if (files.putIfAbsent(blob.hash, blob) == null) {
            total += blob.size
            require(files.size <= 1024 && total <= TOTAL_LIMIT)
        }
        byName[path] = blob
    }

    fun reference(raw: String): String {
        val blob = requireNotNull(byName[raw.removePrefix("file://")])
        used[blob.hash] = blob
        return MEDIA_PREFIX + blob.hash
    }

    fun blob(hash: String) = files[hash]
    fun referenced() = used.values.sortedBy { it.hash }
}

// Each new file is private to this import until the graph transaction commits.
// No remote string is used as a filesystem destination or local attachment path.
internal class IncomingMedia(private val context: Context?, private val pair: String) {
    private val paths = mutableMapOf<String, SyncBlob>()
    private val created = mutableListOf<File>()
    private val used = mutableSetOf<String>()
    private var committed = false

    suspend fun prepare(blobs: List<SyncBlob>, local: LocalMedia, needed: Set<String>) {
        require(blobs.map { it.hash }.toSet() == needed)
        if (blobs.isEmpty()) return
        val application = requireNotNull(context)
        val staging = File(application.noBackupFilesDir.canonicalFile, "peer-incoming/$pair")
        val directory = File(application.filesDir.canonicalFile, "images")
        require(directory == directory.canonicalFile && (directory.isDirectory || directory.mkdirs()))
        for (blob in blobs) {
            val existing = local.blob(blob.hash)
            if (existing != null) {
                require(existing.size == blob.size)
                paths[blob.hash] = existing
                continue
            }
            val source = File(staging, blob.hash + ".part")
            val expectedAlias = File(application.noBackupFilesDir, "peer-incoming/$pair/${blob.hash}.part")
            require(File(blob.path) in setOf(source, expectedAlias) && source == source.canonicalFile)
            require(Files.isRegularFile(source.toPath(), LinkOption.NOFOLLOW_LINKS))
            val target = File(directory, "sync_${UUID.randomUUID()}.${extension(source)}")
            require(target.createNewFile())
            created.add(target)
            val verified = measure(source, target)
            require(verified.hash == blob.hash && verified.size == blob.size)
            paths[blob.hash] = verified
        }
    }

    fun resolve(ref: String): String {
        val hash = mediaHash(ref)
        used += hash
        return requireNotNull(paths[hash]).path
    }

    fun reference(raw: String): String {
        val path = raw.removePrefix("file://")
        return MEDIA_PREFIX + paths.values.first { it.path == path }.hash
    }

    fun commit() {
        committed = true
        val keep = used.mapTo(hashSetOf()) { paths.getValue(it).path }
        created.filterNot { it.path in keep }.forEach { it.delete() }
    }

    fun rollback() {
        if (!committed) created.forEach { it.delete() }
    }

    private fun extension(file: File): String {
        val header = Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use {
            val bytes = ByteArray(16)
            it.read(bytes)
            bytes.toString(Charsets.ISO_8859_1)
        }
        return when {
            header.startsWith("\u0089PNG") -> "png"
            header.startsWith("\u00ff\u00d8\u00ff") -> "jpg"
            header.startsWith("GIF8") -> "gif"
            header.startsWith("WEBP", 8) -> "webp"
            header.startsWith("%PDF") -> "pdf"
            header.startsWith("ftyp", 4) -> "mp4"
            else -> "bin"
        }
    }
}

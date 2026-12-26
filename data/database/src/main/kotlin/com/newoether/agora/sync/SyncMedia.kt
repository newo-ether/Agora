package com.newoether.agora.sync

import android.content.Context
import com.newoether.agora.data.local.SyncDetail
import com.newoether.agora.model.sync.SyncBlob
import java.io.IOException
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json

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
internal class LocalMedia(private val context: Context?, val allowPending: Boolean = false) {
    private val byName = mutableMapOf<String, SyncBlob?>()
    private val original = mutableMapOf<Pair<String, String>, SyncBlob>()
    private val lost = mutableMapOf<String, MutableMap<String, SyncBlob>>()
    private val files = linkedMapOf<String, SyncBlob>()
    private val used = linkedSetOf<String>()
    private var total = 0L

    suspend fun index(id: String, body: TreeContent, previous: SyncDetail?) {
        val names = body.occurrences()
        if (names.isEmpty()) return
        if (!allowPending || previous == null) {
            names.forEach { index(it) }
            return
        }
        val wire = Json.decodeFromString<TreeContent>(previous.wire)
        val refs = wire.occurrences()
        require(names.size == refs.size)
        val sizes = if (previous.mediaSizes.isEmpty()) emptyList() else previous.mediaSizes.split(',').map { it.toLong() }
        val hashes = refs.distinct().sorted()
        require(sizes.isEmpty() || sizes.size == hashes.size)
        val lengths = hashes.zip(sizes).toMap()
        for ((i, name) in names.withIndex()) {
            val ref = refs[i]
            val blob = SyncBlob(mediaHash(ref), lengths[ref] ?: -1L, "")
            require(blob.size in -1L..FILE_LIMIT)
            index(name, id, blob)
        }
    }

    suspend fun index(name: String, id: String = "", expected: SyncBlob? = null) {
        val path = name.removePrefix("file://")
        if (path !in byName) {
            byName[path] = try {
                measure(privateFile(requireNotNull(context), path))
            } catch (e: IOException) {
                if (expected == null) throw e else null
            } catch (e: IllegalArgumentException) {
                if (expected == null) throw e else null
            }
        }
        val measured = byName[path]
        // Never publish replacement bytes under a previous grant, nor write to a lost source path.
        val blob = when {
            expected == null -> requireNotNull(measured)
            measured?.hash == expected.hash -> measured.also { require(expected.size < 0 || expected.size == it.size) }
            else -> expected
        }
        val prior = original.putIfAbsent(id to path, blob)
        require(prior == null || prior == blob)
        if (blob.path.isEmpty()) lost.getOrPut(id) { mutableMapOf() }[path] = blob
        val known = files[blob.hash]
        if (known != null && known.size >= 0 && blob.size >= 0) require(known.size == blob.size)
        if (known == null || known.size < 0 || known.path.isEmpty() && blob.path.isNotEmpty()) {
            files[blob.hash] = blob
            total += blob.size.coerceAtLeast(0) - (known?.size ?: 0).coerceAtLeast(0)
            require(files.size <= 1024 && total <= TOTAL_LIMIT)
        }
    }

    fun reference(id: String, raw: String): String {
        val path = raw.removePrefix("file://")
        val blob = requireNotNull(original[id to path] ?: original["" to path])
        used += blob.hash
        return MEDIA_PREFIX + blob.hash
    }

    fun slots(id: String, names: Set<String>): List<MediaSlot> = names.map { raw ->
        val path = raw.removePrefix("file://")
        val blob = requireNotNull(original[id to path] ?: original["" to path])
        MediaSlot(path, blob.copy(path = ""))
    }

    fun missing(id: String): Map<String, SyncBlob> = lost[id].orEmpty()
    fun blob(hash: String) = files[hash]
    fun referenced() = used.sorted().map(files::getValue)
}

private fun TreeContent.occurrences() = buildList {
    mapPaths({ path -> add(path); path }, { it })
}

internal fun TreeContent.mediaSizes(resolve: (String) -> SyncBlob?): String =
    paths().sorted().joinToString(",") { checkNotNull(resolve(mediaHash(it))).size.toString() }

// Each new file is private to this import until the graph transaction commits.
// No remote string is used as a filesystem destination or local attachment path.
internal class IncomingMedia(private val context: Context?, private val pair: String) {
    private val paths = mutableMapOf<String, SyncBlob>()
    private val created = mutableListOf<File>()
    private val pending = mutableSetOf<String>()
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
            if (existing != null && existing.size >= 0 && blob.size >= 0) require(existing.size == blob.size)
            if (existing != null && existing.path.isNotEmpty()) {
                paths[blob.hash] = existing
                continue
            }
            if (blob.path.isEmpty() && local.allowPending) {
                // Only the Room row exists until verified bytes arrive. The UUID path cannot
                // alias a remote filename and never gets opened for writing during repair.
                val placeholder = File(directory, "pending_${UUID.randomUUID()}.bin")
                paths[blob.hash] = blob.copy(path = placeholder.path, size = maxOf(blob.size, existing?.size ?: -1))
                pending += blob.hash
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

    fun available(hash: String) = hash in paths && hash !in pending
    fun blob(hash: String) = paths[hash]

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

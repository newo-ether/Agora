package com.newoether.agora.data

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.zip.Zip64Mode
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream

/** One streamed ZIP entry keeps memory independent of the number of files in a project. */
internal object SandboxHomeArchive {
    private const val HOME = "sandbox-home"
    private const val BUFFER = 128 * 1024
    private const val MAX_DEPTH = 192

    fun checkDestination(context: android.content.Context, uri: android.net.Uri) {
        val inHome = uri.scheme == "file" && uri.path?.let { path ->
            File(path).canonicalFile.startsWith(context.filesDir.resolve(HOME).canonicalFile)
        } == true
        if (inHome || uri.authority == "${context.packageName}.documents") {
            throw IOException("Choose a backup destination outside the sandbox")
        }
    }

    private fun validatePath(name: String) {
        val parts = name.split('/')
        if (name.toByteArray().size > 3900 || parts.size > MAX_DEPTH || '\\' in name || '\u0000' in name ||
            parts.any { it.isEmpty() || it == "." || it == ".." } || name.getOrNull(1) == ':'
        ) throw IOException("Invalid sandbox backup path")
    }

    suspend fun write(filesDir: File, zip: ZipArchiveOutputStream): Int {
        val context = currentCoroutineContext()
        val home = filesDir.resolve(HOME).toPath()
        val buffer = ByteArray(BUFFER)
        var count = 0
        // An unseekable destination has no known size before the final byte. Home may exceed 4 GiB.
        zip.setUseZip64(Zip64Mode.Always)
        zip.putArchiveEntry(ZipArchiveEntry(NativeBackupFormat.HOME_ENTRY))
        val tar = TarArchiveOutputStream(zip, "UTF-8").apply {
            setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
            setAddPaxHeadersForNonAsciiNames(true)
        }
        if (!Files.notExists(home, NOFOLLOW_LINKS)) {
            if (!Files.isDirectory(home, NOFOLLOW_LINKS)) throw IOException("Invalid sandbox home")
            Files.walkFileTree(home, object : SimpleFileVisitor<Path>() {
                private fun entry(path: Path, directory: Boolean): TarArchiveEntry {
                    val name = home.relativize(path).joinToString("/")
                    validatePath(name)
                    return TarArchiveEntry(if (directory) "$name/" else name, true)
                }

                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    context.ensureActive()
                    if (dir != home) {
                        tar.putArchiveEntry(entry(dir, true))
                        tar.closeArchiveEntry()
                    }
                    return FileVisitResult.CONTINUE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    context.ensureActive()
                    if (!attrs.isRegularFile) return FileVisitResult.CONTINUE
                    val record = entry(file, false).apply {
                        size = attrs.size()
                        setModTime(attrs.lastModifiedTime().toMillis())
                        mode = if (Files.isExecutable(file)) 448 else 384
                    }
                    tar.putArchiveEntry(record)
                    Files.newInputStream(file, READ, NOFOLLOW_LINKS).use { source ->
                        transfer(source, tar, buffer, record.size) { context.ensureActive() }
                    }
                    val after = Files.readAttributes(file, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                    if (!after.isRegularFile || after.size() != attrs.size() || after.fileKey() != attrs.fileKey() ||
                        after.lastModifiedTime() != attrs.lastModifiedTime()
                    ) throw IOException("Sandbox file changed during backup")
                    tar.closeArchiveEntry()
                    count++
                    return FileVisitResult.CONTINUE
                }
            })
        }
        tar.finish()
        zip.closeArchiveEntry()
        return count
    }

    /** Never merge untrusted dotfiles into the live shell environment. */
    suspend fun restore(archive: NativeBackupArchive, filesDir: File): String {
        val context = currentCoroutineContext()
        val home = filesDir.resolve(HOME).toPath()
        val stage = Files.createTempDirectory(filesDir.toPath(), ".home-restore-")
        var published = false
        try {
            val buffer = ByteArray(BUFFER)
            val size = archive.size(NativeBackupFormat.HOME_ENTRY)
            if (size < 1024L || size % 512L != 0L || size > filesDir.usableSpace) {
                throw IOException("Invalid workspace size or insufficient storage")
            }
            val input = archive.stream(NativeBackupFormat.HOME_ENTRY) ?: throw IOException("Missing sandbox home")
            input.use { checked ->
                val tar = TarArchiveInputStream(checked, "UTF-8")
                var remaining = size
                while (true) {
                    context.ensureActive()
                    val item = tar.nextEntry ?: break
                    val directory = item.linkFlag == '5'.code.toByte()
                    val regular = item.linkFlag == '0'.code.toByte() || item.linkFlag == 0.toByte()
                    if (!item.isCheckSumOK || item.isSparse || (!directory && !regular) ||
                        item.size !in 0L..remaining || (directory && item.size != 0L)
                    ) throw IOException("Invalid sandbox archive entry")
                    val name = if (directory) item.name.removeSuffix("/") else item.name
                    validatePath(name)
                    val target = stage.resolve(name).normalize()
                    if (!target.startsWith(stage) || target == stage) throw IOException("Invalid sandbox destination")
                    // The writer always emits directories before their children. Never create links.
                    if (directory) {
                        Files.createDirectory(target)
                    } else {
                        remaining -= item.size
                        Files.newOutputStream(target, CREATE_NEW, WRITE, NOFOLLOW_LINKS).use { output ->
                            transfer(tar, output, buffer, item.size) { context.ensureActive() }
                        }
                        target.toFile().setLastModified(item.lastModifiedDate.time.coerceAtLeast(0L))
                        if (item.mode and 64 != 0) target.toFile().setExecutable(true, true)
                    }
                }
                // Drive the outer CRC check even if TAR already consumed the end markers.
                while (true) {
                    context.ensureActive()
                    val n = checked.read(buffer)
                    if (n < 0) break
                    for (i in 0 until n) if (buffer[i] != 0.toByte()) throw IOException("Trailing sandbox data")
                }
            }
            context.ensureActive()
            if (Files.notExists(home, NOFOLLOW_LINKS)) Files.createDirectory(home)
            if (!Files.isDirectory(home, NOFOLLOW_LINKS)) throw IOException("Invalid sandbox home")
            val folder = "Restored-${UUID.randomUUID()}"
            Files.move(stage, home.resolve(folder))
            published = true
            return "/home/agora/$folder"
        } finally {
            if (!published) com.newoether.agora.sandbox.deleteSandboxTree(stage.toFile())
        }
    }

    private inline fun transfer(input: InputStream, output: OutputStream, buffer: ByteArray, length: Long, check: () -> Unit) {
        var left = length
        while (true) {
            check()
            val n = input.read(buffer)
            if (n < 0) break
            if (n > left) throw IOException("Sandbox file grew during copy")
            output.write(buffer, 0, n)
            left -= n
        }
        if (left != 0L) throw IOException("Short sandbox file")
    }
}

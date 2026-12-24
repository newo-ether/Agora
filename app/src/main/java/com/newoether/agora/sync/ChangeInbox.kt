package com.newoether.agora.sync

import java.io.File
import java.io.RandomAccessFile

// A single bounded transfer cache for this pair. Only reuse records authenticated
// by a fresh, authorized manifest. Discard partial writes at the first torn frame.
internal class ChangeInbox(directory: File, root: ByteArray, journal: RunJournal) : AutoCloseable {
    private val path = File(directory, NAME)
    private val file: RandomAccessFile
    private var complete = false

    init {
        require(directory.isDirectory || directory.mkdirs())
        require(!java.nio.file.Files.isSymbolicLink(directory.toPath()))
        require(!java.nio.file.Files.isSymbolicLink(path.toPath()))
        file = RandomAccessFile(path, "rw")
        try {
            val missing = journal.missing().associateBy { it.hash }.toMutableMap()
            var keep = 0L
            if (file.length() in 32L..(JOURNAL_LIMIT + 4 * 4096 + 32L)) {
                val saved = ByteArray(32).also(file::readFully)
                if (saved.contentEquals(root)) {
                    keep = 32
                    while (file.length() - file.filePointer >= 4) {
                        val length = file.readInt()
                        if (length !in 1..TREE_LIMIT || length > file.length() - file.filePointer) break
                        val data = ByteArray(length).also(file::readFully)
                        val need = missing.remove(hash(data).hex()) ?: break
                        if (need.length != length.toLong()) break
                        journal.receive(need, data)
                        keep = file.filePointer
                    }
                }
            }
            file.setLength(keep)
            file.seek(keep)
            if (keep == 0L) file.write(root)
        } catch (error: Throwable) {
            file.close()
            throw error
        }
    }

    fun append(data: ByteArray) {
        file.writeInt(data.size)
        file.write(data)
    }

    fun checkpoint() = file.fd.sync()
    fun complete() { complete = true }

    override fun close() {
        file.close()
        if (complete) path.delete()
    }

    companion object {
        const val NAME = "incoming.runs"
    }
}

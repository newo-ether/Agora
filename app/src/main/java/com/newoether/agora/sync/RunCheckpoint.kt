package com.newoether.agora.sync

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One replaceable index per direction in the private pair directory. No text or media.
 * Reuse requires a matching live projection. An ACK never grants access,
 * certifies that a peer still has a file, or overrides a fresh WANT. */
internal class RunCheckpoint(private val directory: File?, private val root: String, private val sent: Boolean) {
    private val name = root + if (sent) ".sent.ack" else ".received.ack"
    private val key = root.binary()
    private val limit = 512 * 1024

    private var confirmedEntries: Map<String, RunJournal.Need>? = null
    private var confirmedEdit: ByteArray? = null
    fun matches(edit: ByteArray) = confirmedEdit?.contentEquals(edit) == true

    fun load(): Map<String, RunJournal.Need> {
        confirmedEdit = null
        val dir = directory ?: return emptyMap()
        val path = File(dir, name)
        return try {
            if (!path.isFile || path.length() !in 33L..limit.toLong() ||
                Files.isSymbolicLink(dir.toPath()) || Files.isSymbolicLink(path.toPath())) return emptyMap()
            val data = path.readBytes()
            val body = data.copyOf(data.size - 32)
            expect(hash(body), data.copyOfRange(body.size, data.size))
            val record = fields(unpack(body, true), 5)
            expect(record.take(3), listOf(5, key, sent))
            val edit = bytes(record[3])
            fields(record[4]).also { require(it.size <= 4096) }.associate {
                val row = fields(it, 3)
                bytes(row[0]).hex() to RunJournal.Need(bytes(row[1]).hex(), row[2] as Long)
            }.also { confirmedEdit = edit; confirmedEntries = it }
        } catch (_: IOException) { emptyMap() } catch (_: RuntimeException) { emptyMap() }
    }

    fun confirm(edit: ByteArray, entries: Map<String, RunJournal.Need>) {
        if (matches(edit) && confirmedEntries == entries) return
        val dir = directory ?: return
        try {
            if (!(dir.isDirectory || dir.mkdirs()) || Files.isSymbolicLink(dir.toPath())) return
            val body = pack(listOf(5, key, sent, bytes(edit), entries.map { (stamp, need) ->
                listOf(stamp.binary(), need.hash.binary(), need.length)
            }), true)
            require(body.size + 32 <= limit)
            val tmp = File.createTempFile("ack-", ".tmp", dir)
            try {
                FileOutputStream(tmp).use { it.write(body); it.write(hash(body)); it.fd.sync() }
                Files.move(tmp.toPath(), File(dir, name).toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally { tmp.delete() }
        } catch (_: IOException) { /* Cache loss only costs a fresh encode. */ }
    }
}

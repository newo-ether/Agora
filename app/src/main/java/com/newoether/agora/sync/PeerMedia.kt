package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncBlob
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val CHUNK = 262144
private val partialName = Regex("[a-f0-9]{64}\\.part")

// These uncommitted files are private to one pairing. Never sweep the media library.
internal fun pruneIncoming(directory: File, keep: Set<String> = emptySet()) {
    if (!directory.isDirectory || java.nio.file.Files.isSymbolicLink(directory.toPath())) return
    if (keep.isEmpty()) File(directory, ChangeInbox.NAME).delete()
    directory.listFiles()?.forEach { partial ->
        val ack = keep.isEmpty() && partial.name.matches(Regex("[a-f0-9]{64}[.](sent|received)[.]ack"))
        if ((ack || partialName.matches(partial.name) && partial.name !in keep) &&
            java.nio.file.Files.isRegularFile(partial.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)
        ) partial.delete()
    }
}
private fun size(total: Long, offset: Long) = minOf(CHUNK.toLong(), total - offset).toInt()

// A chunk stream has no mid-frame rejection packet. Abort the exchange on lost access.
internal suspend fun requirePeerAccess(allowed: suspend () -> Boolean) {
    currentCoroutineContext().ensureActive()
    if (!allowed()) throw IOException("Peer transfer no longer authorized")
    currentCoroutineContext().ensureActive()
}

// Resume only the contiguous prefix that still matches the signed index.
private suspend fun verifyPrefix(file: RandomAccessFile, length: Long, hashes: List<ByteArray>): Int {
    file.seek(0)
    var index = 0
    while (index < hashes.size) {
        currentCoroutineContext().ensureActive()
        val count = size(length, file.filePointer)
        if (file.length() - file.filePointer < count) break
        val data = ByteArray(count).also(file::readFully)
        if (!hash(data).contentEquals(hashes[index])) {
            file.seek(file.filePointer - count)
            break
        }
        index++
    }
    file.setLength(file.filePointer)
    return index
}

internal class PeerMedia(
    private val profile: PhoneProfile,
    private val input: InputStream,
    private val output: OutputStream,
    private val staging: File?,
    private val progress: (String, String) -> Unit,
    private val cached: suspend (String) -> SyncChat?,
) {
    suspend fun sendTree(id: ByteArray, body: ByteArray, allowed: suspend () -> Boolean) {
        for (offset in body.indices step CHUNK) {
            requirePeerAccess(allowed)
            output.packet(listOf(10, id, offset, body.copyOfRange(offset, minOf(body.size, offset + CHUNK))))
        }
    }

    suspend fun receiveTree(id: ByteArray, descriptor: ByteArray): ByteArray {
        val header = fields(unpack(descriptor), 2)
        val length = header[1] as Long
        require(length in 1L..TREE_LIMIT.toLong())
        val body = ByteArray(length.toInt())
        for (offset in body.indices step CHUNK) {
            currentCoroutineContext().ensureActive()
            val part = fields(input.packet(), 4)
            expect(part[0], 10)
            expect(part[1], id)
            expect(part[2], offset)
            bytes(part[3], size(length, offset.toLong())).copyInto(body, offset)
        }
        expect(hash(body), bytes(header[0]))
        return body
    }

    suspend fun serveChanges(
        chat: SyncChat, journal: RunJournal, edit: ByteArray, reload: suspend () -> RunJournal,
        allowed: suspend () -> Boolean,
    ): Fields {
        var repair: RunJournal? = null
        val skipped = journal.missing().associateBy { it.hash }.toMutableMap()
        val files = chat.blobs.filter { it.path.isNotEmpty() }.associateBy { it.hash }.toMutableMap()
        while (true) {
            val request = input.packet()
            if (request.first() == 14L) {
                expect(fields(request, 3)[1], edit)
                val changes = fields(request[2])
                require(changes.size in 1..PeerInventory.PAGE_SIZE)
                for (value in changes) {
                    val key = bytes(value)
                    val digest = key.hex()
                    val data = if (journal.contains(digest)) journal.take(digest) else {
                        // The peer may have lost a previously acknowledged Run. Authorize only
                        // this manifest's original hash, once, after a fresh local read.
                        val need = requireNotNull(skipped.remove(digest))
                        val full = repair ?: reload().also { repair = it }
                        full.take(digest).also { require(it.size.toLong() == need.length && hash(it).hex() == digest) }
                    }
                    sendTree(key, data, allowed)
                }
                continue
            }
            if (request.first() != 11L) return request
            val digest = bytes(fields(request, 3)[2])
            expect(request, listOf(11, edit, digest))
            requirePeerAccess(allowed)
            val blob = requireNotNull(files.remove(digest.hex()))
            progress(chat.root, "Transferring attachments")
            serveFile(blob, edit, allowed)
        }
    }

    suspend fun serveFile(blob: SyncBlob, edit: ByteArray, allowed: suspend () -> Boolean) {
        val digest = blob.hash.binary()
        RandomAccessFile(blob.path, "r").use { file ->
            require(file.length() == blob.size)
            val hashes = mutableListOf<ByteArray>()
            val sha = MessageDigest.getInstance("SHA-256")
            while (file.filePointer < blob.size) {
                currentCoroutineContext().ensureActive()
                val data = ByteArray(size(blob.size, file.filePointer)).also(file::readFully)
                sha.update(data)
                hashes.add(hash(data))
            }
            expect(sha.digest(), digest)
            val manifest = profile.record(4, edit, nonce(), digest, blob.size, hashes)
            val manifestId = hash(pack(manifest))
            requirePeerAccess(allowed)
            output.packet(listOf(7, manifest))
            val resume = fields(input.packet(), 3)
            val start = resume[2] as Long
            expect(resume, listOf(12, manifestId, start))
            require(start in 0L..hashes.size.toLong())
            file.seek(minOf(start * CHUNK, blob.size))
            for (i in start.toInt() until hashes.size) {
                val data = ByteArray(size(blob.size, file.filePointer)).also(file::readFully)
                expect(hash(data), hashes[i])
                requirePeerAccess(allowed)
                output.packet(listOf(13, manifestId, i, data))
            }
        }
    }

    private suspend fun matches(file: RandomAccessFile, length: Long, digest: ByteArray): Boolean {
        if (file.length() != length) return false
        val sha = MessageDigest.getInstance("SHA-256")
        file.seek(0)
        val buffer = ByteArray(CHUNK)
        while (file.filePointer < length) {
            currentCoroutineContext().ensureActive()
            val count = size(length, file.filePointer)
            file.readFully(buffer, 0, count)
            sha.update(buffer, 0, count)
        }
        return sha.digest().contentEquals(digest)
    }

    suspend fun receiveChanges(
        root: ByteArray, edit: ByteArray, manifest: ByteArray,
        apply: suspend (SyncChat) -> Unit, allowed: suspend () -> Boolean,
    ): Boolean {
        requirePeerAccess(allowed)
        val local = cached(root.hex())
        val checkpoint = RunCheckpoint(staging, root.hex(), sent = false)
        val journal = RunJournal.open(manifest, root, local, checkpoint, edit)
        if (journal.confirmedLocal) return true
        val transfer = if (journal.missing().size > 1) ChangeInbox(requireNotNull(staging), root, journal) else null
        transfer.use { inbox ->
            for (page in journal.pages()) {
                requirePeerAccess(allowed)
                output.packet(listOf(14, edit, page.map { it.hash.binary() }))
                for (need in page) {
                    val key = need.hash.binary()
                    val data = receiveTree(key, pack(listOf(key, need.length)))
                    journal.receive(need, data)
                    inbox?.append(data)
                }
                inbox?.checkpoint()
            }
            inbox?.complete()
        }
        val history = journal.materialize()
        requirePeerAccess(allowed)
        apply(history)
        val have = local?.blobs.orEmpty().filter { it.path.isNotEmpty() }.mapTo(hashSetOf()) { it.hash }
        val missing = history.blobs.filter { it.hash !in have && it.hash in journal.available }
        if (missing.isNotEmpty()) {
            // A disconnect during download cannot roll the committed trace back.
            val received = fetchFiles(history.copy(blobs = missing), edit, allowed = allowed)
            try {
                val ready = received.blobs.associateBy { it.hash }
                requirePeerAccess(allowed)
                apply(history.copy(blobs = history.blobs.map { ready[it.hash] ?: it }))
            } finally {
                received.blobs.forEach { File(it.path).delete() }
            }
        }
        if (history.blobs.any { it.hash !in journal.available }) return false
        requirePeerAccess(allowed)
        journal.confirm(checkpoint, edit)
        return true
    }

    internal suspend fun fetchFiles(
        chat: SyncChat, edit: ByteArray, answers: Boolean = false, allowed: suspend () -> Boolean,
    ): SyncChat {
        if (chat.blobs.isEmpty()) return chat
        requirePeerAccess(allowed)
        progress(chat.root, "Transferring attachments")
        val directory = if (answers) File(requireNotNull(staging), "answers") else requireNotNull(staging)
        require(directory.isDirectory || directory.mkdirs())
        require(!java.nio.file.Files.isSymbolicLink(directory.toPath()))
        pruneIncoming(directory, chat.blobs.mapTo(hashSetOf()) { it.hash + ".part" })
        return chat.copy(blobs = chat.blobs.map { blob ->
            currentCoroutineContext().ensureActive()
            val path = File(directory, blob.hash + ".part")
            require(path.canonicalFile == File(directory.canonicalFile, path.name))
            val digest = blob.hash.binary()
            RandomAccessFile(path, "rw").use { file ->
                if (!matches(file, blob.size, digest)) {
                    requirePeerAccess(allowed)
                    output.packet(listOf(11, edit, digest))
                    val packet = fields(input.packet(), 2)
                    expect(packet[0], 7)
                    val signed = fields(packet[1], 2)
                    val manifest = fields(profile.read(signed), 6)
                    val hashes = fields(manifest[5], ((blob.size + CHUNK - 1) / CHUNK).toInt()).map { bytes(it) }
                    expect(manifest, listOf(4, edit, bytes(manifest[2]), digest, blob.size, hashes))
                    val id = hash(pack(signed))
                    val start = verifyPrefix(file, blob.size, hashes)
                    requirePeerAccess(allowed)
                    output.packet(listOf(12, id, start))
                    for (i in start until hashes.size) {
                        val part = fields(input.packet(), 4)
                        expect(part[0], 13)
                        expect(part[1], id)
                        expect(part[2], i)
                        val data = bytes(part[3], size(blob.size, file.filePointer))
                        expect(hash(data), hashes[i])
                        requirePeerAccess(allowed)
                        file.write(data)
                    }
                    require(matches(file, blob.size, digest))
                }
            }
            blob.copy(path = path.absolutePath)
        })
    }
}

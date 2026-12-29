package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal class AnswerExchange(
    private val peer: PhoneProfile,
    private val input: InputStream,
    private val output: OutputStream,
    staging: File,
    private val files: AnswerTransfers,
) {
    private val media = PeerMedia(peer, input, output, staging, { _, _ -> }, { null })
    private val pair = peer.pair

    suspend fun exchange() {
        for (item in files.page()) {
            var result: File? = null
            try {
                val owner = item.owner
                if (!files.allowed(pair, item)) continue
                val request = listOf(30, owner.root.binary(), owner.wireId.binary(), item.kind, item.slot.binary())
                output.packet(request)
                val packet = input.packet()
                expect(packet.first(), 31)
                if (packet.size == 1) continue
                val signed = fields(fields(packet, 2)[1], 2)
                val content = fields(peer.read(signed), 4)
                val length = content[3] as Long
                require(length in 1..AnswerTransfers.limit(item.kind))
                val digest = bytes(content[2])
                expect(content, listOf(31, hash(pack(request)), digest, length))
                val edit = hash(pack(signed))
                val allowed: suspend () -> Boolean = { files.allowed(pair, item) }
                requirePeerAccess(allowed)
                val reused = files.reuse(item, digest.hex(), length, allowed)
                if (reused != null) {
                    requirePeerAccess(allowed)
                    result = reused
                    output.packet(listOf(32, edit))
                    continue
                }
                val tree = SyncChat(owner.root, "", emptyList(), emptyList(), true, listOf(SyncBlob(digest.hex(), length, "")))
                val file = media.fetchFiles(tree, edit, answers = true, allowed).blobs.single()
                try {
                    requirePeerAccess(allowed)
                    result = files.accept(item, file)
                    output.packet(listOf(32, edit))
                } finally {
                    File(file.path).delete()
                }
            } finally {
                item.done.complete(result)
            }
        }
        output.packet(listOf(32))
        repeat(9) { i ->
            val query = input.packet()
            if (query.first() == 32L) {
                expect(query, listOf(32))
                return
            }
            require(i < 8 && query.size == 5 && query.first() == 30L)
            val kind = Math.toIntExact(query[3] as Long)
            AnswerTransfers.limit(kind)
            val offer = files.offer(pair, bytes(query[1]).hex(), bytes(query[2]).hex(), bytes(query[4]).hex(), kind)
            if (offer == null || !files.allowed(pair, offer.first)) {
                output.packet(listOf(31))
                return@repeat
            }
            val (owner, file) = offer
            val digest = file.hash.binary()
            val descriptor = peer.record(31, hash(pack(query)), digest, file.size)
            output.packet(listOf(31, descriptor))
            val edit = hash(pack(descriptor))
            var next = input.packet()
            if (next.first() == 11L) {
                expect(next, listOf(11, edit, digest))
                require(files.allowed(pair, owner))
                media.serveFile(file, edit) { files.allowed(pair, owner) }
                next = input.packet()
            }
            expect(next, listOf(32, edit))
        }
    }
}

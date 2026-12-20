package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncChat
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException

internal class PeerProtocol(
    private val profile: PhoneProfile,
    private val input: InputStream,
    private val output: OutputStream,
    staging: java.io.File? = null,
    private val progress: (String, String) -> Unit = { _, _ -> },
    cached: suspend (String) -> SyncChat? = { null },
    private val canReceiveFull: suspend (String) -> Boolean = { false },
    private val inventory: PeerInventory = PeerInventory(),
    private val generationActive: suspend (String) -> Boolean = { false },
) {
    private val media = PeerMedia(profile, input, output, staging, progress, cached)
    private val local = profile.keys.id
    private val remote = profile.remoteId
    private val roster = profile.rosterId
    private val audience = listOf(local, remote).sortedBy { it.hex() }
    private val end = listOf(5, 0, null, listOf(roster))
    private val empty = emptyList<Any>()
    private fun scope(root: ByteArray) = listOf(2, root, roster, empty, audience, false, empty, null)
    private fun want(a: ByteArray, b: ByteArray) = listOf(6, listOf(a, b).sortedBy { it.hex() })

    fun authenticateSession() {
        val hello = listOf(1, 2, 0, profile.owner, local, nonce(), roster)
        output.packet(hello)
        val reply = fields(input.packet(), 7)
        expect(reply, listOf(1, 2, 1, profile.owner, remote, bytes(reply[5]), roster))
        val session = hash(domain("session", hello, reply))
        output.packet(listOf(2, profile.keys.sign(domain("proof", session, 0))))
        val proof = fields(input.packet(), 2)
        expect(proof[0], 2)
        verify(bytes(profile.desktop[0]), domain("proof", session, 1), bytes(proof[1], 64))
    }

    suspend fun sendRoots(
        roots: Collection<String>,
        read: suspend (String) -> SyncChat?,
        allowed: suspend (String) -> Boolean,
        unavailable: suspend (String) -> String = { "Some chats pending" },
    ): Boolean {
        var complete = roots.size <= PeerInventory.PAGE_SIZE
        for (key in inventory.page(roots)) {
            val chat = read(key)
            if (chat == null || !allowed(chat.root)) {
                progress(key, unavailable(key))
                complete = false
                continue
            }
            val root = chat.root.binary()
            val payload = try {
                chat.payload()
            } catch (_: IllegalArgumentException) {
                progress(key, "Sync blocked")
                complete = false
                continue
            }
            val scopeRecord = profile.record(*scope(root).toTypedArray())
            val scopeId = hash(pack(scopeRecord))
            val edit = profile.record(3, root, scopeId, empty, if (chat.full) 2 else 1,
                if (chat.full) pack(listOf(hash(payload), payload.size)) else payload)
            val id = hash(pack(edit))
            output.packet(listOf(5, 1, root, listOf(scopeId)))
            output.packet(listOf(5, if (chat.full) 3 else 2, root, listOf(id)))
            var response = input.packet()
            val requested = response.first() == 6L
            if (requested) {
                expect(response, want(scopeId, id))
                require(allowed(chat.root))
                progress(key, "Syncing")
                output.packet(listOf(7, scopeRecord))
                output.packet(listOf(7, edit))
                response = if (chat.full) {
                    media.sendTree(id, payload) { allowed(key) }
                    media.serveFiles(chat, id) { allowed(key) }
                } else input.packet()
            }
            if (response.first() == 9L) {
                val refused = response[1] == 2L
                expect(response, listOf(9, if (refused) 2 else 1, id))
                progress(key, when {
                    refused -> "Peer not sharing"
                    !requested -> "Generation active"
                    else -> "Peer rejected"
                })
                complete = false
                continue
            }
            expect(fields(response, 2)[0], 7)
            expect(profile.read(fields(response[1], 2)), listOf(5, local, id, 1))
            progress(key, "Synced")
        }
        output.packet(end)
        return complete
    }

    private fun transfer(id: ByteArray): Fields {
        val packet = fields(input.packet(), 2)
        expect(packet[0], 7)
        val record = fields(packet[1], 2)
        expect(hash(pack(record)), id)
        return profile.read(record)
    }

    suspend fun receiveChats(
        apply: suspend (SyncChat) -> Unit,
        applied: MutableMap<String, String>,
        stillShared: suspend (String) -> Boolean,
    ): Boolean {
        var complete = true
        val seen = mutableSetOf<String>()
        while (true) {
            val header = fields(input.packet(), 4)
            if (header[2] == null) {
                expect(header, end)
                return complete
            }
            val root = bytes(header[2])
            val key = root.hex()
            PeerInventory.accept(seen, key)
            val scopeId = bytes(fields(header[3], 1)[0])
            expect(header, listOf(5, 1, root, listOf(scopeId)))
            val offer = fields(input.packet(), 4)
            val id = bytes(fields(offer[3], 1)[0])
            val full = offer[1] == 3L
            expect(offer, listOf(5, if (full) 3 else 2, root, listOf(id)))
            if (full && !canReceiveFull(key)) {
                output.packet(listOf(9, 2, id))
                progress(key, "Sync blocked")
                complete = false
                continue
            }
            if (applied[key] != id.hex() || !stillShared(key)) {
                // A temporary refusal before WANT skips the tree and all blobs. No receipt is issued.
                if (generationActive(key)) {
                    output.packet(listOf(9, 1, id))
                    progress(key, "Generation active")
                    complete = false
                    continue
                }
                progress(key, "Syncing")
                output.packet(want(scopeId, id))
                expect(transfer(scopeId), scope(root))
                val edit = fields(transfer(id), 6)
                val body = bytes(edit[5], -1)
                expect(edit, listOf(3, root, scopeId, empty, if (full) 2 else 1, body))
                val data = if (full) media.receiveTree(id, body) else body
                try {
                    val incoming = media.fetchFiles(parseChat(data, root, full), id)
                    try {
                        apply(incoming)
                    } finally {
                        incoming.blobs.forEach { java.io.File(it.path).delete() }
                    }
                } catch (e: RuntimeException) {
                    if (e is CancellationException || (e !is IllegalArgumentException && e !is IllegalStateException)) throw e
                    progress(key, when ((e as? RoomSyncStore.UnsupportedHistory)?.code) {
                        "busy" -> "Generation active"
                        "media" -> "Missing attachment"
                        "limit" -> "History limit"
                        "unsupported" -> "Unsupported history"
                        else -> "Sync blocked"
                    })
                    output.packet(listOf(9, 1, id))
                    complete = false
                    continue
                }
                applied[key] = id.hex()
            }
            output.packet(listOf(7, profile.record(5, remote, id, 1)))
            progress(key, "Received")
        }
    }
}

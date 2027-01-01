package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncChat
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CancellationException

internal class PeerUpgradeRequired : Exception()

internal class PeerProtocol(
    private val profile: PhoneProfile,
    private val input: InputStream,
    private val output: OutputStream,
    private val staging: java.io.File? = null,
    private val progress: (String, String) -> Unit = { _, _ -> },
    cached: suspend (String) -> SyncChat? = { null },
    private val canReceiveFull: suspend (String) -> Boolean = { false },
    private val inventory: PeerInventory = PeerInventory(),
    private val offer: (suspend (String, Set<String>) -> SyncOffer?)? = null,
    private val proofs: ReopenProof? = null,
    private val generationActive: suspend (String) -> Boolean = { false },
) {
    private val media = PeerMedia(profile, input, output, staging, progress, cached)
    // Same-session echo only. A changed peer or a restart must take the normal
    // incoming path. Remember only the digest of a successfully acknowledged offer.
    private val acknowledged = mutableMapOf<String, String>()
    private val local = profile.keys.id
    private val remote = profile.remoteId
    private val roster = profile.rosterId
    private val audience = listOf(local, remote).sortedBy { it.hex() }
    private val end = listOf(5, 0, null, listOf(roster))
    private val empty = emptyList<Any>()
    private fun scope(root: ByteArray) = listOf(2, root, roster, empty, audience, false, empty, null)
    private fun want(a: ByteArray, b: ByteArray) = listOf(6, listOf(a, b).sortedBy { it.hex() })

    fun authenticateSession(version: Int = 5): ByteArray {
        val hello = listOf(1, version, 0, profile.owner, local, nonce(), roster)
        output.packet(hello)
        val reply = try {
            fields(input.packet(), 7)
        } catch (_: java.io.EOFException) {
            // Legacy authenticated listeners close immediately on an unsupported hello.
            throw PeerUpgradeRequired()
        }
        if (reply[1] != version.toLong()) throw PeerUpgradeRequired()
        expect(reply, listOf(1, version, 1, profile.owner, remote, bytes(reply[5]), roster))
        val session = hash(domain("session", hello, reply))
        output.packet(listOf(2, profile.keys.sign(domain("proof", session, 0))))
        val proof = fields(input.packet(), 2)
        expect(proof[0], 2)
        verify(bytes(profile.desktop[0]), domain("proof", session, 1), bytes(proof[1], 64))
        return session
    }

    suspend fun sendRoots(
        roots: Collection<String>,
        read: suspend (String) -> SyncChat?,
        allowed: suspend (String) -> Boolean,
        unavailable: suspend (String) -> String = { "Some chats pending" },
    ): Boolean {
        var complete = roots.size <= PeerInventory.PAGE_SIZE
        for (key in inventory.page(roots)) {
            // Offer the original signed identifiers. On WANT rebuild before releasing any data.
            val cached = proofs?.read(key)?.takeIf { allowed(key) && !generationActive(key) }
            var request: Fields? = null
            if (cached != null) {
                val scope = cached[0].binary()
                val edit = cached[1].binary()
                output.packet(listOf(5, 1, key.binary(), listOf(scope)))
                output.packet(listOf(5, 3, key.binary(), listOf(edit)))
                val reply = input.packet()
                if (reply.first() != 6L) {
                    if (!receipt(reply, key, edit, false) || !allowed(key) || proofs.read(key) != cached)
                        complete = false
                    else progress(key, "Synced")
                    continue
                }
                expect(reply, want(scope, edit))
                request = reply
            }
            val checkpoint = RunCheckpoint(staging, key, sent = true)
            val known = checkpoint.load()
            val sparse = offer?.invoke(key, known.keys)
            val chat = if (offer == null) read(key) else sparse?.chat
            if (chat == null || !allowed(chat.root)) {
                check(cached == null)
                progress(key, unavailable(key))
                complete = false
                continue
            }
            val root = chat.root.binary()
            require(chat.root == key)
            val payload: ByteArray
            val journal = try {
                RunJournal.capture(chat, known = known, offer = sparse).also { payload = it.manifest() }
            } catch (_: IllegalArgumentException) {
                check(cached == null)
                progress(key, "Sync blocked")
                complete = false
                continue
            }
            // The peer can still have its original edit ID after we lose a file.
            // A receipt predating the loss must not skip its repair offer.
            if (chat.blobs.any { it.path.isEmpty() }) inventory.receipts.remove(key)
            val scopeRecord = profile.record(*scope(root).toTypedArray())
            val scopeId = hash(pack(scopeRecord))
            val edit = profile.record(3, root, scopeId, empty, 3, pack(listOf(hash(payload), payload.size)))
            val id = hash(pack(edit))
            var response = if (cached != null) {
                check(allowed(key) && cached[0] == scopeId.hex() && cached[1] == id.hex())
                checkNotNull(request)
            } else {
                if (!allowed(key)) {
                    complete = false
                    continue
                }
                output.packet(listOf(5, 1, root, listOf(scopeId)))
                output.packet(listOf(5, 3, root, listOf(id)))
                input.packet()
            }
            val requested = response.first() == 6L
            if (requested) {
                expect(response, want(scopeId, id))
                require(allowed(chat.root))
                progress(key, "Syncing")
                output.packet(listOf(7, scopeRecord))
                output.packet(listOf(7, edit))
                media.sendTree(id, payload) { allowed(key) }
                response = media.serveChanges(chat, journal, id, {
                    require(allowed(key))
                    RunJournal.capture(requireNotNull(read(key)))
                }) { allowed(key) }
            }
            if (!receipt(response, key, id, requested)) {
                complete = false
                continue
            }
            if (!allowed(key)) {
                complete = false
                continue
            }
            journal.confirm(checkpoint, id)
            if (offer != null && chat.blobs.all { it.path.isNotEmpty() }) {
                val digest = hash(payload).hex()
                acknowledged[key] = digest
                if (chat.full && chat.blobs.isEmpty()) proofs?.acknowledged(key, digest, scopeId, id)
            }
            progress(key, "Synced")
        }
        output.packet(end)
        return complete
    }

    private fun receipt(response: Fields, key: String, id: ByteArray, requested: Boolean): Boolean {
        if (response.first() == 9L) {
            val code = response[1] as Long
            require(code in 1L..2L || code == 3L && requested)
            expect(response, listOf(9, code, id))
            progress(key, when {
                code == 3L -> "Missing attachment"
                code == 2L -> "Peer not sharing"
                !requested -> "Generation active"
                else -> "Peer rejected"
            })
            return false
        }
        expect(fields(response, 2)[0], 7)
        expect(profile.read(fields(response[1], 2)), listOf(5, local, id, 1))
        return true
    }

    private fun transfer(id: ByteArray): Fields {
        val packet = fields(input.packet(), 2)
        expect(packet[0], 7)
        val record = fields(packet[1], 2)
        expect(hash(pack(record)), id)
        return profile.read(record)
    }

    private suspend fun confirmedEcho(key: String, edit: ByteArray, manifest: ByteArray): Boolean {
        val digest = acknowledged.remove(key) ?: return false
        if (digest != hash(manifest).hex()) return false
        val sent = RunCheckpoint(staging, key, sent = true).load()
        if (sent.isEmpty()) return false
        val fresh = offer?.invoke(key, sent.keys) ?: return false
        if (fresh.chat.blobs.any { it.path.isEmpty() }) return false
        val journal = RunJournal.capture(fresh.chat, known = sent, offer = fresh)
        if (!journal.manifest().contentEquals(manifest) || !canReceiveFull(key)) return false
        journal.confirm(RunCheckpoint(staging, key, sent = false), edit)
        return true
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
            expect(offer, listOf(5, 3, root, listOf(id)))
            if (!canReceiveFull(key)) {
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
                val proof = proofs?.read(key)
                if (proof != null && proof[2] == scopeId.hex() && proof[3] == id.hex() && stillShared(key)) {
                    requirePeerAccess { canReceiveFull(key) }
                    applied[key] = id.hex()
                    output.packet(listOf(7, profile.record(5, remote, id, 1)))
                    progress(key, "Received")
                    continue
                }
                progress(key, "Syncing")
                output.packet(want(scopeId, id))
                expect(transfer(scopeId), scope(root))
                val edit = fields(transfer(id), 6)
                val body = bytes(edit[5], -1)
                expect(edit, listOf(3, root, scopeId, empty, 3, body))
                val data = media.receiveTree(id, body)
                try {
                    val fence = proofs?.beginEcho(key, data)
                    if (confirmedEcho(key, id, data)) {
                        if (fence != null) proofs.received(key, fence, scopeId, id)
                    } else if (!media.receiveChanges(root, id, data, apply) { canReceiveFull(key) }) {
                        progress(key, "Missing attachment")
                        output.packet(listOf(9, 3, id))
                        complete = false
                        continue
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
            }
            // An ACK or a remembered edit cannot stand in for a live root grant.
            requirePeerAccess { canReceiveFull(key) }
            applied[key] = id.hex()
            output.packet(listOf(7, profile.record(5, remote, id, 1)))
            progress(key, "Received")
        }
    }
}

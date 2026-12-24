package com.newoether.agora.sync

import java.io.File
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class LibraryGrants(private val root: File, private val owner: LibraryOwner) {
    private val fence = Mutex()
    private val cache = mutableMapOf<String, LibraryJournal>()
    private fun marker(pair: String) = File(root, pair.binary().hex() + "/L1")
    fun upgraded(pair: String) = marker(pair).exists()
    private fun path(pair: String, kind: Int) = File(marker(pair).parentFile, "$kind.grant")
    private fun read(pair: String, kind: Int): Fields {
        val file = path(pair, kind)
        return if (file.exists()) fields(unpack(file.readBytes()), 2) else emptyList()
    }
    suspend fun controls(pair: String) = fence.withLock { (1..4).map { read(pair, it) } }
    suspend fun preview(kind: Int) = owner.items(kind).let { items ->
        items.size to items.sumOf { it.content().values.sumOf { bytes -> bytes.size.toLong() } }
    }
    private fun retire(pair: String, kind: Int, keepEnabled: Boolean = false) {
        val file = path(pair, kind)
        // Replace the old agreement atomically so a peer stop cannot erase local intent.
        if (keepEnabled) libSave(file, pack(listOf(nonce(), null)))
        else if (file.exists()) check(file.delete())
        owner.isolate(kind, emptySet())
        cache.entries.removeAll { (_, journal) ->
            if (journal.codec.kind != kind || bytes(journal.codec.scope[1]).hex() != pair) false
            else {
                File(journal.codec.folder, "partial").delete()
                true
            }
        }
    }
    suspend fun set(pair: String, kind: Int, enabled: Boolean) = fence.withLock {
        libTags(kind)
        val file = path(pair, kind)
        if (enabled && !file.exists()) {
            libSave(marker(pair), byteArrayOf(1))
            libSave(file, pack(listOf(nonce(), null)))
        } else if (!enabled) retire(pair, kind)
    }
    suspend fun invalidate(pair: String, kind: Int) = fence.withLock {
        retire(pair, kind)
        LibraryBindings.reset(marker(pair).parentFile!!, kind)
    }
    suspend fun forget(pair: String) { for (i in 1..4) invalidate(pair, i) }
    private fun matches(pair: String, epoch: Fields, actor: Int): Boolean {
        val grant = read(pair, (epoch[2] as Number).toInt())
        return grant.isNotEmpty() && bytes(grant[0]).contentEquals(bytes(epoch[3 + actor])) &&
            grant[1] != null && bytes(grant[1]).contentEquals(bytes(epoch[4 - actor]))
    }
    private fun journal(pair: String, actor: Int, kind: Int, mine: Fields): LibraryJournal {
        val epoch = listOf(1, pair.binary(), kind) + (if (actor == 0) mine else mine.reversed())
        val id = hash(pack(epoch)).hex()
        return cache.getOrPut(id) {
            val directory = checkNotNull(marker(pair).parentFile)
            LibraryJournal(LibraryCodec(File(directory, id), epoch, kind), actor, owner, directory)
        }
    }
    fun restore(peer: PhoneProfile) {
        val actor = if (peer.keys.id.hex() < peer.remoteId.hex()) 0 else 1
        for (kind in 1..4) {
            val mine = read(peer.pair, kind)
            if (mine.getOrNull(1) != null) journal(peer.pair, actor, kind, mine)
        }
    }
    suspend fun agree(pair: String, actor: Int, sent: List<Fields>, remote: Fields): List<LibraryJournal> = fence.withLock {
        val result = mutableListOf<LibraryJournal>()
        for (kind in 1..4) {
            val mine = sent[kind - 1]
            val theirs = fields(remote[kind - 1])
            require(theirs.size == 2 || theirs.isEmpty())
            if (mine.isEmpty()) continue
            expect(read(pair, kind), mine)
            if (theirs.isEmpty() || mine[1] != null && !bytes(mine[1]).contentEquals(bytes(theirs[0]))) {
                if (mine[1] != null) retire(pair, kind, keepEnabled = true)
                continue
            }
            if (mine[1] == null) {
                // The peer may still be advertising acceptance of our retired contribution.
                if (theirs[1] != null && !bytes(theirs[1]).contentEquals(bytes(mine[0]))) continue
                libSave(path(pair, kind), pack(listOf(mine[0], bytes(theirs[0]))))
                continue
            }
            if (theirs[1] == null || !bytes(theirs[1]).contentEquals(bytes(mine[0]))) continue
            result += journal(pair, actor, kind, mine)
        }
        result
    }
    suspend fun <T> guarded(j: LibraryJournal, block: suspend () -> T): T = fence.withLock {
        check(j in cache.values && matches(bytes(j.codec.scope[1]).hex(), j.codec.scope, j.actor))
        block()
    }
    private fun active(pair: String, kind: Int) = cache.values.singleOrNull {
        it.codec.kind == kind && bytes(it.codec.scope[1]).hex() == pair && matches(pair, it.codec.scope, it.actor)
    }
    suspend fun status(pair: String, kind: Int) = fence.withLock {
        val j = active(pair, kind)
        when {
            read(pair, kind).isEmpty() -> 0
            j == null -> 1
            j.reviews().isNotEmpty() -> 3
            j.failed -> 4
            else -> 2
        }
    }
    suspend fun review(pair: String, kind: Int, index: Int = 0): LibraryReview? = fence.withLock {
        val j = active(pair, kind) ?: return@withLock null
        val rows = j.reviews()
        if (rows.isEmpty()) return@withLock null
        val position = index.coerceIn(rows.indices)
        j.describe(rows[position], position, rows.size)
    }
    suspend fun resolve(pair: String, kind: Int, review: LibraryReview, choice: String, name: String = "") = fence.withLock {
        val journal = active(pair, kind) ?: return@withLock false
        if (review.epoch != journal.codec.folder.name || journal.reviews().none { it == review.row }) return@withLock false
        journal.resolve(review.row, choice, name)
        journal.reviews().none { it.id == review.row.id }
    }
}

package com.newoether.agora.sync

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Session-bound signed L1 records. Only reachable, explicitly requested blobs leave the owner. */
internal class LibraryExchange(
    private val peer: PhoneProfile, private val input: InputStream, private val output: OutputStream,
    private val grants: LibraryGrants, private val session: ByteArray,
) {
    private var written = 0
    private var read = 0
    private fun send(vararg parts: Any?) {
        val data = pack(parts.toList())
        output.packet(listOf(15, peer.record(10, peer.rosterId, peer.remoteId, session, written++, hash(data)), data))
    }
    private fun next(): Fields {
        val f = fields(input.packet(), 3)
        expect(f[0], 15)
        val data = bytes(f[2], -1)
        expect(peer.read(fields(f[1], 2)), listOf(10, peer.rosterId, peer.keys.id, session, read++, hash(data)))
        return unpack(data)
    }
    suspend fun exchange() {
        val controls = grants.controls(peer.pair)
        send(0, controls)
        val reply = fields(next(), 2)
        expect(reply[0], 0)
        val actor = if (peer.keys.id.hex() < peer.remoteId.hex()) 0 else 1
        val journals = grants.agree(peer.pair, actor, controls, fields(reply[1], 4))
        for (j in journals) {
            val scope = j.codec.scope
            grants.guarded(j) { send(9, scope, j.repairRequests()) }
            val request = fields(next(), 3)
            expect(request.take(2), listOf(9, scope))
            grants.guarded(j) { j.reoffer(fields(request[2])) }
        }
        for (j in journals) offer(j)
        for (j in journals) receive(j)
    }
    private suspend fun offer(j: LibraryJournal) {
        val c = j.codec
        val page = grants.guarded(j) { j.scan(); j.page() }
        var budget = LIB_LIMIT
        for (row in page) {
            if (budget <= 0) break
            val data = j.data(row)
            val rev = hash(data)
            val key = c.key(row.id)
            val refs = c.refs(row.state)
            grants.guarded(j) {
                j.advance(row.id)
                send(1, key, rev, data.size, row.state.clock)
            }
            expect(next(), listOf(2, key, rev))
            grants.guarded(j) { send(3, key, rev, data) }
            var remaining = 64
            while (true) {
                val f = next()
                if (f[0] == 7L) { expect(f, listOf(7, key, rev)); break }
                if (f[0] == 6L) {
                    fields(f, 7)
                    expect(f.take(4), listOf(6, key, peer.keys.id, rev))
                    bytes(f[4])
                    require(fields(f[5], 2).zip(row.state.clock).all { (a,b) -> a as Long >= b })
                    require(f[6] == 0L || f[6] == 1L)
                    grants.guarded(j) { j.ack(row.id, rev.hex()) }
                    break
                }
                require(--remaining >= 0)
                fields(f, 5)
                expect(f.take(3), listOf(4, key, rev))
                val ref = refs.single { pack(libRef(it)).contentEquals(pack(f[3])) }
                val content = c.read(ref)
                val offset = f[4] as Long
                require(offset in 0L..content.size.toLong())
                val n = minOf(content.size - offset.toInt(), 262144)
                if (n > budget) { send(7, key, rev); return }
                budget -= n
                grants.guarded(j) { send(5, key, rev, f[3], offset, content.copyOfRange(offset.toInt(), offset.toInt()+n)) }
            }
        }
        send(8, c.scope)
    }
    private suspend fun receive(j: LibraryJournal) {
        val c = j.codec
        var budget = LIB_LIMIT
        val ids = mutableSetOf<String>()
        while (true) {
            val offer = next()
            if (offer[0] == 8L) { expect(offer, listOf(8, c.scope)); return }
            val key = fields(offer[1], 2)
            val id = bytes(key[1]).hex()
            require(ids.add(id) && ids.size <= 32)
            val rev = bytes(offer[2])
            expect(offer.take(3), listOf(1, c.key(id), rev))
            grants.guarded(j) { send(2, key, rev) }
            val f = fields(next(), 4)
            val data = bytes(f[3], -1)
            expect(f.take(3), listOf(3, key, rev))
            expect(hash(data), rev)
            val state = c.decode(id, data)
            expect(offer, listOf(1, key, rev, data.size, state.clock))
            while (true) {
                val ref = c.refs(state).firstOrNull { runCatching { c.read(it) }.isFailure } ?: break
                val address = libRef(ref)
                val size = address[1] as Int
                val stage = File(c.folder, "partial")
                val binding = hash(pack(listOf(key, rev, address)))
                val prefix = if (stage.exists()) runCatching {
                    require(stage.length() <= LIB_LIMIT)
                    fields(unpack(stage.readBytes()), 3).also {
                        bytes(it[0]); bytes(it[1], -1); bytes(it[2])
                    }
                }.getOrNull() else null
                val previous = prefix?.let { bytes(it[1], -1) } ?: byteArrayOf()
                val saved = if (prefix != null && binding.contentEquals(bytes(prefix[0])) &&
                    hash(previous).contentEquals(bytes(prefix[2])) && previous.size < size) previous else byteArrayOf()
                grants.guarded(j) { send(4, key, rev, address, saved.size) }
                val chunk = next()
                if (chunk[0] == 7L) { expect(chunk, listOf(7, key, rev)); return }
                expect(fields(chunk, 6).take(5), listOf(5, key, rev, address, saved.size))
                val block = bytes(chunk[5], minOf(262144, size - saved.size))
                budget -= block.size
                require(budget >= 0)
                val content = saved + block
                grants.guarded(j) {
                    if (content.size < size) libSave(stage, pack(listOf(binding, content, hash(content))))
                    else {
                        if (stage.exists()) check(stage.delete())
                        require(libAddress(address[0] as Int, content) == ref)
                        c.put(address[0] as Int, content)
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            val row = try { grants.guarded(j) { j.receive(id, state) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { send(7, key, rev); continue }
            grants.guarded(j) { send(6, key, peer.remoteId, rev, hash(j.data(row)), row.state.clock, if (row.phase == 2) 1 else 0) }
        }
    }
}

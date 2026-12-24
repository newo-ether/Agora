package com.newoether.agora.sync

import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException

/** Only cache ACKs for this worker. A restart resends the same durable state. */
internal class PeerLifeDelivery {
    private val pages = PeerInventory()
    private val requests = PeerInventory()
    private val delivered = mutableMapOf<String, String>()
    private var refreshed = System.nanoTime()

    fun reopen(roots: Collection<String>) = requests.page(roots).map { it.binary() }.toList()

    @Synchronized
    fun pending(states: Map<String, String>): Pair<Sequence<String>, Boolean> {
        val now = System.nanoTime()
        if (now - refreshed >= 300_000_000_000L) {
            delivered.clear()
            refreshed = now
        }
        delivered.keys.retainAll(states.keys)
        val pending = states.filterNot { (key, value) -> confirmed(key, value) }.keys
        return pages.page(pending) to (pending.size <= PeerInventory.PAGE_SIZE)
    }

    @Synchronized
    fun confirmed(root: String, json: String) = delivered[root] == hash(json.encodeToByteArray()).hex()

    @Synchronized
    fun accept(root: String, digest: String) { delivered[root] = digest }

    @Synchronized
    fun invalidate(root: String) { delivered.remove(root) }
}

/** Exchange signed lifecycle metadata before either history stream. Deferred records get no ACK. */
internal class PeerLifeProtocol(
    private val profile: PhoneProfile,
    private val input: InputStream,
    private val output: OutputStream,
) {
    private val roster = profile.rosterId

    suspend fun send(
        delivery: PeerLifeDelivery,
        states: Map<String, String>,
        reopen: Collection<String>,
        allowed: suspend (String) -> Boolean = { true },
    ): Boolean {
        output.packet(listOf(11, delivery.reopen(reopen)))
        val (page, withinPage) = delivery.pending(states)
        var complete = withinPage
        val sent = mutableMapOf<String, Pair<String, String>>()
        var total = 0
        for (root in page) {
            if (!allowed(root)) {
                complete = false
                continue
            }
            val data = states.getValue(root).encodeToByteArray(throwOnInvalidSequence = true)
            if (data.size !in 1..1_000_000) {
                complete = false
                continue
            }
            if (total + data.size > 4_000_000) {
                complete = false
                break
            }
            total += data.size
            val digest = hash(data)
            val record = profile.record(8, roster, root.binary(), digest)
            sent[hash(pack(record)).hex()] = root to digest.hex()
            output.packet(listOf(12, record, data))
        }
        output.packet(listOf(12, null, null))
        val ack = fields(input.packet(), 2)
        expect(ack[0], 13)
        val receipt = fields(profile.read(fields(ack[1], 2)), 4)
        expect(receipt[0], 9)
        expect(receipt[1], roster)
        expect(receipt[2], profile.keys.id)
        for (id in fields(receipt[3])) {
            val (root, digest) = requireNotNull(sent.remove(bytes(id).hex()))
            delivery.accept(root, digest)
        }
        return complete && sent.isEmpty()
    }

    suspend fun receive(apply: suspend (String, String) -> Unit, reopen: (String) -> Unit) {
        val request = fields(input.packet(), 2)
        expect(request[0], 11)
        val seen = mutableSetOf<String>()
        for (id in fields(request[1])) {
            val root = bytes(id).hex()
            PeerInventory.accept(seen, root)
            reopen(root)
        }
        seen.clear()
        val accepted = mutableListOf<ByteArray>()
        var total = 0
        while (true) {
            val packet = fields(input.packet(), 3)
            expect(packet[0], 12)
            if (packet[1] == null) {
                require(packet[2] == null)
                break
            }
            val record = fields(packet[1], 2)
            val statement = fields(profile.read(record), 4)
            val root = bytes(statement[2])
            val data = bytes(packet[2], -1)
            total += data.size
            require(data.size in 1..1_000_000 && total <= 4_000_000)
            expect(statement, listOf(8, roster, root, hash(data)))
            PeerInventory.accept(seen, root.hex())
            val json = data.decodeToString(throwOnInvalidSequence = true)
            try {
                apply(root.hex(), json)
            } catch (e: Exception) {
                if (e is CancellationException || (e !is IllegalStateException && e !is IllegalArgumentException &&
                    e !is org.json.JSONException)) throw e
                continue
            }
            accepted.add(hash(pack(record)))
        }
        output.packet(listOf(13, profile.record(9, roster, profile.remoteId, accepted)))
    }
}

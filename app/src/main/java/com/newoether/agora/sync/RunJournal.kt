package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMember

// Rebuild the immutable generation frontier from committed native rows and their
// portable identities. No network cursor can make a missing dependency visible.
internal class RunJournal private constructor(private val root: String, private val title: String) {
    data class Need(val hash: String, val length: Long)
    val records = mutableMapOf<String, ByteArray>()
    val available = mutableSetOf<String>()
    private val order = mutableListOf<Need>()
    private var members = emptyList<SyncMember>()
    private val snapshots = sortedMapOf<String, String>()
    private val files = mutableListOf<SyncBlob>()

    private fun validate() {
        require(order.size in 1..4096 && order.all { it.length in 1L..TREE_LIMIT.toLong() })
        require(order.sumOf { it.length } <= TREE_LIMIT && order.distinctBy { it.hash }.size == order.size)
        require(files.size <= 1024 && files.all {
            it.size in -1L..134217728L && (it.size >= 0 || it.hash !in available)
        })
        require(files.sumOf { maxOf(0L, it.size) } <= 536870912L && files.distinctBy { it.hash }.size == files.size)
    }

    fun manifest() = pack(listOf(4, root.binary(), title,
        order.map { listOf(it.hash.binary(), it.length) },
        files.map { listOf(it.hash.binary(), it.size + 1, it.hash in available) },
        members.map { m -> listOf(m.id.binary(), m.parent?.binary(), m.title,
            m.runs.sorted().map { it.binary() }, m.plan.encodeToByteArray(throwOnInvalidSequence = true)) },
        snapshots.map { (id, value) -> listOf(id.binary(), value.encodeToByteArray(throwOnInvalidSequence = true)) },
    ), tree = true)

    fun missing() = order.filterNot { it.hash in records }

    fun receive(need: Need, data: ByteArray) {
        require(data.size.toLong() == need.length && hash(data).hex() == need.hash)
        val previous = records.putIfAbsent(need.hash, data)
        require(previous == null || previous.contentEquals(data))
    }

    fun materialize(): SyncChat {
        val runs = mutableListOf<Any?>()
        val messages = mutableListOf<Fields>()
        var previous = ""
        for (need in order) {
            val entry = fields(unpack(requireNotNull(records[need.hash]), true), 2)
            val id = bytes(fields(entry[0], 5)[0]).hex()
            require(id > previous)
            previous = id
            runs.add(entry[0])
            for (row in fields(entry[1])) {
                val message = fields(row, 10)
                require(id == bytes(message[2]).hex() && messages.size < 8192)
                messages.add(message)
            }
        }
        val key = root.binary()
        val body = pack(listOf(2, key, title, runs,
            messages.sortedBy { bytes(it[0]).hex() }, emptyList<Any>()), tree = true)
        return parseChat(body, key, true).copy(blobs = files.toList(), members = members, snapshots = snapshots.toMap())
    }

    companion object {
        fun capture(chat: SyncChat): RunJournal {
            require(chat.full)
            val journal = RunJournal(chat.root, chat.title)
            journal.members = chat.members.sortedBy { it.id }
            journal.snapshots.putAll(chat.snapshots)
            val graph = unpack(chat.copy(blobs = emptyList()).payload(), true)
            val messages = fields(graph[4]).map { fields(it, 10) }.groupBy { bytes(it[2]).hex() }
            var count = 0
            for (run in fields(graph[3])) {
                val rows = messages[bytes(fields(run, 5)[0]).hex()].orEmpty()
                count += rows.size
                val data = pack(listOf(run, rows), tree = true)
                val digest = hash(data).hex()
                require(journal.records.put(digest, data) == null)
                journal.order.add(Need(digest, data.size.toLong()))
            }
            require(count == chat.messages.size)
            for (file in chat.blobs.sortedBy { it.hash }) {
                if (file.path.isNotEmpty()) journal.available.add(file.hash)
                journal.files.add(file)
            }
            journal.validate()
            return journal
        }

        fun open(manifest: ByteArray, root: ByteArray, local: SyncChat?): RunJournal {
            val header = fields(unpack(manifest, true), 7)
            expect(header[0], 4)
            expect(header[1], root)
            val journal = RunJournal(root.hex(), header[2] as String)
            for (item in fields(header[3])) {
                val entry = fields(item, 2)
                journal.order.add(Need(bytes(entry[0]).hex(), entry[1] as Long))
            }
            for (item in fields(header[4])) {
                val entry = fields(item, 3)
                val digest = bytes(entry[0]).hex()
                if (entry[2] as Boolean) journal.available.add(digest)
                journal.files.add(SyncBlob(digest, (entry[1] as Long) - 1, ""))
            }
            require(fields(header[5]).size <= 256)
            journal.members = fields(header[5]).map { item ->
                val m = fields(item, 5)
                SyncMember(bytes(m[0]).hex(), m[1]?.let { bytes(it).hex() }, m[2] as String,
                    fields(m[3]).map { bytes(it).hex() }, bytes(m[4], -1).decodeToString(throwOnInvalidSequence = true))
            }
            for (item in fields(header[6])) {
                val s = fields(item, 2)
                require(journal.snapshots.put(bytes(s[0]).hex(),
                    bytes(s[1], -1).decodeToString(throwOnInvalidSequence = true)) == null)
            }
            journal.validate()
            if (local != null && local.full && local.root == journal.root) {
                val known = capture(local).records
                for (need in journal.order) {
                    val data = known[need.hash] ?: continue
                    if (data.size.toLong() == need.length) journal.records[need.hash] = data
                }
            }
            return journal
        }
    }
}

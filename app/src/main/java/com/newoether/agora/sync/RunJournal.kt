package com.newoether.agora.sync

import com.newoether.agora.model.sync.SyncBlob
import com.newoether.agora.model.sync.SyncChat
import com.newoether.agora.model.sync.SyncMember
import com.newoether.agora.model.sync.SyncRun
import com.newoether.agora.model.sync.SyncMessage
import com.newoether.agora.model.sync.HistoryNode
import com.newoether.agora.model.sync.HistoryReplica

internal const val JOURNAL_LIMIT = 164L * 1024 * 1024

// Rebuild the immutable generation frontier from committed native rows and their
// portable identities. No network cursor can make a missing dependency visible.
internal class RunJournal private constructor(private val root: String, private val title: String) {
    data class Need(val hash: String, val length: Long)
    private class Revision(val run: SyncRun, val rows: List<SyncMessage>) {
        // Include all wire fields, even changes to an old trace with identical IDs and timestamps.
        private fun encode(compact: Boolean): ByteArray {
            fun field(value: String): ByteArray {
                val data = value.encodeToByteArray(throwOnInvalidSequence = true)
                return if (compact) hash(data) else data
            }
            val header = listOf(run.id.binary(), run.parentId?.binary(), run.status, run.startedAt, run.endedAt)
            return pack(listOf(header, rows.map {
                listOf(it.id.binary(), it.parentId?.binary(), it.runId.binary(), it.sequence,
                    it.role, it.status, it.timestamp, field(it.text), it.model, it.detail?.let(::field))
            }), true)
        }
        val stamp by lazy { hash(encode(true)).hex() }
        fun data() = encode(false)
    }

    private val records = mutableMapOf<String, Revision>()
    private val index = mutableMapOf<String, Need>()
    val encodedCount get() = order.size - reused
    private var reused = 0
    private var receivedRows = 0
    fun confirm(checkpoint: RunCheckpoint, edit: ByteArray) {
        require(index.size == order.size)
        checkpoint.confirm(edit, index)
    }
    fun record(key: String) = records.getValue(key).data()
    fun contains(key: String) = key in records
    fun take(key: String) = requireNotNull(records.remove(key)).data()
    val available = mutableSetOf<String>()
    private val order = mutableListOf<Need>()
    private var members = emptyList<SyncMember>()
    private val snapshots = sortedMapOf<String, String>()
    private val files = mutableListOf<SyncBlob>()

    private fun validate() {
        require(order.size in 1..4096 && order.all { it.length in 1L..TREE_LIMIT.toLong() })
        require(order.sumOf { it.length } <= JOURNAL_LIMIT && order.distinctBy { it.hash }.size == order.size)
        require(files.size <= 1024 && files.all {
            it.size in -1L..134217728L && (it.size >= 0 || it.hash !in available)
        })
        require(files.sumOf { maxOf(0L, it.size) } <= 536870912L && files.distinctBy { it.hash }.size == files.size)
    }

    fun manifest() = pack(listOf(5, root.binary(), title,
        order.map { listOf(it.hash.binary(), it.length) },
        files.map { listOf(it.hash.binary(), it.size + 1, it.hash in available) },
        members.map { m -> listOf(m.id.binary(), m.parent?.binary(), m.title,
            m.runs.sorted().map { it.binary() }, m.plan.encodeToByteArray(throwOnInvalidSequence = true)) },
        snapshots.map { (id, value) -> listOf(id.binary(), value.encodeToByteArray(throwOnInvalidSequence = true)) },
    ), tree = true)

    var confirmedLocal = false
        private set

    // Bound checkpoint latency even when a page contains multi-MiB traces.
    fun pages(): List<List<Need>> {
        val pages = mutableListOf<MutableList<Need>>()
        var total = 0L
        for (need in missing()) {
            if (pages.isEmpty() || pages.last().size == PeerInventory.PAGE_SIZE ||
                total + need.length > 4 * 1024 * 1024) {
                pages.add(mutableListOf())
                total = 0
            }
            pages.last().add(need)
            total += need.length
        }
        return pages
    }

    fun missing() = order.filterNot { it.hash in records }

    fun receive(need: Need, data: ByteArray) {
        require(data.size.toLong() == need.length && hash(data).hex() == need.hash)
        require(need in order)
        if (need.hash in records) return
        val entry = fields(unpack(data, true), 2)
        val run = parseRun(entry[0])
        val raw = fields(entry[1])
        require(raw.isNotEmpty() && receivedRows + raw.size <= 8192)
        val rows = raw.map { parseMessage(it, true) }
        require(rows.all { it.runId == run.id } && rows.zipWithNext().all { (a, b) -> a.id < b.id })
        val revision = Revision(run, rows)
        require(revision.data().contentEquals(data))
        receivedRows += rows.size
        records[need.hash] = revision
        index[revision.stamp] = need
    }

    fun materialize(): SyncChat {
        val runs = mutableListOf<SyncRun>()
        val messages = mutableListOf<SyncMessage>()
        val nodes = mutableListOf<HistoryNode>()
        for (need in order) {
            val revision = requireNotNull(records[need.hash])
            require((runs.lastOrNull()?.id ?: "") < revision.run.id)
            require(messages.size + revision.rows.size <= 8192)
            runs.add(revision.run)
            messages.addAll(revision.rows)
            revision.rows.mapTo(nodes) { HistoryNode(it.id, it.parentId, need.hash) }
        }
        require(messages.isNotEmpty())
        val graph = HistoryReplica(root, nodes)
        require(graph.project().visible.size == messages.size)
        return SyncChat(root, title, runs, messages.sortedBy { it.id }, true, files.toList(),
            members = members, snapshots = snapshots.toMap())
    }

    companion object {
        fun capture(
            chat: SyncChat, checkpoint: RunCheckpoint? = null,
            known: Map<String, Need> = checkpoint?.load().orEmpty(), offer: SyncOffer? = null,
        ): RunJournal {
            require(chat.full && chat.runs.size in 1..4096 && chat.messages.size <= 8192)
            val journal = RunJournal(chat.root, chat.title)
            journal.members = chat.members.sortedBy { it.id }
            journal.snapshots.putAll(chat.snapshots)
            val messages = chat.messages.sortedBy { it.id }.groupBy { it.runId }.toMutableMap()
            for (run in chat.runs.sortedBy { it.id }) {
                val token = offer?.tokens?.get(run.id)
                if (offer != null && run.id in offer.omitted) {
                    val need = requireNotNull(known[token])
                    journal.index[requireNotNull(token)] = need
                    journal.order.add(need)
                    journal.reused++
                    continue
                }
                val revision = Revision(run, requireNotNull(messages.remove(run.id)))
                require(revision.rows.sumOf {
                    it.text.length.toLong() + it.detail.orEmpty().length + it.model.orEmpty().length
                } <= TREE_LIMIT)
                val stamp = token ?: revision.stamp
                val need = known[stamp]?.also { journal.reused++ } ?: revision.data().let {
                    Need(hash(it).hex(), it.size.toLong())
                }
                require(journal.records.put(need.hash, revision) == null)
                journal.order.add(need)
                journal.index[stamp] = need
            }
            require(messages.isEmpty())
            for (file in chat.blobs.sortedBy { it.hash }) {
                if (file.path.isNotEmpty()) journal.available.add(file.hash)
                journal.files.add(file)
            }
            journal.validate()
            return journal
        }

        fun open(
            manifest: ByteArray, root: ByteArray, local: SyncChat?,
            checkpoint: RunCheckpoint? = null, edit: ByteArray? = null,
        ): RunJournal {
            val header = fields(unpack(manifest, true), 7)
            expect(header[0], 5)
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
                val known = capture(local, checkpoint)
                // An old receipt alone cannot hide a local edit, evicted file or restored database.
                journal.confirmedLocal = edit != null && checkpoint?.matches(edit) == true &&
                    local.blobs.all { it.path.isNotEmpty() } && known.manifest().contentEquals(manifest)
                for (need in journal.order) {
                    val revision = known.records[need.hash] ?: continue
                    require(known.index[revision.stamp] == need)
                    journal.receivedRows += revision.rows.size
                    journal.records[need.hash] = revision
                    journal.index[revision.stamp] = need
                }
            }
            return journal
        }
    }
}

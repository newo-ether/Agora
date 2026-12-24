package com.newoether.agora.sync

import com.newoether.agora.model.sync.LibraryReplica
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException

internal data class LibraryRow(
    val id: String, val key: String, val state: LibraryReplica,
    val base: String, val ack: String = "", val phase: Int = 0,
)

/** One epoch. Phase 1 is a durable CAS intent, 2 is isolated, 3 needs deletion consent. */
internal class LibraryJournal(
    val codec: LibraryCodec, val actor: Int, private val owner: LibraryOwner,
    pairDirectory: File? = null,
) {
    private val kind = codec.kind
    private val rows = sortedMapOf<String, LibraryRow>()
    private val revisions = mutableMapOf<String, String>()
    private val hints = mutableMapOf<String, String>()
    private var lastCheck = 0L
    private val cursor = File(codec.folder, "cursor")
    private val directory = File(codec.folder, "rows")
    init {
        directory.listFiles()?.filter { it.extension == "row" }?.forEach {
            val id = it.nameWithoutExtension
            val f = fields(unpack(it.readBytes()), 5)
            rows[id] = LibraryRow(id, f[1] as String, codec.decode(id, bytes(f[0], -1)), f[2] as String,
                f[3] as String, (f[4] as Long).toInt())
        }
    }
    private val bindings = pairDirectory?.let { LibraryBindings.open(it, codec, rows.values) }
    init { isolate() }
    private fun isolate() {
        val blocked = mutableSetOf<String>()
        for (row in rows.values.filter { it.phase == 2 }) {
            blocked += row.key
            if (kind in 2..3) for (ref in row.state.values(0) + row.base)
                value(ref)?.get(3)?.decodeToString()?.let { blocked += it }
        }
        owner.isolate(kind, blocked)
    }
    fun data(row: LibraryRow) = codec.state(row.id, row.state)
    fun revision(row: LibraryRow) = if (rows[row.id] === row)
        revisions.getOrPut(row.id) { hash(data(row)).hex() } else hash(data(row)).hex()
    private fun save(row: LibraryRow): LibraryRow {
        // Publish the identity before an offer or a native write can escape this journal.
        bindings?.bind(row.id, row.key)
        libSave(File(directory, row.id + ".row"), pack(listOf(data(row), row.key, row.base, row.ack, row.phase)))
        val before = rows.put(row.id, row)
        revisions.remove(row.id)
        if (before?.phase == 2 || row.phase == 2) isolate()
        if (before?.base != row.base || before.phase != row.phase) hints.remove(row.key)
        return row
    }
    fun value(ref: String) = if (ref == codec.deleted) null else codec.recovery(ref)?.mapValues { codec.read(it.value) }
    private fun capture(item: LibraryItem) = item.content().mapValues { (k, v) -> codec.put(if (k == 2) 2 else 1, v) }
    private suspend fun finish(row: LibraryRow): LibraryRow {
        if (codec.conflict(row.state)) return save(row.copy(phase = 2))
        val target = codec.life(codec.project(row.state))
        val current = owner.items(kind).singleOrNull { it.key == row.key }?.let { codec.life(capture(it)) } ?: codec.deleted
        if (current != target) {
            if (current != row.base) return save(row.copy(base = current, phase = 2))
            try { owner.publish(kind, row.key, value(current), value(target)) }
            catch (_: LibraryNameCollision) { return save(row.copy(phase = 2)) }
        }
        return save(row.copy(base = target, phase = 0))
    }
    suspend fun scan() {
        failed = false
        for (row in rows.values.filter { it.phase == 1 }) attempt { finish(row) }
        val now = System.nanoTime()
        if (lastCheck == 0L || now - lastCheck > 60_000_000_000L) { hints.clear(); lastCheck = now }
        val items = owner.items(kind).associateBy { it.key }
        val index = rows.values.filter { it.base != codec.deleted || it.phase != 0 || kind == 4 }.associateBy { it.key }
        for ((key, item) in items) attempt {
            val old = index[key]
            if (old != null && old.phase !in listOf(0, 3)) {
                if (old.phase == 2) {
                    val current = codec.life(capture(item))
                    if (current != old.base) save(old.copy(base = current))
                }
                return@attempt
            }
            if (item.stamp.isNotEmpty() && hints[key] == item.stamp) return@attempt
            val rec = capture(item)
            val life = codec.life(rec)
            if (life != old?.base) {
                val id = old?.id ?: bindings?.id(key) ?: if (kind == 4) activeId else nonce().hex()
                check(old != null || id !in rows)
                if (kind == 4 && old != null && rec[5] == libAddress(1, byteArrayOf())) {
                    if (old.phase != 3) save(old.copy(phase = 3))
                    return@attempt
                }
                val state = (old?.state ?: LibraryReplica()).write(actor, rec, life)
                codec.validate(codec.decode(id, codec.state(id, state)))
                save(LibraryRow(id, key, state, life))
            } else if (old.phase == 3) save(old.copy(phase = 0))
            hints[key] = item.stamp
        }
        for ((key, row) in index) if (key !in items && row.base != codec.deleted) {
            if (row.phase == 0) save(row.copy(phase = 3))
            if (row.phase == 2) save(row.copy(base = codec.deleted))
        }
    }
    var failed = false
    private inline fun attempt(block: () -> Unit) {
        try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    fun reviews() = rows.values.filter { it.phase >= 2 }
    // A receipt can outlive a private blob. Check a bounded rotating sample,
    // keeping the full-body checksum off the normal idle polling path.
    private var auditAfter = ""
    private var nextDigest = ""
    private var auditTime = 0L
    private val repair = mutableSetOf<String>()
    fun repairRequests(now: Long = System.nanoTime()): List<ByteArray> {
        if (rows.isEmpty()) return emptyList()
        val candidates = (rows.keys.filter { it > auditAfter } + rows.keys.filter { it <= auditAfter }).take(16)
        val verify = auditTime == 0L || now - auditTime >= 60_000_000_000L
        if (verify) nextDigest = rows.keys.firstOrNull { it > nextDigest } ?: rows.keys.first()
        for (id in (candidates + listOfNotNull(nextDigest.takeIf { verify })).distinct()) {
            val row = rows.getValue(id)
            val healthy = runCatching {
                for (ref in codec.refs(row.state)) {
                    val file = codec.file(ref)
                    check(file.isFile && file.length() == (libRef(ref)[1] as Int).toLong())
                    if (verify && id == nextDigest || id in repair) codec.read(ref)
                }
            }.isSuccess
            if (healthy) repair.remove(id) else repair.add(id)
        }
        if (verify) auditTime = now
        auditAfter = candidates.last()
        return repair.take(16).map { it.binary() }
    }
    fun reoffer(requested: Fields) {
        require(requested.size <= 16)
        for (entry in requested) {
            val row = rows[bytes(entry).hex()] ?: continue
            if (row.ack.isNotEmpty()) save(row.copy(ack = ""))
        }
    }
    fun page(): List<LibraryRow> {
        val last = if (cursor.exists()) cursor.readText() else ""
        val dirty = rows.values.filter { it.id !in repair && it.phase != 1 && it.phase != 3 && it.ack != revision(it) }
        return (dirty.filter { it.id > last } + dirty.filter { it.id <= last }).take(32)
    }
    fun advance(id: String) = libSave(cursor, id.toByteArray())
    fun ack(id: String, offered: String) {
        rows[id]?.takeIf { it.ack != offered && revision(it) == offered }?.let { save(it.copy(ack = offered)) }
    }
    suspend fun receive(id: String, remote: LibraryReplica): LibraryRow {
        codec.validate(remote)
        val old = rows[id]
        require(old?.phase != 1 && old?.phase != 3)
        val local = old?.state ?: LibraryReplica()
        require(remote.clock[actor] <= local.clock[actor])
        val merged = local.join(remote)
        codec.validate(merged)
        val received = hash(codec.state(id, remote)).hex()
        val retained = if (old == null) bindings?.key(id) else null
        // A failed or racing scan must not publish over an unexamined native copy.
        if (retained != null) check(owner.items(kind).none { it.key == retained })
        val key = old?.key ?: retained ?: when (kind) { 1 -> UUID.randomUUID().toString(); 4 -> "active"; else -> nonce().hex() }
        if (merged == local && old != null) {
            if (revision(old) == received) ack(id, received)
            return rows.getValue(id)
        }
        // Local IDs are independent, even if an existing template has the same spelling.
        val collision = kind == 1 && (old == null || old.phase == 2 && old.base == codec.deleted) &&
            merged.values(1).any { title ->
                owner.items(1).any { it.key != key && it.content().getValue(1).contentEquals(codec.read(title)) }
            }
        val incoming = save(LibraryRow(id, key, merged, old?.base ?: codec.deleted, received, if (collision) 2 else 1))
        return if (collision) incoming else finish(incoming)
    }
    fun choices(row: LibraryRow) = (row.state.values(0) + when {
        kind != 4 -> listOf(row.base, codec.deleted)
        row.phase == 2 && row.base != codec.deleted -> listOf(row.base)
        row.phase == 3 -> listOf(emptyLife())
        else -> emptyList()
    }).distinct()
    private fun emptyLife() = codec.life(mapOf(5 to codec.put(1, byteArrayOf())))
    suspend fun resolve(row: LibraryRow, choice: String, name: String = "") {
        check(rows[row.id] == row && row.phase >= 2)
        val current = owner.items(kind).singleOrNull { it.key == row.key }?.let { codec.life(capture(it)) } ?: codec.deleted
        check(current == row.base || row.phase == 3 && (current == codec.deleted || kind == 4 && current == emptyLife()))
        check(choice in choices(row))
        if (choice == codec.deleted) codec.life(null)
        var selected = codec.recovery(choice)
        if (name.isNotEmpty() && selected != null) {
            require(kind in 1..3)
            val field = if (kind == 1) 1 else 3
            val label = if (kind == 1) name.also { require(it.isNotBlank() && it.toByteArray().size <= 4096) } else libraryName(name)
            selected = selected + (field to codec.put(1, label.toByteArray()))
        }
        val state = row.state.write(actor, selected, codec.life(selected), true)
        finish(save(row.copy(state = state, base = current, phase = 1)))
    }
}

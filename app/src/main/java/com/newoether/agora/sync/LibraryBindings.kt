package com.newoether.agora.sync

import java.io.File

/**
 * Identity outlives consent, but only within a pairing and category. Native keys are prompt
 * UUIDs or opaque file handles moved by the file owners. Neither names nor bodies are keys.
 * No retired clock, receipt, deletion or content participates in a new enrollment.
 */
internal class LibraryBindings private constructor(private val directory: File) {
    private val byKey = mutableMapOf<String, String>()
    private val byId = mutableMapOf<String, String>()

    fun id(key: String) = byKey[key]
    fun key(id: String) = byId[id]

    private fun index(id: String, key: String) {
        require(id != activeId && key.isNotEmpty())
        check(byKey.put(key, id) == null && byId.put(id, key) == null)
    }

    fun bind(id: String, key: String) {
        if (byKey[key] == id) return
        check(id != activeId && key.isNotEmpty() && id !in byId && key !in byKey)
        libSave(File(directory, "$id.link"), pack(listOf(id.binary(), key)))
        index(id, key)
    }

    companion object {
        private fun marker(pair: File, kind: Int) = File(pair, "bindings/$kind.current")

        // Import and Forget break the chain, even if a replacement reuses a native key.
        fun reset(pair: File, kind: Int) {
            if (kind != 4) libSave(marker(pair, kind), nonce())
        }

        fun open(pair: File, codec: LibraryCodec, current: Collection<LibraryRow>): LibraryBindings? {
            if (codec.kind == 4) return null
            val marker = marker(pair, codec.kind)
            val existing = marker.exists()
            val generation = if (existing) bytes(marker.readBytes()) else nonce()
            val directory = File(marker.parentFile, "${codec.kind}/${generation.hex()}")
            val result = LibraryBindings(directory)
            if (existing) {
                if (directory.exists()) for (link in checkNotNull(directory.listFiles())) {
                    if (link.extension != "link") continue
                    val entry = fields(unpack(link.readBytes()), 2)
                    val id = bytes(entry[0]).hex()
                    check(id == link.nameWithoutExtension)
                    result.index(id, entry[1] as String)
                }
            } else if (current.isEmpty()) {
                recover(pair, codec, result)
            }
            for (row in current) {
                if (row.base != codec.deleted || row.phase != 0) result.bind(row.id, row.key)
            }
            // Publish only after every link is durable.
            if (!existing) libSave(marker, generation)
            return result
        }

        // Older builds may have been stopped before the upgrade. Accept only unambiguous,
        // scoped bindings from their private journals. Never pick an epoch by file time.
        private fun recover(pair: File, codec: LibraryCodec, result: LibraryBindings) {
            val keys = mutableMapOf<String, MutableSet<String>>()
            val ids = mutableMapOf<String, MutableSet<String>>()
            for (epoch in checkNotNull(pair.listFiles())) {
                if (!epoch.isDirectory || epoch.name.length != 64) continue
                val rows = File(epoch, "rows")
                if (!rows.isDirectory) continue
                for (file in checkNotNull(rows.listFiles())) {
                    if (file.extension != "row") continue
                    val entry = fields(unpack(file.readBytes()), 5)
                    val state = fields(unpack(bytes(entry[0], -1)), 3)
                    val objectKey = fields(state[0], 2)
                    val scope = fields(objectKey[0], 5)
                    if (scope[2] != codec.kind.toLong()) break
                    expect(scope.take(3), codec.scope.take(3))
                    check(hash(pack(scope)).hex() == epoch.name)
                    val id = bytes(objectKey[1]).hex()
                    check(id == file.nameWithoutExtension)
                    if (entry[2] == codec.deleted) continue
                    val key = entry[1] as String
                    keys.getOrPut(key) { mutableSetOf() }.add(id)
                    ids.getOrPut(id) { mutableSetOf() }.add(key)
                }
            }
            for ((key, objects) in keys) {
                val id = objects.singleOrNull() ?: continue
                if (ids.getValue(id).size == 1) result.bind(id, key)
            }
        }
    }
}

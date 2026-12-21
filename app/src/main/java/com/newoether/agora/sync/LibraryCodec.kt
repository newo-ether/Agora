package com.newoether.agora.sync

import com.newoether.agora.model.sync.LibraryDot
import com.newoether.agora.model.sync.LibraryReplica
import java.io.File
import java.util.Locale

internal typealias LibRecord = Map<Int, String>
internal const val LIB_LIMIT = 1048576
internal val activeId = "0".repeat(64)
internal fun libTags(kind: Int) = when (kind) {
    1 -> listOf(1, 2)
    2, 3 -> listOf(3, 4, 5)
    4 -> listOf(5)
    else -> error("Library category")
}

internal fun libAddress(type: Int, data: ByteArray): String {
    require(data.size <= LIB_LIMIT)
    return "$type:${data.size}:${hash(data).hex()}"
}
internal fun libRef(s: String): Fields {
    val parts = s.split(':')
    return listOf(parts[0].toInt(), parts[1].toInt(), parts[2].binary())
}
internal fun libReadRef(input: Any?, tag: Int): String {
    val f = fields(input, 3)
    val type = when (tag) { 0 -> 0; 2 -> 2; else -> 1 }
    expect(f[0], type)
    val limit = when (tag) { 0, 1 -> 4096; 3 -> 240; 4 -> 16384; else -> LIB_LIMIT }
    require(f[1] as Long in 0L..limit.toLong())
    return "$type:${f[1]}:${bytes(f[2]).hex()}"
}
internal fun libraryName(name: String): String {
    val stem = name.removeSuffix(".md")
    val reserved = stem.substringBefore('.').trimEnd().uppercase(Locale.ROOT)
    require(name.endsWith(".md") && stem.isNotBlank() && stem.trim() == stem && !stem.endsWith('.') &&
        name.none { it.isISOControl() || it in "<>:\"/\\|?*" } && name.encodeToByteArray().size <= 240 &&
        !Regex("CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³]").matches(reserved))
    return name
}

internal fun libTemplate(data: ByteArray): List<List<Pair<Int, String>>> {
    val roles = fields(unpack(data, true, LIB_LIMIT), 3)
    require(roles.sumOf { fields(it).size } <= 4096)
    return roles.mapIndexed { i, role ->
        fields(role).map { v ->
            val f = fields(v, 2)
            require(f[0] == 0L || f[0] == 1L)
            (f[0] as Long).toInt() to (f[1] as String)
        }.also { if (i > 0) require(it.count { x -> x == (1 to "prompt") } == 1) }
    }
}

internal class LibraryCodec(val folder: File, val scope: Fields, val kind: Int) {
    val tags = libTags(kind)
    val deleted = libAddress(0, pack(listOf(0)))
    fun key(id: String) = listOf(scope, id.binary())
    fun state(id: String, replica: LibraryReplica): ByteArray = pack(listOf(key(id), replica.clock,
        replica.fields.toSortedMap().map { (k, values) ->
            listOf(k, values.map { listOf(it.actor, it.counter, libRef(it.ref)) })
        }))
    fun decode(id: String, data: ByteArray): LibraryReplica {
        require(data.size <= 65536 && ((kind == 4) == (id == activeId)))
        val row = fields(unpack(data), 3)
        expect(row[0], key(id))
        val map = (listOf(0) + tags).zip(fields(row[2], tags.size + 1)).associate { (tag, value) ->
            val register = fields(value, 2)
            expect(register[0], tag)
            tag to fields(register[1]).map { x ->
                val entry = fields(x, 3)
                require(entry[0] == 0L || entry[0] == 1L)
                LibraryDot((entry[0] as Long).toInt(), entry[1] as Long, libReadRef(entry[2], tag))
            }
        }
        return LibraryReplica(fields(row[1], 2).map { it as Long }, map).also { check(it.fields.isNotEmpty()) }
    }
    fun file(ref: String) = File(folder, "blobs/" + ref.substringAfterLast(':').binary().hex())
    fun read(ref: String): ByteArray {
        val f = file(ref)
        require(f.length() <= LIB_LIMIT)
        return f.readBytes().also { require(libAddress(ref.first().digitToInt(), it) == ref) }
    }
    fun put(type: Int, data: ByteArray): String {
        val ref = libAddress(type, data)
        if (runCatching { read(ref) }.isFailure) libSave(file(ref), data)
        return ref
    }
    fun life(record: LibRecord?): String = put(0, pack(if (record == null) listOf(0)
        else listOf(1, tags.map { listOf(it, libRef(record.getValue(it))) })))
    fun recovery(ref: String): LibRecord? {
        val row = unpack(read(ref))
        if (ref == deleted) return null
        require(row.size == 2 && row[0] == 1L)
        return tags.zip(fields(row[1], tags.size)).associate { (tag, item) ->
            val x = fields(item, 2)
            expect(x[0], tag)
            tag to libReadRef(x[1], tag)
        }
    }
    fun refs(replica: LibraryReplica): Set<String> = buildSet {
        for (entries in replica.fields.values) entries.forEach { add(it.ref) }
        for (ref in replica.values(0)) if (runCatching { read(ref) }.isSuccess) recovery(ref)?.values?.let { addAll(it) }
    }
    fun validate(replica: LibraryReplica) {
        val lives = replica.fields.getValue(0)
        for (dot in lives) {
            val rec = recovery(dot.ref)
            require(rec != null || kind != 4)
            for (tag in tags) {
                val entry = replica.fields.getValue(tag).singleOrNull { it.actor == dot.actor && it.counter == dot.counter }
                if (entry != null) require(rec?.get(tag) == entry.ref)
                rec?.get(tag)?.let { validateField(tag, it) }
            }
        }
        for (tag in tags) {
            val values = replica.values(tag)
            if (lives.none { it.ref == deleted }) require(values.isNotEmpty())
            if (lives.all { it.ref == deleted }) require(values.isEmpty())
            values.forEach { validateField(tag, it) }
        }
    }
    private fun validateField(tag: Int, ref: String) {
        val data = read(ref)
        if (tag == 2) libTemplate(data)
        else {
            val s = data.decodeToString(throwOnInvalidSequence = true)
            if (tag == 3) libraryName(s)
        }
    }
    fun conflict(r: LibraryReplica) = r.values(0).let { deleted in it && it.size > 1 } ||
        tags.any { r.values(it).size > 1 }
    fun project(r: LibraryReplica): LibRecord? {
        require(!conflict(r))
        return if (deleted in r.values(0)) null else tags.associateWith { r.values(it).single() }
    }
}

internal fun libSave(file: File, data: ByteArray) {
    file.parentFile!!.mkdirs()
    val tmp = File.createTempFile("lib", ".tmp", file.parentFile)
    try {
        tmp.outputStream().use { it.write(data); it.fd.sync() }
        java.nio.file.Files.move(tmp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    } finally { tmp.delete() }
}

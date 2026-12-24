package com.newoether.agora.sync

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

internal typealias Fields = List<Any?>

internal fun bytes(value: Any?, size: Int = 32): ByteArray =
    (value as ByteArray).also { require(size < 0 || it.size == size) }
internal fun fields(value: Any?, count: Int = -1): Fields =
    (value as List<*>).also { require(count < 0 || it.size == count) }
internal fun hash(value: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(value)
internal fun ByteArray.hex() = buildString(size * 2) {
    for (byte in this@hex) {
        append("0123456789abcdef"[(byte.toInt() ushr 4) and 15])
        append("0123456789abcdef"[byte.toInt() and 15])
    }
}
internal fun String.binary(): ByteArray {
    require(length == 64 && all { it in 'a'..'f' || it in '0'..'9' })
    return ByteArray(32) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
internal fun domain(name: String, vararg values: Any?) = pack(listOf("agora/1/$name", *values))
internal fun expect(actual: Any?, expected: Any?) = require(MessageDigest.isEqual(pack(actual), pack(expected)))
private const val LIMIT = 1_048_576

// Only the bounded deterministic CBOR types permitted by the sync contract.
internal const val TREE_LIMIT = 16 * 1024 * 1024

internal fun pack(value: Any?, tree: Boolean = false, textLimit: Int = 4096): ByteArray {
    val limit = if (tree) TREE_LIMIT else LIMIT
    val output = ByteArrayOutputStream()
    var budget = if (tree) 128000 else 8192
    fun head(type: Int, n: Long) {
        require(n >= 0)
        val code = when {
            n < 24 -> n.toInt()
            n <= 255 -> 24
            n <= 65535 -> 25
            n <= 4294967295L -> 26
            else -> 27
        }
        output.write((type shl 5) or code)
        if (code >= 24) {
            for (i in (1 shl (code - 24)) - 1 downTo 0) output.write((n ushr (8 * i)).toInt())
        }
    }
    fun put(item: Any?, depth: Int) {
        require(depth <= 16 && --budget >= 0)
        when (item) {
            null -> output.write(246)
            is Boolean -> output.write(if (item) 245 else 244)
            is Long -> head(0, item)
            is Int -> head(0, item.toLong())
            is ByteArray -> {
                require(item.size <= limit)
                head(2, item.size.toLong())
                output.write(item)
            }
            is String -> {
                require(item.length <= textLimit)
                val data = item.encodeToByteArray(throwOnInvalidSequence = true)
                require(data.size <= textLimit)
                head(3, data.size.toLong())
                output.write(data)
            }
            is List<*> -> {
                require(item.size <= (if (tree) 8192 else 1024))
                head(4, item.size.toLong())
                item.forEach { put(it, depth + 1) }
            }
            else -> error("Unsupported sync field")
        }
        require(output.size() <= limit)
    }
    put(value, 0)
    return output.toByteArray()
}

internal fun unpack(data: ByteArray, tree: Boolean = false, textLimit: Int = 4096): Fields {
    require(data.size in 1..(if (tree) TREE_LIMIT else LIMIT))
    var cursor = 0
    var budget = if (tree) 128000 else 8192
    fun next(): Int {
        require(cursor < data.size)
        return data[cursor++].toInt() and 255
    }
    fun read(depth: Int): Any? {
        require(depth <= 16 && --budget >= 0)
        val first = next()
        if (first == 246) return null
        if (first in 244..245) return first == 245
        val type = first ushr 5
        val code = first and 31
        require((type == 0 || type in 2..4) && code <= 27)
        var n = code.toLong()
        if (code >= 24) {
            n = 0
            repeat(1 shl (code - 24)) { n = (n shl 8) or next().toLong() }
            require(n >= when (code) { 24 -> 24L; 25 -> 256L; 26 -> 65536L; else -> 4294967296L })
        }
        if (type == 0) return n
        require(n <= data.size - cursor)
        val count = n.toInt()
        if (type == 4) {
            require(count <= (if (tree) 8192 else 1024))
            return List(count) { read(depth + 1) }
        }
        cursor += count
        if (type == 2) return data.copyOfRange(cursor - count, cursor)
        require(count <= textLimit)
        return data.decodeToString(cursor - count, cursor, throwOnInvalidSequence = true)
    }
    val result = fields(read(0))
    require(cursor == data.size)
    return result
}

internal fun OutputStream.packet(fields: Fields) {
    val data = pack(fields)
    DataOutputStream(this).apply {
        writeInt(data.size)
        write(data)
        flush()
    }
}

internal fun InputStream.packet(): Fields {
    val input = DataInputStream(this)
    val size = input.readInt()
    require(size in 1..LIMIT)
    return unpack(ByteArray(size).also(input::readFully))
}

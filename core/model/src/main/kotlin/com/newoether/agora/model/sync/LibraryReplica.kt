package com.newoether.agora.model.sync

/** Object-local observed-remove map. A value is a typed content address, never a path. */
data class LibraryDot(val actor: Int, val counter: Long, val ref: String)

data class LibraryReplica(
    val clock: List<Long> = listOf(0, 0),
    val fields: Map<Int, List<LibraryDot>> = emptyMap(),
) {
    init {
        require(clock.size == 2 && clock.all { it >= 0 })
        require(fields.keys.all { it in 0..5 })
        require(fields.isEmpty() == clock.all { it == 0L })
        if (fields.isNotEmpty()) require(fields.getValue(0).isNotEmpty())
        for ((tag, entries) in fields) {
            require(entries.map { it.actor } == entries.map { it.actor }.distinct().sorted())
            for (dot in entries) {
                require(dot.actor in 0..1 && dot.counter in 1..clock[dot.actor])
                if (tag == 0) require(dot.counter == clock[dot.actor])
            }
        }
    }

    fun values(tag: Int) = fields[tag].orEmpty().map { it.ref }.distinct()
    fun write(actor: Int, record: Map<Int, String>?, life: String, resolve: Boolean = false): LibraryReplica {
        require(clock[actor] < Long.MAX_VALUE)
        val next = clock[actor] + 1
        fun dot(ref: String) = listOf(LibraryDot(actor, next, ref))
        val map = mutableMapOf(0 to dot(life))
        for (tag in (fields.keys + record.orEmpty().keys) - 0) {
            val ref = record?.get(tag)
            map[tag] = when {
                ref == null -> emptyList()
                !resolve && values(tag) == listOf(ref) -> fields.getValue(tag)
                else -> dot(ref)
            }
        }
        return LibraryReplica(clock.toMutableList().apply { set(actor, next) }, map)
    }

    fun join(other: LibraryReplica): LibraryReplica {
        if (clock == other.clock) require(fields == other.fields)
        val merged = (fields.keys + other.fields.keys).associateWith { tag ->
            val x = fields[tag].orEmpty()
            val y = other.fields[tag].orEmpty()
            for (d in x) require(y.none { it.actor == d.actor && it.counter == d.counter && it != d })
            (x.filter { it in y || it.counter > other.clock[it.actor] } +
                y.filter { it.counter > clock[it.actor] }).sortedBy { it.actor }
        }
        return LibraryReplica(clock.indices.map { maxOf(clock[it], other.clock[it]) }, merged)
    }
}

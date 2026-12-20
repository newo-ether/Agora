package com.newoether.agora.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val DAY_MS = 86_400_000L
private const val CLOCK_LIMIT = 9_000_000_000_000_000L

private fun String.checkTitle() {
    require(encodeToByteArray(throwOnInvalidSequence = true).size <= 4096)
}

// The visible value and the join clock are projections, never a new write.
// A legacy value without candidates represents a single compacted event.
// Equal-clock legacy conflicts keep their two ordered values until a new edit.
private const val MAX_CANDIDATES = 16

private fun checkVersion(d: Long, a: Long) {
    require(d in 0..CLOCK_LIMIT && a in 0..CLOCK_LIMIT)
}

@Serializable
internal data class TitleCandidate(
    val d: Long,
    val a: Long,
    val manual: Boolean,
    val value: String,
    val other: String? = null,
) {
    fun valid() {
        checkVersion(d, a)
        value.checkTitle()
        other?.let {
            require(manual && value < it)
            it.checkTitle()
        }
    }
}

@Serializable
internal data class PeerTitle(
    val d: Long,
    val a: Long,
    val manual: Boolean,
    val value: String,
    val other: String? = null,
    val candidates: List<TitleCandidate>? = null,
) {
    private fun summary() = TitleCandidate(d, a, manual, value, other)
    private fun events() = candidates ?: listOf(summary())
    fun merge(right: PeerTitle) = project(events() + right.events())

    fun valid() {
        summary().valid()
        if (candidates == null) return
        require(candidates.size in 2..MAX_CANDIDATES)
        candidates.forEach(TitleCandidate::valid)
        require(project(candidates) == this)
    }

    private fun select(group: List<TitleCandidate>): TitleCandidate {
        val manual = group.any { it.manual }
        val options = group.filter { it.manual == manual }.flatMap { listOfNotNull(it.value, it.other) }
        val first = options.min()
        return TitleCandidate(
            group.maxOf { it.d }, group.maxOf { it.a }, manual, first,
            options.max().takeIf { manual && it != first },
        )
    }

    private fun project(input: List<TitleCandidate>): PeerTitle {
        val unique = input.groupBy { it.d to it.a }.values.map(::select)
        // Manual priority is part of dominance, so even a later suggestion cannot
        // erase a manual rename. Its clock still participates in the next edit.
        val live = unique.filter { old ->
            unique.none { it !== old && it.d >= old.d && it.a >= old.a && (it.manual || !old.manual) }
        }.sortedWith(compareBy({ it.d }, { it.a }))
        val current = select(live)
        return PeerTitle(current.d, current.a, current.manual, current.value, current.other, live.takeIf { it.size > 1 })
    }
}

@Serializable
internal data class PinCandidate(val d: Long, val a: Long, val value: Boolean)

@Serializable
internal data class PeerPin(
    val d: Long,
    val a: Long,
    val value: Boolean,
    val candidates: List<PinCandidate>? = null,
) {
    private fun events() = candidates ?: listOf(PinCandidate(d, a, value))
    fun merge(right: PeerPin) = project(events() + right.events())

    fun valid() {
        checkVersion(d, a)
        if (candidates == null) return
        require(candidates.size in 2..MAX_CANDIDATES)
        candidates.forEach { checkVersion(it.d, it.a) }
        require(project(candidates) == this)
    }

    private fun project(input: List<PinCandidate>): PeerPin {
        val unique = input.groupBy { it.d to it.a }.values.map { same ->
            same.first().copy(value = same.all { it.value })
        }
        val live = unique.filter { old ->
            unique.none { it !== old && it.d >= old.d && it.a >= old.a }
        }.sortedBy { it.d }
        return PeerPin(live.maxOf { it.d }, live.maxOf { it.a }, live.all { it.value }, live.takeIf { it.size > 1 })
    }
}

@Serializable
internal data class PeerMetadata(
    val root: String,
    val title: PeerTitle?,
    val pin: PeerPin?,
    val deleted: Long,
    val purged: Boolean,
    val seen: List<String>,
    val removed: List<String>,
) {
    fun merge(right: PeerMetadata): PeerMetadata {
        require(root == right.root)
        if (deleted > 0 && right.deleted > 0) return copy(
            deleted = minOf(deleted, right.deleted),
            purged = purged || right.purged,
            seen = seen.intersect(right.seen.toSet()).sorted(),
        )
        if (deleted > 0) return this
        if (right.deleted > 0) return right
        return copy(
            title = title!!.merge(right.title!!),
            pin = pin!!.merge(right.pin!!),
            removed = (removed + right.removed).distinct().sorted(),
        )
    }

    fun valid() {
        require(validId(root) && deleted in 0..(253_402_300_799_999L - RETENTION_MS))
        if (deleted == 0L) {
            requireNotNull(title).valid()
            requireNotNull(pin).valid()
            require(!purged && seen.isEmpty())
        } else {
            require(title == null && pin == null && removed.isEmpty())
        }
        for (ids in listOf(seen, removed)) {
            require(ids.size <= TREE_MESSAGES && ids.all(::validId) && ids == ids.distinct().sorted())
        }
    }

    fun encode(): String {
        valid()
        return Json.encodeToString(this).also { require(it.encodeToByteArray().size <= 1_000_000) }
    }

    companion object {
        fun decode(encoded: String): PeerMetadata {
            require(encoded.encodeToByteArray().size <= 1_000_000)
            return Json.decodeFromString<PeerMetadata>(encoded).also { it.valid() }
        }

        fun initial(root: String, title: String, pinned: Boolean, local: Boolean): PeerMetadata {
            val count = if (local) 1L else 0L
            return PeerMetadata(
                root, PeerTitle(0, count, false, title), PeerPin(0, count, pinned), 0, false,
                emptyList(), emptyList(),
            )
        }
    }
}

package com.newoether.agora.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal const val DAY_MS = 86_400_000L
private const val CLOCK_LIMIT = 9_000_000_000_000_000L

private fun String.checkTitle() {
    require(encodeToByteArray(throwOnInvalidSequence = true).size <= 4096)
}

@Serializable
internal data class PeerTitle(val d: Long, val a: Long, val manual: Boolean, val value: String, val other: String? = null) {
    fun merge(right: PeerTitle): PeerTitle {
        val nextD = maxOf(d, right.d)
        val nextA = maxOf(a, right.a)
        val selected = when {
            manual != right.manual -> if (manual) this else right
            d >= right.d && a >= right.a && (d > right.d || a > right.a) -> this
            d <= right.d && a <= right.a && (d < right.d || a < right.a) -> right
            else -> {
                val options = listOfNotNull(value, right.value, other, right.other)
                val winner = options.min()
                copy(value = winner, other = options.max().takeIf { manual && it != winner })
            }
        }
        return selected.copy(d = nextD, a = nextA)
    }

    fun valid() {
        require(d in 0..CLOCK_LIMIT && a in 0..CLOCK_LIMIT)
        require(other == null || manual)
        value.checkTitle()
        other?.checkTitle()
    }
}

@Serializable
internal data class PeerPin(val d: Long, val a: Long, val value: Boolean) {
    fun merge(right: PeerPin) = PeerPin(maxOf(d, right.d), maxOf(a, right.a), when {
        d >= right.d && a >= right.a && (d > right.d || a > right.a) -> value
        d <= right.d && a <= right.a && (d < right.d || a < right.a) -> right.value
        else -> value && right.value
    })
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
        require(validId(root) && deleted >= 0)
        if (deleted == 0L) {
            requireNotNull(title).valid()
            requireNotNull(pin)
            require(pin.d in 0..CLOCK_LIMIT && pin.a in 0..CLOCK_LIMIT && !purged && seen.isEmpty())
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

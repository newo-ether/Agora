package com.newoether.agora.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Small allowlisted summary of terminal Responses metadata. Never persist raw keys or IDs. */
@Serializable
data class ResponseDetails(
    val requestedTier: String? = null,
    val actualTier: String? = null,
    val retention: String? = null,
) {
    fun encode(): String = Json.encodeToString(serializer(), this)

    fun combine(other: ResponseDetails) = ResponseDetails(
        merge(requestedTier, other.requestedTier),
        merge(actualTier, other.actualTier),
        merge(retention, other.retention),
    )

    companion object {
        private val tiers = setOf("auto", "default", "priority", "fast", "ultrafast", "flex", "scale")
        private val lifetimes = setOf("in_memory", "24h", "30m", "12h")

        private fun merge(a: String?, b: String?): String? = when {
            a == null || b == null -> null
            a == b -> a
            else -> "mixed"
        }

        fun fromWire(requested: String?, actual: String?, retention: String?) = ResponseDetails(
            requested?.takeIf { it in tiers },
            actual?.takeIf { it in tiers },
            retention?.takeIf { it in lifetimes },
        ).takeUnless { it == ResponseDetails() }

        fun decode(value: String?): ResponseDetails? {
            if (value == null || value.length > 192) return null
            val item = runCatching { Json.decodeFromString(serializer(), value) }.getOrNull() ?: return null
            return item.takeIf {
                (it.requestedTier == null || it.requestedTier == "mixed" || it.requestedTier in tiers) &&
                    (it.actualTier == null || it.actualTier == "mixed" || it.actualTier in tiers) &&
                    (it.retention == null || it.retention == "mixed" || it.retention in lifetimes)
            }
        }
    }
}

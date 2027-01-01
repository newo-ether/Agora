package com.newoether.agora.api

/** Stable storage identifiers. A known HTTP code takes precedence over the response text. */
enum class RetryCondition(val id: String, val httpCode: Int? = null) {
    REQUEST_TIMEOUT("408", 408),
    TOO_EARLY("425", 425),
    RATE_LIMIT("429", 429),
    SERVER_ERROR("500", 500),
    BAD_GATEWAY("502", 502),
    UNAVAILABLE("503", 503),
    GATEWAY_TIMEOUT("504", 504),
    OVERLOADED("529", 529),
    CONNECTION("connection"),
    TIMEOUT("timeout"),
    INTERRUPTED("interrupted"),
    UPSTREAM("upstream"),
    CERTIFICATE("certificate"),
    AUTHENTICATION("authentication"),
    QUOTA("quota"),
    INVALID_PROMPT("invalid_prompt"),
    INVALID_REQUEST("invalid_request"),
    OTHER_HTTP("other_http"),
    OTHER_PROVIDER("other_provider"),
    OTHER_NETWORK("other_network");

    companion object {
        val byHttpCode = entries.mapNotNull { entry -> entry.httpCode?.let { it to entry } }.toMap()
        val all = entries.toSet()
        val defaults = byHttpCode.values.toSet() + setOf(CONNECTION, TIMEOUT, INTERRUPTED, UPSTREAM)
    }
}

/** Frozen for the generation. Count excludes the initial request; zero seconds means automatic. */
data class GenerationRetries(
    val count: Int = DEFAULT_COUNT,
    val cooldownSeconds: Int = 0,
    val conditions: Set<RetryCondition> = RetryCondition.defaults,
) {
    init {
        require(count in countPresets)
        require(cooldownSeconds in cooldownPresets)
    }

    companion object {
        const val DEFAULT_COUNT = 5
        const val MAX_COUNT = 10
        const val UNLIMITED = -1
        val countPresets = (0..MAX_COUNT).toList() + UNLIMITED
        val cooldownPresets = listOf(0, 1, 2, 3, 5, 10, 15, 30, 60, 120)
    }
}

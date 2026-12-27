package com.newoether.agora.api.util

import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import com.newoether.agora.util.NetworkRetryPolicy

/** User choices can only narrow the existing protocol and replay-safety decisions. */
internal class GenerationRetryPlan(
    private val preferences: GenerationRetries,
    private val automaticDelay: (Int) -> Long = ProviderRetryPolicy::delayMillis,
) {
    val limit = preferences.count
    val maxAttempts = if (limit == GenerationRetries.UNLIMITED) null else limit + 1

    fun canAttemptAfter(attempt: Int) = maxAttempts == null || attempt < maxAttempts

    fun nextAttempt(attempt: Int) = if (attempt == Int.MAX_VALUE) attempt else attempt + 1

    fun delayMillis(attempt: Int, retryAfter: String? = null): Long {
        val fixed = preferences.cooldownSeconds
        val delay = if (fixed == 0) automaticDelay(attempt) else fixed * 1_000L
        return maxOf(delay, NetworkRetryPolicy.retryAfterMillis(retryAfter) ?: 0L)
    }

    fun allowsHttp(status: Int, body: String?, extraCodes: Set<Int>): Boolean =
        ProviderRetryPolicy.shouldRetryHttp(status, body, extraCodes) &&
            (RetryCondition.byHttpCode[status] ?: classify(null, body)) in preferences.conditions

    fun allowsOpening(failure: Throwable): Boolean {
        val condition = when {
            NetworkRetryPolicy.isTimeout(failure) -> RetryCondition.TIMEOUT
            NetworkRetryPolicy.causes(failure).any { ProviderRetryPolicy.isFailedToGenerateOutcome(it.message) } ->
                RetryCondition.UPSTREAM
            else -> RetryCondition.CONNECTION
        }
        return condition in preferences.conditions
    }

    fun allows(termination: StreamTermination): Boolean {
        if (!termination.isRetryable) return false
        val error = termination.streamError
        val condition = when {
            error is GenerationError.Api -> classify(
                listOfNotNull(error.code, error.type).firstNotNullOfOrNull {
                    RetryCondition.byHttpCode[it.trim().toIntOrNull()]
                },
                error.message,
            )
            error is GenerationError.Network -> classify(RetryCondition.byHttpCode[error.statusCode], error.message)
            error is GenerationError.Timeout || termination.timedOut -> RetryCondition.TIMEOUT
            error is GenerationError.Unknown && NetworkRetryPolicy.isTimeout(error.cause) -> RetryCondition.TIMEOUT
            else -> RetryCondition.INTERRUPTED
        }
        return condition in preferences.conditions
    }

    private fun classify(code: RetryCondition?, message: String?): RetryCondition = when {
        code != null -> code
        message?.contains("timeout", ignoreCase = true) == true ||
            message?.contains("timed out", ignoreCase = true) == true -> RetryCondition.TIMEOUT
        NetworkRetryPolicy.isTransientMessage(message) -> RetryCondition.INTERRUPTED
        else -> RetryCondition.UPSTREAM
    }
}

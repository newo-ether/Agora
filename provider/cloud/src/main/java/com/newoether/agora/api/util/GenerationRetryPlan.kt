package com.newoether.agora.api.util

import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import com.newoether.agora.api.certificateFailureDetail
import com.newoether.agora.api.providerHttpError
import com.newoether.agora.util.ConchAuthenticationException
import com.newoether.agora.util.NetworkRetryPolicy
import java.io.IOException

/** Classify each provider failure once for the frozen selection. Never replay a local failure. */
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

    fun allowsHttp(status: Int, body: String?, extraCodes: Set<Int>): Boolean {
        val condition = providerRejection(providerHttpError(status, body), status) ?: when {
            ProviderRetryPolicy.shouldRetryHttp(status, body, extraCodes) ->
                RetryCondition.byHttpCode[status] ?: classify(null, body)
            status in 300..599 -> RetryCondition.OTHER_HTTP
            else -> return false
        }
        return condition in preferences.conditions
    }

    fun allowsOpening(failure: Throwable): Boolean = openingError(failure) != null

    fun openingError(failure: Throwable): GenerationError? {
        NetworkRetryPolicy.throwIfCancelled(failure)
        val causes = NetworkRetryPolicy.causes(failure)
        if (causes.any { it is AttachmentUnavailableException || it is ConchAuthenticationException }) return null
        val transient = failure.asRetryableTransportError()
        val condition = when {
            failure.certificateFailureDetail() != null -> RetryCondition.CERTIFICATE
            transient == null -> if (failure is IOException) RetryCondition.OTHER_NETWORK else return null
            NetworkRetryPolicy.isTimeout(failure) -> RetryCondition.TIMEOUT
            causes.any { ProviderRetryPolicy.isFailedToGenerateOutcome(it.message) } -> RetryCondition.UPSTREAM
            else -> RetryCondition.CONNECTION
        }
        if (condition !in preferences.conditions) return null
        return transient ?: GenerationError.Unknown(failure)
    }

    fun allows(termination: StreamTermination): Boolean {
        if (termination.alreadyReportedError) return false
        val error = termination.streamError
        if (!termination.isRetryable && termination.truncatedByTokenCap) return false
        val rejection = when (error) {
            is GenerationError.Api -> providerRejection(error)
            is GenerationError.Network -> providerRejection(GenerationError.Api(null, null, error.message), error.statusCode)
            is GenerationError.Unknown -> if (!termination.isRetryable) return allowsOpening(error.cause) else null
            else -> null
        }
        if (rejection != null) return rejection in preferences.conditions
        if (!termination.isRetryable) {
            val other = when (error) {
                is GenerationError.Api -> RetryCondition.OTHER_PROVIDER
                is GenerationError.Network -> if (error.statusCode > 0) RetryCondition.OTHER_HTTP else RetryCondition.OTHER_NETWORK
                null -> if (termination.producedContent && !termination.producedAnswer) RetryCondition.OTHER_PROVIDER else return false
                else -> return false
            }
            return other in preferences.conditions
        }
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

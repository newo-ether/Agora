package com.newoether.agora.api.util

import com.newoether.agora.api.GenerationError
import com.newoether.agora.api.RetryCondition

/** Specific rejection evidence takes precedence over a transient status or relay wording. */
internal fun providerRejection(error: GenerationError.Api, status: Int? = null): RetryCondition? {
    val ids = listOfNotNull(error.code, error.type).map { it.trim().lowercase() }
    val message = error.message.lowercase()
    val http = status ?: ids.firstNotNullOfOrNull { it.toIntOrNull()?.takeIf { n -> n in 400..599 } }
    fun matches(vararg terms: String) = terms.any { it in ids || it.replace('_', ' ') in message }
    return when {
        matches("invalid_prompt", "content_policy_violation", "content_filter", "violating_our_usage_policy",
            "prompt_blocked", "safety_violation") -> RetryCondition.INVALID_PROMPT
        http == 402 || matches("insufficient_quota", "quota_exhausted", "exhausted_quota", "quota_has_been_exhausted",
            "exceeded_your_current_quota", "exceeded_your_monthly_quota", "insufficient_balance",
            "insufficient_funds", "insufficient_credit", "insufficient_credits", "credit_balance_too_low",
            "credit_balance_is_too_low", "credits_exhausted", "out_of_credits", "billing_hard_limit_reached",
            "billing_hard_limit", "billing_limit_reached", "billing_not_active", "billing_is_not_active",
            "usage_limit_reached", "spend_limit_reached", "spending_limit_reached") -> RetryCondition.QUOTA
        http in listOf(401, 403, 407) || matches("invalid_api_key", "incorrect_api_key", "authentication_error",
            "unauthenticated", "authentication_failed", "invalid_authentication", "permission_denied",
            "permission_error", "unauthorized", "forbidden") -> RetryCondition.AUTHENTICATION
        matches("chain_validation_failed", "chain_verification_failed", "certificate_verify_failed",
            "certificate_validation_failed", "certificate_expired") -> RetryCondition.CERTIFICATE
        http in listOf(400, 404, 405, 413, 415, 422) || matches("invalid_request", "invalid_request_error",
            "invalid_argument", "bad_request", "context_length_exceeded", "maximum_context_length",
            "model_not_found", "unsupported_parameter", "unsupported_value") -> RetryCondition.INVALID_REQUEST
        http != null && http in 400..499 && http !in RetryCondition.byHttpCode -> RetryCondition.OTHER_HTTP
        else -> null
    }
}

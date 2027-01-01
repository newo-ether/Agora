package com.newoether.agora.auth

import android.content.res.Resources
import com.newoether.agora.R

// Translate known app diagnostics at the display boundary. Preserve other server details verbatim.
internal fun Resources.accountError(message: String): String = when (message) {
    "Sign-in failed" -> getString(R.string.provider_login_failed)
    "Sign-in timed out" -> getString(R.string.provider_login_timeout)
    "ChatGPT sign-in was cancelled" -> getString(R.string.provider_login_cancelled)
    "Sign-in state mismatch" -> getString(R.string.provider_login_state)
    "A different ChatGPT account signed in; sign out first" -> getString(R.string.provider_login_different)
    "ChatGPT plan use was not granted. Enable it for this agent and sign in again." -> getString(R.string.provider_login_permission)
    "DeepSeek sign-in was rejected" -> getString(R.string.provider_login_rejected)
    "DeepSeek sign-in response is empty" -> getString(R.string.provider_login_empty)
    "DeepSeek returned an unexpected sign-in page" -> getString(R.string.provider_login_page)
    "ChatGPT session ended; sign in again" -> getString(R.string.provider_login_expired, "ChatGPT")
    "DeepSeek session ended; sign in again" -> getString(R.string.provider_login_expired, "DeepSeek")
    else -> if (message.matches(Regex("""DeepSeek sign-in failed \(HTTP [0-9]{3}\)"""))) {
        "DeepSeek · " + getString(R.string.provider_login_failed) + " " + message.substringAfter("failed ")
    } else message
}

internal fun Resources.signInPage(error: String? = null) = if (error == null) {
    CallbackReply.Page(getString(R.string.provider_login_signed_in), getString(R.string.provider_login_return))
} else {
    CallbackReply.Page(getString(R.string.provider_login_failed), accountError(error))
}

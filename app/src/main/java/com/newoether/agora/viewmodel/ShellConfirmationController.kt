package com.newoether.agora.viewmodel

import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
import com.newoether.agora.util.ShellFileEdit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.Collections
import java.util.concurrent.atomic.AtomicLong

/**
 * Structured payload behind a confirmation prompt, so the card can show the file change itself
 * instead of a one-line summary. Null for ordinary commands and transfers.
 */
sealed interface ShellActionDetail {
    val path: String

    /** Whole-file write: [content] is the text that will replace the file. */
    data class Write(override val path: String, val content: String) : ShellActionDetail

    /** One or more replacements; the UI renders them as a diff. */
    data class Edit(override val path: String, val edits: List<ShellFileEdit>) : ShellActionDetail
}

/** How an approval prompt settled. A phone claim tells a refusal apart from an unanswered card. */
enum class ConfirmationOutcome { ALLOWED, DENIED, TIMED_OUT }

/**
 * Coordinates user confirmation of shell commands issued by remote MCP / shell servers and the
 * local sandbox.
 *
 * Owns the pending-confirmation [StateFlow], the per-session trust set, and the
 * suspend/await handshake between the generation pipeline (which asks) and the UI
 * (which answers). Extracted from [ChatViewModel] as a single responsibility so the
 * trust policy lives in one place and is independently testable.
 */
class ShellConfirmationController internal constructor(
    private val confirmEnabled: StateFlow<Boolean>,
    private val persistEnabled: (Boolean) -> Unit,
) {
    /**
     * [id] identifies this exact prompt. Answers carry it so a late reply for a prompt that has
     * already been answered or timed out can never resolve the prompt now on screen.
     */
    data class PendingShellCommand(
        val id: Long,
        val server: String,
        val summary: String,
        val deferred: CompletableDeferred<Boolean>,
        /** Conversation whose tool call is waiting; a notification tap opens it. */
        val conversationId: String? = null,
        /** File contents or edit hunks for write/edit prompts; null for other actions. */
        val detail: ShellActionDetail? = null,
        /** Model-written one-line intent for this action; shown above the command text. */
        val description: String = "",
        /** A phone_claim request: [server] names Phone Use and [summary] is plain text. */
        val phone: Boolean = false,
        val singleUse: Boolean = false,
        val cancelTurn: Boolean = false,
        val notificationCategory: com.newoether.agora.data.NotificationCategory = com.newoether.agora.service.NotificationOrigins.category(conversationId),
    )
    val notificationSessionId: String = java.util.UUID.randomUUID().toString()

    constructor(settings: SettingsRepository) : this(
        confirmEnabled = settings.shellConfirmEnabled,
        persistEnabled = { enabled -> settings.setShellConfirmEnabled(enabled) },
    )

    private val _pendingShellCommand = MutableStateFlow<PendingShellCommand?>(null)
    val pendingShellCommand: StateFlow<PendingShellCommand?> = _pendingShellCommand.asStateFlow()

    // Servers the user chose to trust for the rest of this app session.
    private val sessionAllowedServers = Collections.synchronizedSet(mutableSetOf<String>())

    private val nextPromptId = AtomicLong(1)

    // One prompt on screen at a time. Without this, parallel conversations overwrite each
    // other's pending prompt: the loser's dialog never renders and its confirm() silently
    // times out refused.
    private val promptMutex = Mutex()

    /** Suspends until the user resolves the prompt; returns whether the command may run. */
    suspend fun confirm(
        server: String,
        summary: String,
        conversationId: String? = null,
        detail: ShellActionDetail? = null,
        description: String = "",
    ): Boolean {
        if (!confirmEnabled.value) return true
        return prompt(PendingShellCommand(0, server, summary, CompletableDeferred(), conversationId, detail, description)) ==
            ConfirmationOutcome.ALLOWED
    }

    /**
     * Asks before a phone_claim. Gated by Phone Use's own setting rather than the shell one, and
     * trusted separately, so "always allow" on a shell server never admits phone control.
     */
    suspend fun confirmPhone(label: String, summary: String, conversationId: String?): ConfirmationOutcome =
        prompt(PendingShellCommand(0, label, summary, CompletableDeferred(), conversationId, phone = true))

    private fun PendingShellCommand.trustKey() = if (phone) PHONE_TRUST_KEY else server

    private suspend fun prompt(request: PendingShellCommand): ConfirmationOutcome {
        val key = request.trustKey()
        if (sessionAllowedServers.contains(key)) return ConfirmationOutcome.ALLOWED
        return promptMutex.withLock {
            // Re-check after the wait: the user may have trusted this target while an
            // earlier conversation's prompt was up.
            if (sessionAllowedServers.contains(key)) return@withLock ConfirmationOutcome.ALLOWED
            val deferred = request.deferred
            val promptId = nextPromptId.getAndIncrement()
            _pendingShellCommand.value = request.copy(id = promptId)
            try {
                // Backgrounding the app does not answer the request. There is no visible dialog
                // there, so the app layer re-surfaces the wait as a notification with the same
                // Allow/Deny actions; the command runs only on an explicit answer. The timeout is
                // the final bound so an unanswered request cannot hold the tool loop forever, and
                // Activity recreation keeps this process-scoped prompt alive as before.
                if (withTimeout(Constants.SHELL_CONFIRM_TIMEOUT_MS) { deferred.await() }) {
                    ConfirmationOutcome.ALLOWED
                } else {
                    ConfirmationOutcome.DENIED
                }
            } catch (e: TimeoutCancellationException) {
                ConfirmationOutcome.TIMED_OUT
            } finally {
                val pending = _pendingShellCommand.value
                if (pending?.deferred === deferred) {
                    _pendingShellCommand.compareAndSet(pending, null)
                }
            }
        }
    }

    /**
     * Called by the UI or by a notification action to answer a pending confirmation. A [promptId]
     * that is no longer pending is ignored, so a prompt can never be answered twice and a stale
     * answer can never decide a newer request.
     */
    fun resolve(promptId: Long, allow: Boolean, alwaysAllowServer: Boolean = false) {
        val pending = _pendingShellCommand.value ?: return
        if (pending.id != promptId) return
        if (!_pendingShellCommand.compareAndSet(pending, null)) return
        if (allow && alwaysAllowServer) sessionAllowedServers.add(pending.trustKey())
        pending.deferred.complete(allow)
    }

    fun setEnabled(enabled: Boolean) = persistEnabled(enabled)

    private companion object {
        /** Not a valid server name, so it can never collide with one. */
        const val PHONE_TRUST_KEY = "\u0000phone"
    }
}

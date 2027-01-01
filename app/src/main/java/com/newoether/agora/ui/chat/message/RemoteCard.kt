package com.newoether.agora.ui.chat.message

import android.content.res.Resources
import com.newoether.agora.R
import com.newoether.agora.model.MessageSegment
import com.newoether.agora.remote.tools.RemoteToolCatalog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Display-only router metadata. The wire name and arguments remain the sole execution inputs. */
internal class RemoteCard(
    val title: Int,
    val active: Int,
    val stopped: Int,
    val failed: Int,
    val done: Int,
    val empty: Int = 0,
    val unknown: Int = 0,
    val count: Int = 0,
)

private val remoteCards = mapOf(
    "search" to RemoteCard(
        R.string.remote_card_search, R.string.remote_card_active_search,
        R.string.remote_card_stopped_search, R.string.remote_card_failed_search,
        R.string.remote_card_done_search,
        R.string.remote_card_empty_search, R.string.remote_card_unknown_search, R.plurals.remote_card_count_search,
    ),
    "call" to RemoteCard(
        R.string.remote_card_call, R.string.remote_card_active_call,
        R.string.remote_card_stopped_call, R.string.remote_card_failed_call,
        R.string.remote_card_done_call,
    ),
    "list_devices" to RemoteCard(
        R.string.remote_card_list_devices, R.string.remote_card_active_list_devices,
        R.string.remote_card_stopped_list_devices, R.string.remote_card_failed_list_devices,
        R.string.remote_card_done_list_devices,
        R.string.remote_card_empty_list_devices, R.string.remote_card_unknown_list_devices, R.plurals.remote_card_count_list_devices,
    ),
    "list_harnesses" to RemoteCard(
        R.string.remote_card_list_harnesses, R.string.remote_card_active_list_harnesses,
        R.string.remote_card_stopped_list_harnesses, R.string.remote_card_failed_list_harnesses,
        R.string.remote_card_done_list_harnesses,
        R.string.remote_card_empty_list_harnesses, R.string.remote_card_unknown_list_harnesses, R.plurals.remote_card_count_list_harnesses,
    ),
    "list_conversations" to RemoteCard(
        R.string.remote_card_list_conversations, R.string.remote_card_active_list_conversations,
        R.string.remote_card_stopped_list_conversations, R.string.remote_card_failed_list_conversations,
        R.string.remote_card_done_list_conversations,
        R.string.remote_card_empty_list_conversations, R.string.remote_card_unknown_list_conversations, R.plurals.remote_card_count_list_conversations,
    ),
    "get_conversation" to RemoteCard(
        R.string.remote_card_get_conversation, R.string.remote_card_active_get_conversation,
        R.string.remote_card_stopped_get_conversation, R.string.remote_card_failed_get_conversation,
        R.string.remote_card_status_unknown,
    ),
    "read_messages" to RemoteCard(
        R.string.remote_card_read_messages, R.string.remote_card_active_read_messages,
        R.string.remote_card_stopped_read_messages, R.string.remote_card_failed_read_messages,
        R.string.remote_card_done_read_messages,
        R.string.remote_card_empty_read_messages, R.string.remote_card_unknown_read_messages, R.plurals.remote_card_count_read_messages,
    ),
    "send_message" to RemoteCard(
        R.string.remote_card_send_message, R.string.remote_card_active_send_message,
        R.string.remote_card_stopped_send_message, R.string.remote_card_failed_send_message,
        R.string.remote_card_status_unconfirmed,
    ),
    "stop_turn" to RemoteCard(
        R.string.remote_card_stop_turn, R.string.remote_card_active_stop_turn,
        R.string.remote_card_stopped_stop_turn, R.string.remote_card_failed_stop_turn,
        R.string.remote_card_status_unconfirmed,
    ),
    "get_operation" to RemoteCard(
        R.string.remote_card_get_operation, R.string.remote_card_active_get_operation,
        R.string.remote_card_stopped_get_operation, R.string.remote_card_failed_get_operation,
        R.string.remote_card_status_unconfirmed,
    ),
)
internal fun MessageSegment.remoteCardKey(parsed: JsonObject? = null): String? {
    if (!usesNativeToolPresentation) return null
    return when (toolName) {
        RemoteToolCatalog.SEARCH -> "search"
        RemoteToolCatalog.CALL -> toolDisplayName?.takeIf { it in remoteCards && it != "search" && it != "call" }
            ?: RemoteToolCatalog.presentationName(toolArgs, parsed) ?: "call"
        else -> null
    }
}

internal fun Resources.remoteCardTitle(segment: MessageSegment): String? {
    if (segment.toolName != RemoteToolCatalog.CALL && segment.toolName != RemoteToolCatalog.SEARCH) return null
    val key = segment.remoteCardKey() ?: return null
    val resolved = if (key == "call" && (segment.toolResult != null || segment.toolStructuredResult != null)) {
        ToolPresentationResolver.resolve(segment).operation
    } else key
    return remoteCards[resolved]?.let { getString(it.title) }
}

private fun JsonObject?.field(name: String): String? =
    (this?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }

private fun errorResource(code: String?) = when (code) {
    "invalid_context" -> R.string.remote_card_error_invalid_context
    "disabled" -> R.string.remote_card_error_disabled
    "result_too_large" -> R.string.remote_card_error_result_too_large
    "not_authorized" -> R.string.remote_card_error_not_authorized
    "offline" -> R.string.remote_card_error_offline
    "stale_target" -> R.string.remote_card_error_stale_target
    "busy" -> R.string.remote_card_error_busy
    "confirmation_denied" -> R.string.remote_card_error_confirmation_denied
    "confirmation_expired" -> R.string.remote_card_error_confirmation_expired
    "duplicate_pending" -> R.string.remote_card_error_duplicate_pending
    "invalid_arguments" -> R.string.remote_card_error_invalid_arguments
    "not_found" -> R.string.remote_card_error_not_found
    "operation_expired" -> R.string.remote_card_error_operation_expired
    "stale_cursor" -> R.string.remote_card_error_stale_cursor
    "stale_turn" -> R.string.remote_card_error_stale_turn
    "temporarily_unavailable" -> R.string.remote_card_error_temporarily_unavailable
    "unsupported" -> R.string.remote_card_error_unsupported
    "refresh" -> R.string.remote_card_error_refresh
    "ask_user" -> R.string.remote_card_error_ask_user
    "check_operation" -> R.string.remote_card_error_check_operation
    else -> null
}

private fun statusResource(status: String?) = when (status) {
    "idle" -> R.string.remote_card_status_idle
    "running" -> R.string.remote_card_status_running
    "waiting_input" -> R.string.remote_card_status_waiting_input
    "compacting" -> R.string.remote_card_status_compacting
    "unknown" -> R.string.remote_card_status_unknown
    "pending" -> R.string.remote_card_status_pending
    "submitted" -> R.string.remote_card_status_submitted
    "queued" -> R.string.remote_card_status_queued
    "delivered" -> R.string.remote_card_status_delivered
    "stop_requested" -> R.string.remote_card_status_stop_requested
    "stopped" -> R.string.remote_card_status_stopped
    "finished" -> R.string.remote_card_status_finished
    "rejected" -> R.string.remote_card_status_rejected
    "unconfirmed" -> R.string.remote_card_status_unconfirmed
    else -> null
}

private val unsafeDiagnostic = Regex(
    """(?i)(?:\b(?:authorization|bearer|password|secret|api[_-]?key|access[_-]?token|exception|stacktrace)\b|https?://|[{}]|sk-[\w-]+)"""
)

private fun Resources.remoteError(p: ToolPresentation, card: RemoteCard, detail: Boolean): String {
    val root = p.result as? JsonObject
    val error = ToolPresentationResolver.remoteFailure(p.toolName, root)
    val code = error.field("code")?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,80}")) }
    val next = error.field("next")
    val recovery = when (next) {
        "refresh", "ask_user", "check_operation" -> errorResource(next)?.let { getString(it) }
        else -> null
    }
    val known = errorResource(code)?.takeUnless { code in listOf("refresh", "check_operation", "ask_user") }?.let { getString(it) }
    val message = (error.field("message") ?: root.field("message") ?: root.field("error")?.replace('_', ' ')
        ?: p.errorMessage?.takeUnless { root != null || it == p.rawArguments })
        ?.takeUnless { unsafeDiagnostic.containsMatchIn(it) }
    val fallback = getString(card.failed)
    val stateReason = if (code != "stale_target") null else when (error.field("reason")) {
        "state_expired" -> getString(R.string.remote_history_state_expired)
        "state_unavailable" -> getString(R.string.remote_history_state_unavailable)
        else -> null
    }
    val reason = stateReason ?: known ?: message ?: code?.replace('_', ' ') ?: fallback
    if (!detail) return toolFailureReasonSummary(listOfNotNull(reason, recovery).joinToString(" · ")) ?: fallback
    val diagnostic = message?.takeUnless { known != null && it == "Remote: " + code?.replace('_', ' ') + "." }
    return listOfNotNull(stateReason ?: known, diagnostic, code.takeIf { known == null }, recovery)
        .distinct().joinToString("\n").ifBlank { fallback }
}

internal fun Resources.remoteCardSummary(p: ToolPresentation, detail: Boolean = false): String? {
    if (p.toolName != RemoteToolCatalog.CALL && p.toolName != RemoteToolCatalog.SEARCH) return null
    val card = remoteCards[p.operation] ?: return null
    when (p.state) {
        ToolPresentationState.STOPPED -> return getString(card.stopped)
        ToolPresentationState.TIMED_OUT -> return getString(R.string.tool_state_timeout)
        ToolPresentationState.FAILED -> return remoteError(p, card, detail)
        ToolPresentationState.CALLING, ToolPresentationState.RUNNING -> return getString(card.active)
        ToolPresentationState.BACKGROUND_RUNNING -> return getString(R.string.tool_background_job_running_default)
        else -> Unit
    }
    val data = (p.result as? JsonObject)?.get("data") as? JsonObject
    val rows = data?.get("items") as? JsonArray
    if (p.operation == "get_conversation" && rows != null) return getString(R.string.remote_history_batch)
    if (p.operation == "read_messages" || p.operation == "list_conversations") {
        if (data?.get("scan_limited") == JsonPrimitive(true)) return getString(R.string.remote_history_scan_limited)
        when (data.field("update_status")) {
            "no_update" -> return getString(R.string.remote_history_no_update)
            "anchor_invalid" -> return getString(R.string.remote_history_anchor_invalid)
        }
        if (data?.get("search") == JsonPrimitive(true) && rows != null) {
            return getString(if (rows.isEmpty()) R.string.remote_history_no_matches else R.string.remote_history_matches)
        }
    }
    if (card.count != 0) {
        val items = data?.get(if (p.operation == "search") "tools" else "items") as? JsonArray
        return when {
            items == null -> getString(card.unknown)
            items.isEmpty() -> getString(card.empty)
            else -> getQuantityString(card.count, items.size, items.size)
        }
    }
    val status = data.field("status")
    val receipt = when (p.operation) {
        "get_operation" -> data.field("action")
        else -> p.operation
    }
    val observed = when (receipt) {
        "get_conversation" -> status?.takeIf { it in listOf("idle", "running", "waiting_input", "compacting") }
        "send_message" -> status?.takeIf { it in listOf("pending", "submitted", "queued", "delivered", "rejected") }
        "stop_turn" -> status?.takeIf { it in listOf("pending", "stop_requested", "stopped", "finished", "rejected") }
        else -> null
    }
    return getString(statusResource(observed) ?: card.done)
}

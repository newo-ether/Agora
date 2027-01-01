package com.newoether.agora.ui.chat

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessagePermissions
import com.newoether.agora.model.RunMessagePresentation
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.ui.chat.message.PendingMessageDeletion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The origin is explicit even when an outgoing Remote frame has lost its grant. */
internal sealed interface MessageCommands {
    class Local(
        val edit: suspend (String, String) -> Boolean = { _, _ -> false },
        val switch: (String?, String, Int) -> Unit = { _, _, _ -> },
        val regenerate: (String) -> Boolean = { false },
        val fork: (String) -> Unit = {},
        val share: (String) -> Unit = {},
        val recompact: (String) -> Unit = {},
        val delete: (String, (Boolean) -> Unit) -> Boolean = { _, _ -> false },
        val deleteConversation: (Set<String>, (Boolean) -> Unit) -> Boolean = { _, _ -> false },
    ) : MessageCommands

    class Remote(
        val binding: ExternalMessageActions?,
        val display: ((String) -> MessagePermissions)? = binding?.permissions,
    ) : MessageCommands

    fun permissions(id: String): MessagePermissions? = when (this) {
        is Local -> null
        is Remote -> display?.invoke(id) ?: MessagePermissions.HistoryOnly
    }
}

/** Gestures target one hydrated row and the matching permission snapshot. */
internal class MessageRowActions(
    private val message: ChatMessage,
    val presentation: RunMessagePresentation = RunMessagePresentation(showActions = true, copyText = message.text),
    private val commands: MessageCommands = MessageCommands.Local(),
    val permissions: MessagePermissions? = commands.permissions(message.id),
    private val conversationMessages: () -> List<ChatMessage> = { emptyList() },
) {
    fun switch(direction: Int) {
        val anchor = presentation.branchAnchorMessageId ?: return
        when (commands) {
            is MessageCommands.Local -> commands.switch(presentation.branchAnchorParentId, anchor, direction)
            is MessageCommands.Remote -> commands.binding?.switch?.invoke(message.id, direction)
        }
    }

    fun share() {
        when (commands) {
            is MessageCommands.Local -> commands.share(message.id)
            is MessageCommands.Remote -> commands.binding?.share?.invoke(message)
        }
    }

    fun fork() {
        when (commands) {
            is MessageCommands.Local -> commands.fork(message.id)
            is MessageCommands.Remote -> commands.binding?.fork?.invoke(message.id)
        }
    }

    fun regenerate(id: String): Boolean = when (commands) {
        is MessageCommands.Local -> commands.regenerate(id)
        is MessageCommands.Remote -> commands.binding?.regenerate?.invoke(id) ?: false
    }

    fun recompact() {
        when (commands) {
            is MessageCommands.Local -> commands.recompact(message.id)
            is MessageCommands.Remote -> regenerate(message.id)
        }
    }

    suspend fun edit(id: String, text: String): Boolean = when (commands) {
        is MessageCommands.Local -> commands.edit(id, text)
        is MessageCommands.Remote -> commands.binding?.edit?.invoke(id, text) ?: false
    }

    fun requestDeletion(): PendingMessageDeletion {
        val target = presentation.deleteTargetMessageId ?: message.id
        return when (commands) {
            is MessageCommands.Local -> PendingMessageDeletion(conversationMessages(), target, message.isContextCompact())
            is MessageCommands.Remote -> PendingMessageDeletion(target, false, emptySet())
        }
    }

    fun delete(request: PendingMessageDeletion, result: (Boolean) -> Unit): Boolean = when (commands) {
        is MessageCommands.Local -> if (request.deletesConversation) {
            commands.deleteConversation(request.expectedConversationMessageIds, result)
        } else {
            commands.delete(request.targetMessageId, result)
        }
        is MessageCommands.Remote -> !request.deletesConversation &&
            commands.binding?.delete?.invoke(request.targetMessageId, result) == true
    }
}

/** One pending edit per conversation. The editor follows the row across lazy disposal. */
internal class MessageEditor(private val scope: CoroutineScope) {
    val editingIdState = mutableStateOf<String?>(null)
    var editingId by editingIdState
        private set
    var pendingId by mutableStateOf<String?>(null)
        private set

    private var revision = 0L

    var draft: TextFieldState? by mutableStateOf(null)
        private set

    fun start(id: String, original: String = "") {
        if (editingId == id) return
        revision++
        draft = TextFieldState(original)
        editingId = id
    }

    fun cancel() {
        editingId = null
        draft = null
    }

    fun captureCancel(): (() -> Unit)? {
        val field = draft ?: return null
        val text = field.text.toString()
        return { if (field === draft && field.text.toString() == text) cancel() }
    }

    fun submit(id: String, text: String, edit: suspend (String, String) -> Boolean) {
        if (pendingId != null) return
        val submitted = revision
        pendingId = id
        scope.launch {
            try {
                if (edit(id, text) && editingId == id && revision == submitted) cancel()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Rejected edits keep their text and can be retried.
            } finally {
                if (pendingId == id) pendingId = null
            }
        }
    }
}

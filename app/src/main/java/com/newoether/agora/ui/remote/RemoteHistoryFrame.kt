package com.newoether.agora.ui.remote

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessagePermissions
import com.newoether.agora.model.ToolImageAttachment
import com.newoether.agora.ui.chat.*
import kotlinx.coroutines.flow.Flow

// Selecting another session clears the live message groups immediately. Keep the last displayed rows
// and their original hydration bindings only for the lifetime of the outgoing list.
internal class RemoteHistoryFrame(
    val timeline: MessageTimeline,
    val source: RemoteHistorySource,
    val scroll: ChatScrollCoordinator,
    val navigation: MessageNavigation,
    val interaction: ConversationInteractionProjection,
    val streaming: ChatMessage?,
    val loading: Boolean,
    val switching: Boolean,
    val leadingSpace: Int,
    val messageInset: Dp,
    private val actionHints: ((String) -> MessagePermissions)?,
) {
    val owner = requireNotNull(timeline.conversationId)

    // The old rows still paint under the cover. Never borrow commands from another
    // page, even for a fast return to the same owner or an identical message ID.
    fun commands(interactiveOwner: String?, actions: ExternalMessageActions?) =
        if (owner == interactiveOwner) MessageCommands.Remote(actions)
        else MessageCommands.Remote(binding = null, display = actionHints)
}

internal class RemoteHistorySource(
    val payloadOwner: String,
    val observe: (String) -> Flow<ChatMessage?>,
    val initialMessage: (String) -> ChatMessage?,
    val loadToolImage: suspend (String, String) -> ToolImageAttachment,
)

internal val exitingContent = Modifier.clearAndSetSemantics {}.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
    }
}

@Composable
internal fun rememberRemoteHistoryFrame(retain: Boolean, current: () -> RemoteHistoryFrame): RemoteHistoryFrame? {
    var lastFrame by remember { mutableStateOf<RemoteHistoryFrame?>(null) }
    // Do not empty or reposition the shared LazyColumn through a translucent cover.
    if (retain) return lastFrame
    val frame = current()
    SideEffect { lastFrame = frame }
    return frame
}

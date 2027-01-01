package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.model.ChatMessage
import com.newoether.agora.model.MessageStatus
import com.newoether.agora.model.Participant
import com.newoether.agora.model.StableMessageList
import com.newoether.agora.model.StableModelAliases
import com.newoether.agora.model.ThinkingSegmentDisplayModes
import com.newoether.agora.model.ToolCallDisplayModes
import com.newoether.agora.model.isContextCompact
import com.newoether.agora.viewmodel.AnimatedScrollRequest
import com.newoether.agora.viewmodel.BranchReplacementTransitionRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

internal class MessageTimeline(
    val conversationId: String?,
    val messages: StableMessageList,
    val authoritativeMessages: StableMessageList = messages,
    val allMessages: StableMessageList = StableMessageList(),
    val observeMessage: (String) -> Flow<ChatMessage?> = { flowOf(null) },
    private val initialMessage: (String) -> ChatMessage? = { null },
) {
    data class Payload(val message: ChatMessage, val hydrated: ChatMessage?, val overlay: Boolean) {
        val pending get() = !overlay && hydrated == null
    }

    /** Only called inside the lazy row. A queued user must not displace the stream. */
    @Composable
    fun payload(stub: ChatMessage, stream: ChatMessage?, cache: HydratedMessagePayloadLru): Payload {
        val overlay = stub.id == stream?.id
        val cached = initialMessage(stub.id) ?: cache[stub.id]
        val observed = if (overlay) null else {
            remember(stub.id, observeMessage) { observeMessage(stub.id) }.collectAsState(initial = cached).value
        }
        return Payload(
            resolveMessagePayloadForRender(stub, stream, observed, cached),
            if (overlay) stream else observed ?: cached,
            overlay,
        )
    }
}

internal class MessageRun(
    val sendEdits: com.newoether.agora.viewmodel.SendEditBinding? = null,
    val isLoading: Boolean = false,
    val isStopping: Boolean = false,
    val isSwitching: Boolean = false,
    val streamingMessage: ChatMessage? = null,
    private val isCompacting: Boolean = false,
    private val compactPreview: StateFlow<String>? = null,
    val regenerationTransition: BranchReplacementTransitionRequest? = null,
    val onRegenerationFadeOutFinished: (Long) -> Unit = {},
) {
    fun streaming(message: ChatMessage): Boolean =
        message.id == streamingMessage?.id && message.participant == Participant.MODEL &&
            when (message.status) {
                MessageStatus.SENDING, MessageStatus.THINKING,
                MessageStatus.TOOL_CALLING, MessageStatus.TRANSCRIBING -> true
                else -> false
            }

    fun preview(message: ChatMessage) = compactPreview.takeIf {
        isCompacting && message.isContextCompact() &&
            (message.status == MessageStatus.SENDING || message.status == MessageStatus.THINKING)
    }

    val compactActionsEnabled = compactMessageActionsEnabled(isLoading, isStopping, isCompacting)
}

/** List extent, tail minimum and search center must use the same current obstruction. */
internal class MessageListPadding(
    private val top: Dp = 8.dp,
    val bottomBarHeight: () -> Dp = { 0.dp },
) : PaddingValues by PaddingValues(8.dp) {
    override fun calculateTopPadding() = top
    override fun calculateBottomPadding() = bottomBarHeight() + 8.dp
}

internal class MessageViewport(
    val scroll: ChatScrollCoordinator,
    val navigation: MessageNavigation? = null,
    val contentPadding: MessageListPadding = MessageListPadding(),
    val follow: StreamingTailAvailability = StreamingTailAvailability(false, false),
    val stickToBottom: Boolean = true,
    val request: AnimatedScrollRequest? = null,
) {
    fun centerY(density: Density): Float = with(density) {
        val top = 140.dp.toPx()
        top + (scroll.viewportHeightPx - contentPadding.bottomBarHeight().toPx() - top).coerceAtLeast(0f) / 2f
    }

    fun tailMinHeightPx(turns: List<MessageListTurn>, density: Density): Int = with(density) {
        val anchorKey = messageListTailAnchorKey(turns) ?: return 0
        if (scroll.viewportHeightPx == 0) return 0
        calculateTailHolderMinHeightPx(
            turns = turns,
            semanticAnchorKey = anchorKey,
            baseMinimumHeightPx = calculateTailMinHeightPx(
                viewportHeightPx = scroll.viewportHeightPx,
                targetTopPx = 140.dp.roundToPx(),
                bottomObstructionPx = contentPadding.calculateBottomPadding().roundToPx(),
            ),
            messageHeights = scroll.messageHeights,
        )
    }
}

internal data class MessageStyle(
    val modelAliases: StableModelAliases = StableModelAliases(),
    val customProviders: List<CustomProviderConfig> = emptyList(),
    val toolCallDisplayMode: String = ToolCallDisplayModes.DEFAULT,
    val thinkingSegmentDisplayMode: String = ThinkingSegmentDisplayModes.DEFAULT,
    private val autoExpandActiveGroup: Boolean = true,
    val parseInlineDollarMath: Boolean = false,
    val autoWrapCodeBlocks: Boolean = true,
    private val visualizeContextRollout: Boolean = false,
    private val contextRetainedMessageIds: Set<String> = emptySet(),
) {
    val autoExpand = autoExpandActiveGroup &&
        ThinkingSegmentDisplayModes.allowsAutoExpand(thinkingSegmentDisplayMode, toolCallDisplayMode)

    fun contextAlpha(id: String, streaming: Boolean, retainedExit: Boolean): Float =
        if (visualizeContextRollout && !streaming && (retainedExit || id !in contextRetainedMessageIds)) 0.38f
        else 1f
}

internal class MessageMedia(
    val open: (List<String>, Int) -> Unit = { _, _ -> },
    val file: ((fileName: String, content: String) -> Unit)? = null,
    val pdf: ((pages: List<String>, startIndex: Int) -> Unit)? = null,
)

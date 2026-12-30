package com.newoether.agora.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp

// Insets update every animation frame. Keep the reads in the effect scope so they
// don't invalidate ChatApp's conversation, draft and provider projections.
@Composable
internal fun ChatViewportEffects(
    ime: WindowInsets,
    barHeight: State<Dp>,
    bind: @Composable (Int, Dp) -> Unit,
) {
    bind(ime.getBottom(LocalDensity.current), barHeight.value)
}

// When the IME raises a bottom-anchored list, retain the recently visible turns above
// it. Keep the forward budget to one adjacent item, even for very large conversations.
@OptIn(ExperimentalFoundationApi::class)
private object ChatTurnCacheWindow : LazyLayoutCacheWindow {
    override fun Density.calculateAheadWindow(viewport: Int) = if (viewport > 0) 1 else 0
    override fun Density.calculateBehindWindow(viewport: Int) = viewport.coerceAtLeast(0) * 2 / 3
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun rememberChatScrollCoordinator(
    currentConversationId: String?,
    imeBottomPx: Int,
    listState: LazyListState = rememberLazyListState(cacheWindow = ChatTurnCacheWindow),
): ChatScrollCoordinator {
    val absoluteBottomScrollPhaseState = remember(currentConversationId) {
        mutableStateOf(AbsoluteBottomScrollPhase.IDLE)
    }
    val absoluteBottomRequestTokenState = remember(currentConversationId) {
        mutableLongStateOf(0L)
    }
    val absoluteBottomRequestFeedbackSpecState = remember(currentConversationId) {
        mutableStateOf(DefaultFeedbackScrollSpec)
    }
    val isNearAbsoluteBottomState = remember(currentConversationId) { mutableStateOf(true) }
    val isWithinAbsoluteBottomAttachThresholdState = remember(currentConversationId) {
        mutableStateOf(false)
    }
    val composerInputFocusedState = remember { mutableStateOf(false) }
    val imeBottomAnchorStateHolder = remember(currentConversationId) {
        mutableStateOf(
            ImeBottomAnchorState(
                observedInsetPx = imeBottomPx,
                bottomEligibleBeforeInsetChange = false,
            )
        )
    }
    val viewportHeightState = remember { mutableIntStateOf(0) }
    val messageHeights = remember(currentConversationId) { mutableStateMapOf<String, Int>() }
    val hydratedMessageIds = remember(currentConversationId) { mutableStateMapOf<String, Unit>() }
    val messageLifecycleAppearanceRegistry = remember { MessageLifecycleAppearanceRegistry() }
    val streamingTailController = rememberStreamingTailController(currentConversationId)

    return remember(
        listState,
        absoluteBottomScrollPhaseState,
        absoluteBottomRequestTokenState,
        absoluteBottomRequestFeedbackSpecState,
        isNearAbsoluteBottomState,
        isWithinAbsoluteBottomAttachThresholdState,
        composerInputFocusedState,
        imeBottomAnchorStateHolder,
        viewportHeightState,
        messageHeights,
        hydratedMessageIds,
        messageLifecycleAppearanceRegistry,
        streamingTailController,
    ) {
        ChatScrollCoordinator(
            listState = listState,
            absoluteBottomScrollPhaseState = absoluteBottomScrollPhaseState,
            absoluteBottomRequestTokenState = absoluteBottomRequestTokenState,
            absoluteBottomRequestFeedbackSpecState = absoluteBottomRequestFeedbackSpecState,
            isNearAbsoluteBottomState = isNearAbsoluteBottomState,
            isWithinAbsoluteBottomAttachThresholdState =
                isWithinAbsoluteBottomAttachThresholdState,
            composerInputFocusedState = composerInputFocusedState,
            imeBottomAnchorStateHolder = imeBottomAnchorStateHolder,
            viewportHeightState = viewportHeightState,
            messageHeights = messageHeights,
            hydrationRegistry = ConversationHydrationRegistry(
                conversationId = currentConversationId,
                hydratedMessageIds = hydratedMessageIds,
            ),
            messageLifecycleAppearanceRegistry = messageLifecycleAppearanceRegistry,
            streamingTailController = streamingTailController,
        )
    }
}

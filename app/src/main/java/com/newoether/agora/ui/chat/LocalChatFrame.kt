package com.newoether.agora.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.components.AnimatedBlobBackground
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy

/** Motion and geometry only. Overlay order remains independent of the animated body. */
@Composable
internal fun LocalChatFrame(
    selection: LocalChatSelection,
    viewport: LocalChatViewport,
    insets: LocalChatInsets,
    isLoading: Boolean,
    amoledEnabled: Boolean,
    blurEffectsEnabled: Boolean,
    showRail: Boolean,
    showLaunchContent: Boolean,
    onShare: (Set<String>) -> Unit,
    topBar: @Composable () -> Unit,
    messages: @Composable () -> Unit,
    overlays: @Composable BoxScope.() -> Unit,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val reduceMotion = motionPolicy.reduceMotion
    val haptics = LocalAgoraHaptics.current
    val density = LocalDensity.current
    val isNewChatMode = selection.isNew
    val isSwitching = selection.switching
    val currentConversationId = selection.id
    val newChatEntryId = selection.newEntry
    val loadedMessagesConversationId = selection.loaded
    val isTransitioningToNewChat = selection.transitioningToNew
    val scrollCoordinator = viewport.scroll
    val navigation = viewport.navigation
    val messageHydration = viewport.hydration
    val regenerationTransition = viewport.regeneration
    val conversationInteraction = viewport.interaction
    val bottomBarHeight = with(density) { insets.barHeightPx.toDp() }
    val interactionBarHeight = with(density) { insets.interactionBarHeightPx.toDp() }
    val windowSize = LocalWindowInfo.current.containerSize
    val windowHeightDp = with(density) {
        windowSize.height.toDp().value.coerceAtLeast(1f)
    }
    val conversationSearchActive = conversationInteraction.searchActive
    val shareSelectionActive = conversationInteraction.shareSelectionActive
    val selectedShareMessageIds = conversationInteraction.selectedShareMessageIds
    val selectableShareMessageIds = conversationInteraction.selectableShareMessageIds
    Box(
        modifier = Modifier
            .fillMaxSize()
            .clearFocusOnTap()
            .onSizeChanged { scrollCoordinator.recordViewportHeight(it.height) }
    ) {
        val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
        val (targetCa, targetQa) = if (!dark) {
            0.00f to 0.00f
        } else if (isNewChatMode) {
            0.20f to 0.10f
        } else {
            0.02f to 0.01f
        }
        val ca by animateFloatAsState(targetCa, tween(800))
        val qa by animateFloatAsState(targetQa, tween(800))
        val newChatMotion = newChatMotionPolicy(
            reduceMotion = reduceMotion,
            isNewChatMode = isNewChatMode,
            isLoading = isLoading,
            isSwitching = isSwitching,
            newChatEntryId = newChatEntryId,
        )
        if (!amoledEnabled) {
            AnimatedBlobBackground(
                centerAlpha = ca,
                quarterAlpha = qa,
                blurRadius = 40f,
                dark = dark,
                blurEnabled = blurEffectsEnabled,
                motionEnabled = newChatMotion.animateBackground,
            )
        }

        @Suppress("UnusedMaterial3ScaffoldPaddingParameter")
        Scaffold(
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = topBar,
        ) { _ ->
            Box(modifier = Modifier.fillMaxSize()) {
                val topBarH = androidx.compose.foundation.layout.WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 64.dp
                val pivotY = chatContentPivotY(windowHeightDp, topBarH, bottomBarHeight)
                AnimatedContent(
                    targetState = Pair(isNewChatMode, showLaunchContent),
                    transitionSpec = {
                        chatMainContentTransition(motionPolicy, pivotY)
                    },
                    label = "MainContentTransition",
                    modifier = Modifier.fillMaxSize()
                ) { (targetNewChat, targetShowLaunch) ->
                    if (!targetNewChat) {
                        messages()
                    } else if (targetShowLaunch) {
                        ChatWelcomeContent(
                            bottomBarHeight, windowHeightDp, topBarH, newChatEntryId, newChatMotion,
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }

                // Recreate for every plain value captured by this derived state.
                val regenerationScrollActive =
                    regenerationTransition?.conversationId == currentConversationId &&
                        regenerationTransition?.scrollFinished == false
                val showButton by scrollCoordinator.bottomButtonVisible(
                    currentConversationId, loadedMessagesConversationId, isNewChatMode,
                    isSwitching, shareSelectionActive, regenerationScrollActive,
                )
                MessageNavigator(
                    navigation, scrollCoordinator, showRail,
                    isSwitching || isNewChatMode || shareSelectionActive || conversationSearchActive,
                    bottomBarHeight + interactionBarHeight, messageHydration.observeMessage,
                )
                ChatBottomScrollButton(showButton && !navigation.visible, bottomBarHeight + interactionBarHeight) {
                    scrollCoordinator.requestAbsoluteBottomScroll()
                }

                ChatSelectionOverlay(
                    shareSelectionActive, motionPolicy, bottomBarHeight,
                    selectableShareMessageIds, selectedShareMessageIds,
                    conversationInteraction, haptics,
                    onShareMessages = onShare,
                )

                ChatSwitchingOverlay(isSwitching, isTransitioningToNewChat, topBarH, bottomBarHeight)
            }
        }
        overlays()
    }
}
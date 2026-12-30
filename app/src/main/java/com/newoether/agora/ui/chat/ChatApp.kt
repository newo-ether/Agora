package com.newoether.agora.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.newoether.agora.TopLevelPresentation
import com.newoether.agora.data.forDisplay
import com.newoether.agora.ui.chat.bottombar.ComposerPreviews
import com.newoether.agora.ui.chat.interaction.ChatConversationToolsOverlay
import com.newoether.agora.ui.chat.message.MarkdownAudioOverlayHost
import com.newoether.agora.ui.common.AgoraHaptics
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.common.rememberAgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

internal class ChatDestinations(
    val onNavigateBack: (() -> Unit)?,
    val drawerEnabled: Boolean,
    val onOpenSettings: () -> Unit,
    val onOpenTasks: (String?) -> Unit,
    val onOpenRemote: () -> Unit,
)

internal class ChatIngress(
    val processText: com.newoether.agora.ProcessTextRequest?,
    val consumeText: (String) -> Unit,
    val share: com.newoether.agora.ShareRequest?,
    val consumeShare: (String) -> Unit,
)

@Composable
internal fun ChatApp(
    viewModel: ChatViewModel,
    destinations: ChatDestinations,
    ingress: ChatIngress,
    previews: ComposerPreviews,
    onFileContentClick: (String, String) -> Unit,
    topLevelPresentation: TopLevelPresentation,
    onSnackbarOffsetChanged: (Dp) -> Unit,
    initialComposerFocusReady: Boolean,
    openDrawerOnStart: Boolean,
    initialScrollToTop: Boolean,
) {
    val drawerEnabled = destinations.drawerEnabled
    val onNavigateBack = destinations.onNavigateBack
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val motionPolicy = LocalAgoraMotionPolicy.current
    ConversationShareEffect(viewModel, context)
    val drawerState = rememberChatDrawerState()
    LaunchedEffect(openDrawerOnStart, drawerEnabled) {
        if (openDrawerOnStart && drawerEnabled) drawerState.openImmediately()
    }
    val conversations by viewModel.conversations.collectAsState()
    val selection = localChatSelection(viewModel)
    val models = localComposerModels(viewModel)
    val customProviders = models.providers
    val viewport = rememberLocalChatViewport(viewModel, selection, customProviders, initialScrollToTop)
    val conversationInteraction = viewport.interaction
    val navigation = viewport.navigation
    val currentConversationId = selection.id
    val isNewChatMode = selection.isNew
    val chatContext = localChatContext(viewModel, selection, models, viewport.all)
    val contextUsage = chatContext.usage
    val conversationControls = chatContext.controls
    val insets = rememberLocalChatInsets()
    val expansion = remember { mutableStateOf(false) }
    var isExpanded by expansion
    val isLoading by viewModel.content.isLoading.collectAsState()
    val manualCompactDialogVisible = rememberSaveable { mutableStateOf(false) }
    val dialogState = rememberChatAppDialogState(manualCompactDialogVisible)
    var pendingForkRequest by remember(currentConversationId) { mutableStateOf<ForkConversationRequest?>(null) }
    val thoughtExpandedStates = remember(currentConversationId) { mutableStateMapOf<String, Boolean>() }
    val displayConversations = remember(conversations, customProviders) { conversations.orEmpty().map { it.forDisplay(customProviders) } }
    val amoledEnabled by viewModel.settings.appearance.amoledEnabled.state.collectAsState()
    val autoWrapCodeBlocks by viewModel.settings.appearance.autoWrapCodeBlocks.state.collectAsState()
    val blurEffectsEnabled by viewModel.settings.appearance.blurEffectsEnabled.state.collectAsState()
    val hapticsEnabled by viewModel.settings.appearance.hapticsEnabled.state.collectAsState()
    val haptics = rememberAgoraHaptics(hapticsEnabled && topLevelPresentation == TopLevelPresentation.CHAT)
    val chatWindow = LocalWindowInfo.current
    val chatHapticActive = topLevelPresentation == TopLevelPresentation.CHAT &&
        chatWindow.isWindowFocused && !drawerState.shouldHandleBack
    // The three send paths (manual Send, queue drain, loop cycle) converge in the Controller at
    // notifySendAccepted, the single choke point for Direct + Queued send acceptances. Wiring the
    // haptics there gives each visible accepted send one confirm(), independent of its send path.
    // Covered acceptances are consumed silently instead of replaying feedback after an overlay exits.
    SendAcceptedHapticBindingEffect(viewModel, haptics, chatHapticActive)
    val composerSpacerAnimation = rememberComposerSpacerAnimation(
        isExpanded = isExpanded,
        allowSpatialTransitions = motionPolicy.allowSpatialTransitions,
        expandedHeightPx = with(density) { 44.dp.toPx() },
    )
    val showRail by viewModel.settings.appearance.messageNavigation.state.collectAsState()
    val inputFocusRequester = remember { FocusRequester() }
    var showLaunchContent by remember { mutableStateOf(false) }
    ChatLaunchInteractionEffects(
        initialComposerFocusReady = initialComposerFocusReady,
        inputFocusRequester = inputFocusRequester,
        onShowLaunchContent = { showLaunchContent = true },
    )


    LocalChatViewportEffects(
        viewModel, selection, viewport, insets, isExpanded, topLevelPresentation, haptics, onSnackbarOffsetChanged,
    )
    ChatNavigationEffects(
        drawerState = drawerState,
        focusManager = focusManager,
        scope = scope,
        motionPolicy = motionPolicy,
        onNavigateBack = onNavigateBack,
        conversationInteraction = conversationInteraction,
        onCollapseComposer = { isExpanded = false },
    )
    LocalAnsweringFeedback(viewModel, topLevelPresentation, hapticsEnabled && chatHapticActive, haptics)
    val sidebarWidthDp by viewModel.settings.appearance.sidebarWidthDp.state.collectAsState()
    CompositionLocalProvider(LocalAgoraHaptics provides haptics) {
        ChatDrawerHost(
            state = drawerState,
            preferredWidth = sidebarWidthDp.dp,
            drawerEnabled = drawerEnabled,
            motionPolicy = motionPolicy,
            onDrawerProgress = { insets.drawerProgress = it },
            drawerContent = { drawerWidth, onRequestClose ->
                ChatDrawerContent(
                    viewModel = viewModel,
                    drawerWidth = drawerWidth,
                    scope = scope,
                    inputFocusRequester = inputFocusRequester,
                    drawerVisible = drawerState.isVisible,
                    onRequestClose = onRequestClose,
                    onSettingsButtonTop = { insets.settingsButtonTopDp = it },
                    onOpenSettings = destinations.onOpenSettings,
                    onOpenTasks = { destinations.onOpenTasks(null) },
                    onOpenRemote = destinations.onOpenRemote,
                    onRequestRename = dialogState::requestRename,
                    onRequestDelete = { conversationId ->
                        if (!viewModel.isConversationDeleteLocked(conversationId)) {
                            dialogState.requestDelete(conversationId)
                        }
                    },
                )
            },
        ) {
            LocalChatFrame(
                selection, viewport, insets, isLoading, amoledEnabled, blurEffectsEnabled, showRail,
                showLaunchContent, onShare = { viewModel.conversationCommands.shareMessages(it) },
                topBar = {
                    ChatTopBar(
                        viewModel = viewModel,
                        dialogState = dialogState,
                        conversationInteraction = conversationInteraction,
                        onNavigationClick = { navigation.indexOpen = true },
                        conversations = displayConversations,
                        totalTokens = contextUsage.estimatedTokenCount,
                        contextTokenBudget = contextUsage.tokenBudget,
                        systemPromptEnabled = !conversationControls.lowContextModeEnabled,
                        onNavigateBack = onNavigateBack,
                        onOpenDrawer = {
                            if (drawerEnabled) {
                                scope.launch { drawerState.toggle(motionPolicy) }
                            }
                        },
                        onForkConversation = { pendingForkRequest = ForkConversationRequest(messageId = null) },
                        onNewChat = {
                            if (!isNewChatMode) {
                                isExpanded = false
                                viewModel.createNewChat()
                                inputFocusRequester.requestFocus()
                            }
                        },
                    )
                },
                messages = {
                    LocalChatMessages(
                        viewModel, selection, viewport, chatContext.projection, customProviders,
                        thoughtExpandedStates, { pendingForkRequest = it }, previews, onFileContentClick,
                        with(density) { insets.barHeightPx.toDp() }, composerSpacerAnimation.outerHeightPx,
                        with(density) { insets.messageToolsInsetPx.toDp() },
                    )
                },
            ) {
                val bottomBarHeight = with(density) { insets.barHeightPx.toDp() }
                // Pending questions and shell confirmations sit above the composer instead of in a
                // dialog, so the conversation stays readable while they wait for an answer.
                ChatConversationToolsOverlay(
                    viewModel = viewModel,
                    conversationId = currentConversationId,
                    autoWrapCodeBlocks = autoWrapCodeBlocks,
                    bottomBarHeight = bottomBarHeight,
                    onHeightChanged = { insets.interactionBarHeightPx = it },
                    onMessageInsetChanged = { insets.messageToolsInsetPx = it },
                )
                MarkdownAudioOverlayHost(hidden = isExpanded)
                LocalChatComposer(
                    viewModel, selection, viewport, insets, dialogState, models, chatContext,
                    ingress, previews, inputFocusRequester, expansion, composerSpacerAnimation,
                )
            }
        }
    }

    ChatAppDialogHost(dialogState, viewModel, haptics, models)
    ChatForkConfirmationHost(pendingForkRequest, viewModel) { pendingForkRequest = null }
}

@Composable
private fun LocalAnsweringFeedback(
    viewModel: ChatViewModel,
    topLevelPresentation: TopLevelPresentation,
    enabled: Boolean,
    haptics: AgoraHaptics,
) {
    val snapshot by viewModel.selection.selectedConversationGenerationSnapshot.collectAsState()
    AnsweringHapticEffect(snapshot, topLevelPresentation, enabled, haptics)
}
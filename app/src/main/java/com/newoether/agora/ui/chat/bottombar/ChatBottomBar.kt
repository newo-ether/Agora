package com.newoether.agora.ui.chat.bottombar

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import com.newoether.agora.model.apiModelName
import com.newoether.agora.model.ContextBudget
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.*
import androidx.compose.material3.Icon
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.model.AttachmentImportState
import com.newoether.agora.ui.common.LocalAgoraHaptics
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.theme.chatCompactWidth
import com.newoether.agora.viewmodel.ConversationComposerController
import com.newoether.agora.viewmodel.ConversationComposerSnapshot
import com.newoether.agora.viewmodel.ConversationComposerSubmissionController
import com.newoether.agora.viewmodel.QueuedSend
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.thinkingCapabilityForSelectedModel
import com.newoether.agora.model.ModelId
import com.newoether.agora.model.OpenAiServiceTiers
import com.newoether.agora.model.ThinkingResolution
import com.newoether.agora.util.Constants
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.modelDisplayName
import com.newoether.agora.data.modelProviderNameShown
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.AgoraExposedDropdownMenu
internal val CHAT_BOTTOM_BAR_OUTER_RADIUS = 28.dp
internal val CHAT_BOTTOM_BAR_OUTER_SHAPE = RoundedCornerShape(CHAT_BOTTOM_BAR_OUTER_RADIUS)
// Non-expanded bar geometry, measured from the bar's outer edge.
// The controls capsule and the send button share one height and sit 10 dp from the start/end and
// bottom edges. They are not concentric with the outer corners: the owner chose larger controls.
// Narrow windows (see CHAT_COMPACT_WIDTH_DP) shrink both to 44 dp.
internal val COMPOSER_CONTROL_HEIGHT
    @Composable get() = if (chatCompactWidth) 44.dp else 48.dp
internal val COMPOSER_CONTROLS_INSET = 10.dp
// The expand icon sits 18 dp from the top and end edges. The expand button's circle is a fade to
// transparent, so only its 20 dp icon is placed, not the circle.
internal val COMPOSER_CORNER_CONTENT_INSET = 18.dp
// The input text starts 18 dp from the start edge and 16 dp from the top, and ends 22 dp above the
// controls.
internal val COMPOSER_TEXT_START_INSET = 18.dp
// Narrow windows (see CHAT_COMPACT_WIDTH_DP) tighten both to 13 dp and 18 dp.
internal val COMPOSER_TEXT_TOP_INSET
    @Composable get() = if (chatCompactWidth) 13.dp else 16.dp
internal val COMPOSER_TEXT_CONTROLS_GAP
    @Composable get() = if (chatCompactWidth) 18.dp else 22.dp
internal val COMPOSER_EXPAND_BUTTON_SIZE = 40.dp
internal val COMPOSER_EXPAND_ICON_SIZE = 20.dp
// The host padding the status rows, attachment previews and expanded collapse button share.
internal val COMPOSER_HOST_SIDE_PADDING = 4.dp
internal val COMPOSER_HOST_TOP_PADDING = 8.dp
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
internal fun ChatBottomBar(
    submissionController: ConversationComposerSubmissionController,
    composerOwnerId: String,
    composerController: ConversationComposerController,
    composerSnapshot: ConversationComposerSnapshot,
    onStopGeneration: () -> Unit = {},
    isLoading: Boolean,
    isCompacting: Boolean = false,
    isSwitching: Boolean = false,
    enabledModels: Set<String>,
    selectedModel: String,
    modelAliases: Map<String, String> = emptyMap(),
    modelProviderNames: Map<String, Boolean> = emptyMap(),
    customProviders: List<CustomProviderConfig> = emptyList(),
    /** User Provider list order; providers outside it (Local) sort after it. */
    providerOrder: List<String> = emptyList(),
    codeExecutionEnabled: Boolean = false,
    googleSearchEnabled: Boolean = false,
    openAiWebSearchAvailable: Boolean = false,
    openAiWebSearchEnabled: Boolean = false,
    thinkingEnabled: Boolean = true,
    thinkingLevel: String = "medium",
    thinkingBudgetEnabled: Boolean = false,
    thinkingBudgetTokens: Int = 4096,
    openAiServiceTierAvailable: Boolean = false,
    openAiServiceTierEnabled: Boolean = false,
    openAiServiceTier: String = "auto",
    webSearchEnabled: Boolean = false,
    shellEnabled: Boolean = false,
    showLowContextMode: Boolean = false,
    lowContextModeEnabled: Boolean = false,
    /** A local model whose chat template cannot express tools; its tool switches are greyed. */
    selectedModelToolIncapable: Boolean = false,
    onCodeExecutionToggle: (Boolean) -> Unit = {},
    onGoogleSearchToggle: (Boolean) -> Unit = {},
    onOpenAiWebSearchToggle: (Boolean) -> Unit = {},
    onThinkingToggle: (Boolean) -> Unit = {},
    onThinkingLevelChange: (String) -> Unit = {},
    onThinkingBudgetEnabledChange: (Boolean) -> Unit = {},
    onThinkingBudgetTokensChange: (Int) -> Unit = {},
    onOpenAiServiceTierToggle: (Boolean) -> Unit = {},
    onOpenAiServiceTierChange: (String) -> Unit = {},
    onWebSearchToggle: (Boolean) -> Unit = {},
    onShellToggle: (Boolean) -> Unit = {},
    onLowContextModeToggle: (Boolean) -> Unit = {},
    onModelSelect: (String) -> Unit,
    onAllMediaClick: ((urls: List<String>, index: Int) -> Unit)? = null,
    onFileContentClick: ((fileName: String, content: String) -> Unit)? = null,
    onPdfPagesClick: ((pages: List<String>, startIndex: Int) -> Unit)? = null,
    onPdfPreviewSelect: ((pages: List<String>, startIndex: Int) -> Unit)? = null,
    pdfViewerSelection: Set<Int> = emptySet(),
    onTogglePdfSelection: ((Int) -> Unit)? = null,
    onInitPdfSelection: ((Set<Int>) -> Unit)? = null,
    fullScreenViewerUrls: List<String>? = null,
    modifier: Modifier = Modifier,
    textFieldState: TextFieldState = rememberSaveable(saver = TextFieldState.Saver) { TextFieldState() },
    composerState: ChatComposerState = rememberChatComposerState(),
    focusRequester: FocusRequester = FocusRequester(),
    onInputFocusChanged: (Boolean) -> Unit = {},
    isExpanded: Boolean = false,
    isExpandAnimating: Boolean = false,
    onCollapse: () -> Unit = {},
    onExpand: () -> Unit = {},
    showWebSearch: Boolean = true,
    showShell: Boolean = true,
    onAdvancedClick: () -> Unit = {},
    onToolsClick: () -> Unit = {},
    compactDefaultModel: String? = null,
    compactDefaultPrompt: String = "",
    compactDefaultRetainCount: Int = 6,
    contextEstimatedTokens: Int = 0,
    contextTokenBudget: Int = ContextBudget.DEFAULT_TOKENS,
    contextCompactThresholdPercent: Int = 90,
    contextCompactEnabled: Boolean = true,
    contextSystemPromptTokens: Int = 0,
    contextToolTokens: Int = 0,
    canCompact: Boolean = false,
    onCompactClick: () -> Unit = {},
    queuedSends: List<QueuedSend> = emptyList(),
    onRemoveQueuedSend: (String) -> Unit = {},
    onSendQueuedNow: () -> Unit = {},
    isStopping: Boolean = false,
    attachmentIngress: ComposerAttachmentIngress? = null,
    voiceChatEntry: ComposerVoiceChatEntry? = null,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val scrollState = rememberScrollState()
    BackHandler(enabled = isExpanded) { onCollapse() }
    val isModelValid = selectedModel.isNotBlank() && enabledModels.contains(selectedModel)
    val modelId = ModelId.parse(selectedModel)
    val thinkingCapability = remember(selectedModel, customProviders, openAiServiceTierAvailable) {
        thinkingCapabilityForSelectedModel(selectedModel, customProviders, responsesApi = openAiServiceTierAvailable)
    }
    val displayedThinking = ThinkingResolution.resolve(
        thinkingCapability,
        thinkingEnabled,
        thinkingLevel,
        thinkingBudgetEnabled,
        thinkingBudgetTokens,
    )
    val displayedThinkingLevel = displayedThinking.effort
        ?: thinkingCapability.nearestEffort(thinkingLevel) ?: thinkingLevel
    val displayedThinkingEnabled = displayedThinking.enabled
    val displayedThinkingBudgetEnabled = displayedThinking.budgetTokens != null
    val displayedThinkingBudgetTokens = displayedThinking.budgetTokens ?: thinkingBudgetTokens
    val availableServiceTiers = OpenAiServiceTiers.availableTiers(
        modelId.modelName,
        officialProvider = modelId.providerName in setOf(Constants.PROVIDER_OPENAI, Constants.PROVIDER_CHATGPT),
    )
    val displayedServiceTier = OpenAiServiceTiers.mappedTier(
        openAiServiceTier,
        modelId.modelName,
        officialProvider = modelId.providerName in setOf(Constants.PROVIDER_OPENAI, Constants.PROVIDER_CHATGPT),
    )
    val submissionState = remember(submissionController, composerOwnerId) {
        submissionController.observeState(composerOwnerId)
    }
    DisposableEffect(submissionController, composerOwnerId) {
        onDispose { submissionController.releaseState(composerOwnerId) }
    }
    val submission by submissionState.collectAsState()
    val composer = composerState
    val context = LocalContext.current
    val haptics = LocalAgoraHaptics.current
    val activityLaunchScope = rememberCoroutineScope()
    suspend fun withOwner(ownerId: String, action: suspend () -> Unit): Boolean {
        if (submissionController.snapshot(ownerId).isFrozen) return false
        composerController.load(ownerId)
        return try {
            if (submissionController.snapshot(ownerId).isFrozen) false else {
                action()
                true
            }
        } finally {
            withContext(NonCancellable) { composerController.release(ownerId) }
        }
    }
    val ingress = attachmentIngress ?: rememberComposerAttachmentIngress(
        composer = composer,
        composerController = composerController,
        submissionController = submissionController,
    )
    fun importUris(ownerId: String, uris: List<Uri>, forcedType: String? = null, emitSuccessHaptic: Boolean = true) {
        ingress.importUris(ownerId, uris, forcedType, emitSuccessHaptic)
    }
    val clipboardImageReceiver = remember(context, composerOwnerId, composer) {
        object : ReceiveContentListener {
            override fun onReceive(transferableContent: TransferableContent): TransferableContent? {
                val imageUris = mutableListOf<Uri>()
                val pastedTexts = mutableListOf<String>()
                val sandboxPaste = composer.acceptsLocalSandboxAttachments()
                val advertisesImages = transferableContent.hasMediaType(MediaType.Image)
                val remaining = transferableContent.consume { item ->
                    val text = item.text?.toString()
                    if (sandboxPaste && text != null &&
                        text.length >= com.newoether.agora.util.SANDBOX_PASTE_MIN_CHARS
                    ) {
                        pastedTexts += text
                        return@consume true
                    }
                    val uri = item.uri ?: return@consume false
                    val resolvedMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
                    val isImage = resolvedMime?.startsWith("image/") == true ||
                        (resolvedMime == null && advertisesImages)
                    if (isImage || sandboxPaste) imageUris += uri
                    isImage || sandboxPaste
                }
                importUris(composerOwnerId, imageUris, if (sandboxPaste) null else "image", emitSuccessHaptic = false)
                if (pastedTexts.isNotEmpty()) {
                    val ownerId = composerOwnerId
                    activityLaunchScope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                        for (text in pastedTexts) {
                            var admitted = false
                            try {
                                withContext(NonCancellable) {
                                    withOwner(ownerId) {
                                        admitted = composerController.importAttachment(
                                            ownerId, com.newoether.agora.util.sandboxPastedAttachment(text),
                                        )
                                    }
                                }
                            } finally {
                                if (!admitted) {
                                    // The clipboard still owns the original. Refuse admission visibly;
                                    // inserting it into the field would silently restore inline sending.
                                    composer.rejectedMessage = context.getString(com.newoether.agora.R.string.attachment_copy_failed_image)
                                }
                            }
                        }
                    }
                }
                return remaining
            }
        }
    }
    val showThinkingSheetState = rememberSaveable { mutableStateOf(false) }
    var showThinkingSheet by showThinkingSheetState
    val showOpenAiServiceTierSheetState = rememberSaveable { mutableStateOf(false) }
    var showOpenAiServiceTierSheet by showOpenAiServiceTierSheetState
    LaunchedEffect(openAiServiceTierAvailable) {
        if (!openAiServiceTierAvailable) showOpenAiServiceTierSheet = false
    }
    val voice = rememberComposerVoice(composerOwnerId, enabled = composerSnapshot.loaded && !submission.isFrozen) {
        textFieldState.insertTranscript(it)
    }
    val latestSnapshot by rememberUpdatedState(composerSnapshot)
    val voiceCanSend = composerSnapshot.loaded && isModelValid && !isSwitching && !isStopping && !submission.isFrozen
    ChatComposerLayout(
        textFieldState = textFieldState,
        focusRequester = focusRequester,
        onInputFocusChanged = onInputFocusChanged,
        isExpanded = isExpanded,
        isExpandAnimating = isExpandAnimating,
        onExpand = onExpand,
        onCollapse = onCollapse,
        modifier = modifier,
        inputModifier = Modifier.contentReceiver(clipboardImageReceiver),
        scrollState = scrollState,
        statusContent = {
            ComposerStatusColumn(
                queuedSends = queuedSends,
                onRemoveQueuedSend = onRemoveQueuedSend,
                modifier = Modifier.zIndex(0f),
            )
        },
        attachmentContent = {
        if (composerSnapshot.attachments.isNotEmpty()) {
            AttachmentPreviewRow(
                attachments = composerSnapshot.attachments,
                editable = !submission.isFrozen,
                onRemove = { id -> activityLaunchScope.launch { withOwner(composerOwnerId) { composerController.remove(composerOwnerId, id) } } },
                onRetry = { id -> activityLaunchScope.launch { withOwner(composerOwnerId) { composerController.retry(composerOwnerId, id) } } },
                onAllMediaClick = onAllMediaClick,
                onFileContentClick = onFileContentClick,
                onPdfPagesClick = onPdfPagesClick,
            )
        }
        },
    ) {
        ComposerVoiceControls(voice = voice, controls = {
            ComposerControlGroup(voice = voice) {
                AttachmentAddMenu(
                    enabled = !submission.isFrozen,
                    onCamera = { ingress.onCamera(composerOwnerId) },
                    onPhotos = { ingress.onPhotos(composerOwnerId) },
                    onVideos = { ingress.onVideos(composerOwnerId) },
                    onFiles = { ingress.onFiles(composerOwnerId) },
                )
                val activeMenuState = remember { mutableStateOf<String?>(null) }
                var activeMenu by activeMenuState
                var lastModelDismissTime by remember { mutableLongStateOf(0L) }
                var lastContextDismissTime by remember { mutableLongStateOf(0L) }
                var lastToolsDismissTime by remember { mutableLongStateOf(0L) }

                val selectedProvider = providerDisplayName(
                    com.newoether.agora.model.ModelId.parse(selectedModel).providerName,
                    customProviders,
                )
                val capabilityControlsEnabled = !lowContextModeEnabled
                val displayText = when {
                    isModelValid -> modelDisplayName(selectedModel, modelAliases, customProviders, modelProviderNameShown(selectedModel, modelProviderNames))
                    enabledModels.isNotEmpty() -> stringResource(R.string.select_model)
                    else -> stringResource(R.string.no_model_selected)
                }
                
                ComposerModelSelector(
                    displayText = displayText,
                    isModelValid = isModelValid,
                    expanded = activeMenu == "model",
                    onClick = {
                        val now = System.currentTimeMillis()
                        if (activeMenu == "model") activeMenu = null
                        else if (now - lastModelDismissTime > 200) activeMenu = "model"
                    },
                    onDismissRequest = {
                        if (activeMenu == "model") {
                            activeMenu = null
                            lastModelDismissTime = System.currentTimeMillis()
                        }
                    },
                ) {
                    if (enabledModels.isEmpty()) {
                        AgoraDropdownMenuItem(
                            text = { Text(stringResource(R.string.models_no_models)) },
                            onClick = {
                                activeMenu = null
                                lastModelDismissTime = 0L // Reset to allow immediate re-open
                            },
                            enabled = false
                        )
                    } else {
                        // Grouped by provider in the user's Provider list order, then
                        // alphabetical. enabledModels is a Set whose iteration order is insertion
                        // order (i.e. whenever each model was enabled), which scrambles providers.
                        val sortedModels = remember(enabledModels, customProviders, providerOrder) {
                            val positions = providerOrder.withIndex().associate { (index, name) -> name to index }
                            enabledModels.sortedWith(
                                compareBy(
                                    {
                                        positions[
                                            providerDisplayName(
                                                com.newoether.agora.model.ModelId.parse(it).providerName,
                                                customProviders,
                                            )
                                        ] ?: Int.MAX_VALUE
                                    },
                                    {
                                        providerDisplayName(
                                            com.newoether.agora.model.ModelId.parse(it).providerName,
                                            customProviders,
                                        ).lowercase()
                                    },
                                    { com.newoether.agora.model.ModelId.parse(it).apiModelName.lowercase() },
                                )
                            )
                        }
                        sortedModels.forEach { model ->
                            ComposerModelMenuItem(
                                displayText = modelDisplayName(model, modelAliases, customProviders, modelProviderNameShown(model, modelProviderNames)),
                                selected = model == selectedModel,
                                onClick = {
                                    haptics.selection()
                                    onModelSelect(model)
                                    activeMenu = null
                                    lastModelDismissTime = 0L
                                }
                            )
                        }
                    }
                }

                ComposerContextIndicator(
                    estimatedTokens = contextEstimatedTokens,
                    tokenBudget = contextTokenBudget,
                    compactThresholdPercent = contextCompactThresholdPercent,
                    compactEnabled = contextCompactEnabled,
                    systemPromptTokens = contextSystemPromptTokens,
                    toolTokens = contextToolTokens,
                    expanded = activeMenu == "context",
                    onClick = {
                        val now = System.currentTimeMillis()
                        if (activeMenu == "context") activeMenu = null
                        else if (now - lastContextDismissTime > 200) activeMenu = "context"
                    },
                    onDismissRequest = {
                        if (activeMenu == "context") {
                            activeMenu = null
                            lastContextDismissTime = System.currentTimeMillis()
                        }
                    },
                )

                ExposedDropdownMenuBox(
                    expanded = activeMenu == "tools",
                    onExpandedChange = { }
                ) {
                    IconButton(
                        onClick = { 
                            val now = System.currentTimeMillis()
                            if (activeMenu == "tools") {
                                activeMenu = null
                            } else if (now - lastToolsDismissTime > 200) {
                                activeMenu = "tools"
                            }
                        }, 
                        modifier = Modifier.size(32.dp).menuAnchor(type = ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = true)
                    ) {
                        Icon(Icons.Rounded.MoreVert, stringResource(R.string.tools), modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    
                    AgoraExposedDropdownMenu(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        expanded = activeMenu == "tools",
                        onDismissRequest = {
                            if (activeMenu == "tools") {
                                activeMenu = null
                                lastToolsDismissTime = System.currentTimeMillis()
                            }
                        },
                        matchAnchorWidth = false,
                    ) {
                        ComposerToolsMenuContent(
                            activeMenuState = activeMenuState,
                            showThinkingSheetState = showThinkingSheetState,
                            showOpenAiServiceTierSheetState = showOpenAiServiceTierSheetState,
                            showLowContextMode = showLowContextMode,
                            lowContextModeEnabled = lowContextModeEnabled,
                            onLowContextModeToggle = onLowContextModeToggle,
                            thinkingEnabled = displayedThinkingEnabled,
                            thinkingLevel = displayedThinking.effort,
                            thinkingBudgetEnabled = displayedThinkingBudgetEnabled,
                            thinkingBudgetTokens = displayedThinkingBudgetTokens,
                            onThinkingToggle = onThinkingToggle,
                            thinkingCanDisable = thinkingCapability.canDisableThinking,
                            selectedProvider = selectedProvider,
                            isModelValid = isModelValid,
                            codeExecutionEnabled = codeExecutionEnabled,
                            onCodeExecutionToggle = onCodeExecutionToggle,
                            googleSearchEnabled = googleSearchEnabled,
                            onGoogleSearchToggle = onGoogleSearchToggle,
                            capabilityControlsEnabled = capabilityControlsEnabled,
                            openAiServiceTierAvailable = openAiServiceTierAvailable,
                            openAiServiceTierEnabled = openAiServiceTierEnabled,
                            openAiServiceTier = displayedServiceTier,
                            onOpenAiServiceTierToggle = onOpenAiServiceTierToggle,
                            deepSeekSearch = com.newoether.agora.data.supportsDeepSeekSearch(modelId.providerName),
                            openAiWebSearchAvailable = openAiWebSearchAvailable,
                            openAiWebSearchEnabled = openAiWebSearchEnabled,
                            onOpenAiWebSearchToggle = onOpenAiWebSearchToggle,
                            showWebSearch = showWebSearch,
                            webSearchEnabled = webSearchEnabled,
                            onWebSearchToggle = onWebSearchToggle,
                            showShell = showShell,
                            shellEnabled = shellEnabled,
                            onShellToggle = onShellToggle,
                            toolControlsEnabled = !selectedModelToolIncapable,
                            canCompact = canCompact,
                            isCompacting = isCompacting,
                            onCompactClick = onCompactClick,
                            onAdvancedClick = onAdvancedClick,
                            onToolsClick = onToolsClick,
                        )
                    }
                }
            }
        }) {
            // While recording, send stops capture, transcribes into the draft and submits it;
            // submit() queues behind a running generation instead of interrupting it. The voice
            // state rides into the same button call so its colours fade instead of snapping.
            ComposerSendButton(
                textFieldState = textFieldState,
                ownerId = composerOwnerId,
                snapshot = composerSnapshot,
                submissionController = submissionController,
                submission = submission,
                isLoading = isLoading,
                isSwitching = isSwitching,
                isStopping = isStopping,
                isModelValid = isModelValid,
                hasQueuedSends = queuedSends.isNotEmpty(),
                onSendQueued = onSendQueuedNow,
                onStopGeneration = onStopGeneration,
                onCollapse = onCollapse,
                voiceAction = voice?.takeIf { it.active }?.let { active ->
                    ComposerVoiceSendAction(
                        isActionable = active.phase == ComposerVoicePhase.RECORDING && voiceCanSend,
                        isBusy = active.sendPending,
                        onClick = {
                            active.finishAndSend {
                                submissionController.submit(
                                    ownerId = composerOwnerId,
                                    text = textFieldState.text.toString(),
                                    attachmentIds = latestSnapshot.attachments.map { it.localId },
                                )
                            }
                        },
                    )
                },
                voiceChatEntry = voiceChatEntry,
            )
        }
    }

    ChatBottomBarOverlayHost(
        showThinkingSheet = showThinkingSheet,
        onDismissThinkingSheet = { showThinkingSheet = false },
        thinkingEnabled = displayedThinkingEnabled,
        thinkingLevel = displayedThinkingLevel,
        thinkingCapability = thinkingCapability,
        thinkingBudgetEnabled = displayedThinkingBudgetEnabled,
        thinkingBudgetTokens = displayedThinkingBudgetTokens,
        onThinkingToggle = onThinkingToggle,
        onThinkingLevelChange = onThinkingLevelChange,
        onThinkingBudgetEnabledChange = onThinkingBudgetEnabledChange,
        onThinkingBudgetTokensChange = onThinkingBudgetTokensChange,
        showOpenAiServiceTierSheet = showOpenAiServiceTierSheet,
        openAiServiceTierAvailable = openAiServiceTierAvailable,
        onDismissOpenAiServiceTierSheet = { showOpenAiServiceTierSheet = false },
        openAiServiceTierEnabled = openAiServiceTierEnabled,
        openAiServiceTier = displayedServiceTier,
        availableServiceTiers = availableServiceTiers,
        onOpenAiServiceTierToggle = onOpenAiServiceTierToggle,
        onOpenAiServiceTierChange = onOpenAiServiceTierChange,
        internalCameraPath = ingress.internalCameraPath,
        internalCameraOwnerId = ingress.internalCameraOwnerId,
        onInternalCameraCleared = ingress.clearInternalCamera,
        composerOwnerId = composerOwnerId,
        composerController = composerController,
        submissionController = submissionController,
        composerSnapshot = composerSnapshot,
        composer = composer,
        pdfViewerSelection = pdfViewerSelection,
        onTogglePdfSelection = onTogglePdfSelection,
        onPdfPreviewSelect = onPdfPreviewSelect,
        onInitPdfSelection = onInitPdfSelection,
        fullScreenViewerUrls = fullScreenViewerUrls,
        includeAttachmentOverlays = attachmentIngress == null,
    )

}

package com.newoether.agora

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.newoether.agora.data.SettingsManager
import com.newoether.agora.service.AgoraForegroundService
import com.newoether.agora.service.AppForegroundTracker
import com.newoether.agora.ui.chat.ChatApp
import com.newoether.agora.ui.chat.ChatDestinations
import com.newoether.agora.ui.chat.ChatIngress
import com.newoether.agora.ui.chat.bottombar.ComposerPreviews
import com.newoether.agora.ui.chat.message.LocalShellMarkdownMedia
import androidx.compose.runtime.CompositionLocalProvider
import com.newoether.agora.ui.onboarding.WelcomeScreen
import com.newoether.agora.ui.settings.SettingsScreen
import com.newoether.agora.ui.tasks.TaskEditorSessionViewModel
import com.newoether.agora.ui.tasks.TaskHistoryPreviewPhase
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.theme.MainActivityTheme
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.unit.Dp

class MainActivity : ComponentActivity() {

    private val notificationConversationId = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val processTextInbox = ProcessTextInbox()
    private val shareInbox = ShareInbox()

    companion object {
        const val EXTRA_CONVERSATION_ID = "com.newoether.agora.extra.CONVERSATION_ID"
        const val EXTRA_SCREENSHOT_DESTINATION = "com.newoether.agora.extra.SCREENSHOT_DESTINATION"
    }

    private val language = ActivityLanguage()

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(language.attach(newBase))

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        var startupReady = false
        splashScreen.setKeepOnScreenCondition { !startupReady && !isDestroyed && !isFinishing }
        super.onCreate(savedInstanceState)
        val restoredProcessText = savedStateRegistry.consumeRestoredStateForKey(ProcessTextInbox.SAVED_STATE_KEY)
        processTextInbox.restore(restoredProcessText)
        savedStateRegistry.registerSavedStateProvider(ProcessTextInbox.SAVED_STATE_KEY, processTextInbox::save)
        if (restoredProcessText == null) processTextInbox.receive(intent)
        val restoredShare = savedStateRegistry.consumeRestoredStateForKey(ShareInbox.SAVED_STATE_KEY)
        shareInbox.restore(restoredShare)
        savedStateRegistry.registerSavedStateProvider(ShareInbox.SAVED_STATE_KEY, shareInbox::save)
        if (restoredShare == null) receiveShare(intent)
        handleNavigationIntent(intent)

        com.newoether.agora.util.DebugLog.init(this)

        val settingsManager = SettingsManager(applicationContext)
        val agoraApplication = application as AgoraApplication
        lifecycleScope.launch {
            val container = agoraApplication.awaitContainer() ?: return@launch
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                com.newoether.agora.remote.RemoteMonitorBinding.observe(
                    applicationContext, container.settingsRepository, container.remoteConnections,
                )
            }
        }
        lifecycleScope.launch {
            if (language.needsReattach(applicationContext, settingsManager.application.appLanguage)) {
                startupReady = true
                language.reattachAfterDraw(this@MainActivity)
                return@launch
            }
            val databaseStartupState = agoraApplication.awaitDatabaseStartup()
            val needsErrorDialog = databaseStartupState is DatabaseStartupState.Blocked
            withContext(Dispatchers.IO) {
                intent?.getStringExtra(EXTRA_SCREENSHOT_DESTINATION)?.let { destination ->
                    runCatching {
                        Class.forName("com.newoether.agora.screenshot.ScreenshotFixture")
                            .getMethod("seed", AgoraApplication::class.java, String::class.java)
                            .invoke(null, agoraApplication, destination)
                    }.onFailure { error ->
                        if (error !is ClassNotFoundException) {
                            com.newoether.agora.util.DebugLog.e(
                                "MainActivity",
                                "Screenshot fixture failed",
                                error,
                            )
                        }
                    }
                }
                runCatching {
                    settingsManager.initializeFirstInstallDefaults(
                        locale = java.util.Locale.getDefault()
                    )
                }.onFailure { error ->
                    com.newoether.agora.util.DebugLog.e(
                        "MainActivity",
                        "First-install settings initialization failed",
                        error,
                    )
                }
            }

            enableEdgeToEdge()
            // Remove navigation bar scrim so it blends with app content
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            setContent {
                MainActivityTheme(settingsManager, window) { isDark, fontPreference, customFontPath ->
                val activity = LocalActivity.current

                if (needsErrorDialog) {
                    val databaseScope = rememberCoroutineScope()
                    var clearingDatabase by remember { mutableStateOf(false) }
                    AlertDialog(
                        onDismissRequest = { activity?.finish() },
                        title = { Text(stringResource(R.string.database_incompatible), fontWeight = FontWeight.Bold) },
                        text = { Text(stringResource(R.string.database_incompatible_desc)) },
                        dismissButton = {
                            TextButton(onClick = { activity?.finish() }) { Text(stringResource(R.string.quit)) }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    if (!clearingDatabase) {
                                        clearingDatabase = true
                                        databaseScope.launch {
                                            val cleared = agoraApplication.clearIncompatibleDatabase()
                                            if (cleared) {
                                                activity?.recreate()
                                            } else {
                                                clearingDatabase = false
                                            }
                                        }
                                    }
                                },
                                enabled = !clearingDatabase,
                            ) { Text(stringResource(R.string.clear_database)) }
                        }
                    )
                } else {
                    var showOnboarding by remember { mutableStateOf<Boolean?>(null) }
                    val onboardingScope = rememberCoroutineScope()

                    LaunchedEffect(Unit) {
                        showOnboarding = !settingsManager.application.onboardingCompleted.first()
                    }

                    // Create ViewModel via the process-scoped DI container (owned by AgoraApplication),
                    // so the same shared singletons back both the UI and background task execution.
                    val container = agoraApplication.requireContainer()
                    // The WebUI mirrors the app's resolved colors and font.
                    com.newoether.agora.webui.PublishWebUiTheme(container.webUi, fontPreference, customFontPath)
                    val factory = remember { container.chatViewModelFactory() }
                    val viewModel: ChatViewModel = viewModel(factory = factory)

                    var saveFailed by remember { mutableStateOf(false) }
                    val finishWelcome: () -> Unit = {
                        saveFailed = false
                        onboardingScope.launch {
                            try {
                                settingsManager.application.saveOnboardingCompleted(true)
                                showOnboarding = false
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                saveFailed = true
                            }
                        }
                    }
                    if (saveFailed) {
                        AlertDialog(
                            onDismissRequest = { activity?.finish() },
                            text = { Text(stringResource(R.string.onboarding_save_failed)) },
                            confirmButton = {
                                TextButton(onClick = finishWelcome) { Text(stringResource(R.string.retry)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { activity?.finish() }) { Text(stringResource(R.string.quit)) }
                            },
                        )
                    }
                    BackupRecoveryNotice(container.autoBackupManager)
                    when (showOnboarding) {
                        null -> { /* loading — splash screen covers this */ }
                        true -> {
                            WelcomeScreen(
                                onComplete = finishWelcome,
                                isDarkTheme = isDark,
                                viewModel = viewModel
                            )
                        }
                        false -> {
                            val processTextRequests by processTextInbox.requests.collectAsState()
                            val shareRequests by shareInbox.requests.collectAsState()
                            MainNavigation(
                                viewModel = viewModel,
                                settingsManager = settingsManager,
                                notificationConversationId = notificationConversationId,
                                onNotificationConversationConsumed = { expectedId ->
                                    consumeNotificationTarget(notificationConversationId, expectedId)
                                },
                                screenshotDestination = intent?.getStringExtra(EXTRA_SCREENSHOT_DESTINATION),
                                processTextRequest = processTextRequests.firstOrNull(),
                                onProcessTextConsumed = processTextInbox::consume,
                                shareRequest = shareRequests.firstOrNull(),
                                onShareConsumed = shareInbox::consume,
                            )
                        }
                    }
                }
                }
            }
            startupReady = true
        }
    }

    override fun onResume() {
        super.onResume()
        AppForegroundTracker.setInForeground(true)
        // A foreground service may only start from the foreground; restore an enabled WebUI here.
        lifecycleScope.launch {
            (application as AgoraApplication).awaitContainer()?.webUi?.startIfEnabled()
        }
    }

    override fun onPause() {
        super.onPause()
        AppForegroundTracker.setInForeground(false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        processTextInbox.receive(intent)
        receiveShare(intent)
        handleNavigationIntent(intent)
    }

    /**
     * The share trampoline already copied the sender's streams into app cache, so the forwarded
     * payload is safe to hold across activity recreation.
     */
    private fun receiveShare(intent: Intent?) {
        val raw = intent?.getStringExtra(EXTRA_SHARE_REQUEST) ?: return
        intent.removeExtra(EXTRA_SHARE_REQUEST)
        shareInbox.enqueue(shareRequestFromJson(raw) ?: return)
    }

    private fun handleNavigationIntent(intent: Intent?) {
        notificationConversationId.value = intent?.getStringExtra(EXTRA_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
            ?: intent?.data?.takeIf { uri ->
                uri.scheme == "agora" && uri.host == "conversation"
            }?.lastPathSegment?.takeIf { it.isNotBlank() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainNavigation(
    viewModel: ChatViewModel,
    settingsManager: SettingsManager,
    notificationConversationId: kotlinx.coroutines.flow.StateFlow<String?>,
    onNotificationConversationConsumed: (String) -> Unit,
    screenshotDestination: String? = null,
    processTextRequest: ProcessTextRequest? = null,
    onProcessTextConsumed: (String) -> Unit = {},
    shareRequest: ShareRequest? = null,
    onShareConsumed: (String) -> Unit = {},
) {
    val initialComposerFocusReady = rememberInitialComposerFocusReady(screenshotDestination)
    var showSettings by rememberSaveable {
        mutableStateOf(screenshotDestination?.startsWith("settings") == true)
    }
    var showScreenshotSettings by rememberSaveable(screenshotDestination) {
        mutableStateOf(screenshotDestination?.startsWith("settings") == true)
    }
    LaunchedEffect(screenshotDestination) {
        if (screenshotDestination?.startsWith("settings") == true) {
            showSettings = true
            showScreenshotSettings = true
        }
    }
    var showTasks by rememberSaveable { mutableStateOf(false) }
    var remoteTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var showRemote by rememberSaveable { mutableStateOf(false) }
    val topLevelPresentation = remember {
        TopLevelPresentationState(
            initialOwner = when {
                showRemote -> TopLevelPresentation.REMOTE
                showTasks -> TopLevelPresentation.TASKS
                showSettings -> TopLevelPresentation.SETTINGS
                else -> TopLevelPresentation.CHAT
            },
            onOwnerChanged = { owner ->
                AppForegroundTracker.setChatPresented(owner == TopLevelPresentation.CHAT)
            },
        )
    }
    val tasksListState = rememberLazyListState()
    val taskEditorSession: TaskEditorSessionViewModel = viewModel()
    var taskToOpen by remember { mutableStateOf<String?>(null) }
    val taskHistoryPreview = taskEditorSession.historyPreview
    val currentConversationId by viewModel.selection.currentConversationId.collectAsState()
    val selectedConversation by viewModel.currentConversation.collectAsState()
    val subagentParentId = selectedConversation?.takeIf { it.id == currentConversationId }?.parentConversationId
    val isNewChatMode by viewModel.selection.isNewChatMode.collectAsState()
    val isConversationSwitching by viewModel.selection.isSwitching.collectAsState()
    com.newoether.agora.ui.tasks.TaskHistoryDestinationEffect(
        editorSession = taskEditorSession,
        currentConversationId = currentConversationId,
        isNewChatMode = isNewChatMode,
        isSwitching = isConversationSwitching,
    )
    fun closeDestinations() {
        showSettings = false
        showRemote = false
        showTasks = false
        taskToOpen = null
        taskEditorSession.clear()
    }

    MainNotificationEffect(
        notificationConversationId, onNotificationConversationConsumed,
        onRemote = { id ->
            topLevelPresentation.presentRemoteFromNotification()
            showSettings = false
            showTasks = false
            showRemote = true
            remoteTarget = id
        },
        onLocal = { id ->
            closeDestinations()
            viewModel.selectConversation(id)
        },
    )
    val previews = remember { MainPreviewSession() }
    // Selected text and shares always start their own conversation, never the one already open.
    val presentIngressConversation: () -> Unit = {
        viewModel.createNewChat()
        closeDestinations()
        viewModel.mediaPreview.clear()
        previews.clear()
        topLevelPresentation.present(TopLevelPresentation.CHAT)
    }
    LaunchedEffect(processTextRequest?.id) {
        if (processTextRequest != null) presentIngressConversation()
    }
    LaunchedEffect(shareRequest?.id) {
        // A rejected-only share has nothing to attach; the composer reports it in place.
        if (shareRequest?.hasContent == true) presentIngressConversation()
    }
    val textPreviewOpen = viewModel.mediaPreview.fileContent.collectAsState().value != null
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarVersionState = remember { mutableIntStateOf(0) }
    val snackbarVersion by snackbarVersionState
    val chatSnackbarOffset = remember { mutableStateOf(0.dp) }
    // The Remote conversation reports its composer height through the same effect as chat;
    // other Remote pages keep the nav-bar-inset-only placement (null resets on leave).
    val remoteSnackbarOffset = remember { mutableStateOf<androidx.compose.ui.unit.Dp?>(null) }
    val focusManager = LocalFocusManager.current
    val openMediaPreview: (List<String>, Int) -> Unit = { urls, index ->
        focusManager.clearFocus()
        previews.open(urls, index)
        topLevelPresentation.present(TopLevelPresentation.MEDIA_PREVIEW)
    }
    MainApplicationDialogs(
        viewModel = viewModel,
        settingsManager = settingsManager,
        snackbarHostState = snackbarHostState,
        snackbarVersionState = snackbarVersionState,
    )
    MainSnackbarEffects(viewModel, snackbarHostState, snackbarVersionState)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            MainChatHost(
                viewModel, initialComposerFocusReady,
                ingress = ChatIngress(processTextRequest, onProcessTextConsumed, shareRequest, onShareConsumed),
                destinations = ChatDestinations(
                    onNavigateBack = subagentParentId?.takeIf { !isNewChatMode }?.let { parent ->
                        { viewModel.selectConversation(parent); Unit }
                    } ?: taskHistoryPreview.backTaskId(currentConversationId, isNewChatMode)
                        ?.let { taskId ->
                            {
                                taskToOpen = taskId
                                restoreTaskOrigin(taskEditorSession, viewModel)
                                topLevelPresentation.present(TopLevelPresentation.TASKS)
                                showTasks = true
                            }
                        },
                    drawerEnabled = taskHistoryPreview.backTaskId(currentConversationId, isNewChatMode) == null,
                    onOpenSettings = {
                        topLevelPresentation.present(TopLevelPresentation.SETTINGS)
                        showSettings = true
                    },
                    onOpenRemote = {
                        topLevelPresentation.present(TopLevelPresentation.REMOTE)
                        showRemote = true
                    },
                    onOpenTasks = { taskId ->
                        taskToOpen = taskId
                        topLevelPresentation.present(TopLevelPresentation.TASKS)
                        showTasks = true
                    },
                ),
                screenshotDestination = screenshotDestination,
                session = previews,
                topLevelPresentation = topLevelPresentation,
                openMediaPreview = openMediaPreview,
                onSnackbarOffsetChanged = { chatSnackbarOffset.value = it },
            )

            CompositionLocalProvider(com.newoether.agora.ui.chat.bottombar.LocalSpeechInput provides viewModel.speechInput) {
                com.newoether.agora.ui.remote.RemoteOverlay(
                    visible = showRemote, settings = viewModel.settings,
                    target = remoteTarget, consumeTarget = { remoteTarget = null },
                    hapticsActive = topLevelPresentation.owner == TopLevelPresentation.REMOTE,
                    onDismiss = { showRemote = false; remoteTarget = null },
                    onExitFinished = { topLevelPresentation.release(TopLevelPresentation.REMOTE) },
                    onMessage = viewModel::emitSnackbar,
                    onMediaClick = openMediaPreview,
                    onSnackbarOffsetChanged = { remoteSnackbarOffset.value = it },
                )
            }

            CompositionLocalProvider(com.newoether.agora.ui.settings.LocalOpenRemoteDevices provides {
                showSettings = false
                topLevelPresentation.present(TopLevelPresentation.REMOTE)
                showRemote = true
            }) {
                MainSettingsOverlay(
                    viewModel, showSettings, showScreenshotSettings, screenshotDestination, topLevelPresentation,
                    dismissSettings = { showSettings = false },
                    dismissScreenshot = { showScreenshotSettings = false },
                )
            }
            MainTaskOverlay(
                viewModel, showTasks, tasksListState, taskEditorSession, taskToOpen,
                currentConversationId, isNewChatMode, topLevelPresentation,
                onInitialTaskHandled = { taskToOpen = null },
                hideTasks = { showTasks = false },
            )
            MainPreviewWindows(viewModel, previews, topLevelPresentation)
            MainSnackbarHost(
                snackbarHostState, snackbarVersion, showRemote,
                aboveNavigationBar = showSettings || previews.target != null || textPreviewOpen || showTasks,
                chatSnackbarOffset = chatSnackbarOffset,
                remoteSnackbarOffset = remoteSnackbarOffset,
            )
        }
    }
}

@Composable
private fun rememberInitialComposerFocusReady(screenshotDestination: String?): Boolean {
    val appContext = LocalContext.current.applicationContext
    val shouldRequestNotificationPermission =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    var initialComposerFocusReady by remember {
        mutableStateOf(screenshotDestination == null && !shouldRequestNotificationPermission)
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        com.newoether.agora.remote.RemoteMonitorBinding.permissionChanged()
        initialComposerFocusReady = true
    }
    LaunchedEffect(Unit) {
        AgoraForegroundService.createChannels(appContext)
        if (shouldRequestNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    return initialComposerFocusReady
}

@Composable
private fun MainNotificationEffect(
    notificationConversationId: kotlinx.coroutines.flow.StateFlow<String?>,
    onNotificationConversationConsumed: (String) -> Unit,
    onRemote: (String) -> Unit,
    onLocal: (String) -> Unit,
) {
    val appContext = LocalContext.current.applicationContext
    val notificationTarget by notificationConversationId.collectAsState()
    LaunchedEffect(notificationTarget) {
        val id = notificationTarget ?: return@LaunchedEffect
        try {
            if (id.startsWith(com.newoether.agora.remote.REMOTE_TARGET)) {
                onRemote(id)
                return@LaunchedEffect
            }
            val exists = withContext(Dispatchers.IO) {
                (appContext as AgoraApplication).requireContainer().conversationRepository
                    .getConversation(id) != null
            }
            if (exists) onLocal(id)
        } finally {
            // A newer notification may have replaced [id] while this effect was suspended.
            // Only consume the event this effect actually handled.
            onNotificationConversationConsumed(id)
        }
    }
}

@Composable
private fun MainSettingsOverlay(
    viewModel: ChatViewModel,
    showSettings: Boolean,
    showScreenshotSettings: Boolean,
    screenshotDestination: String?,
    topLevelPresentation: TopLevelPresentationState,
    dismissSettings: () -> Unit,
    dismissScreenshot: () -> Unit,
) {
    SettingsOverlayHost(
        visible = showSettings && screenshotDestination?.startsWith("settings") != true,
        onDismiss = { dismissSettings() },
        onExitFinished = {
            topLevelPresentation.release(TopLevelPresentation.SETTINGS)
        },
    ) {
        SettingsScreen(
            viewModel = viewModel,
            onBack = {
                dismissSettings()
            },
            initialCategory = screenshotDestination
                ?.substringAfter("settings:", "")
                ?.ifBlank { null },
        )
    }

    if (showScreenshotSettings && screenshotDestination?.startsWith("settings") == true) {
        Surface(
            modifier = Modifier.fillMaxSize().zIndex(2f),
            color = MaterialTheme.colorScheme.background,
        ) {
            SettingsScreen(
                viewModel = viewModel,
                onBack = { dismissScreenshot() },
                initialCategory = screenshotDestination
                    .substringAfter("settings:", "")
                    .ifBlank { null },
            )
        }
    }
}

@Composable
private fun MainTaskOverlay(
    viewModel: ChatViewModel,
    showTasks: Boolean,
    tasksListState: LazyListState,
    taskEditorSession: TaskEditorSessionViewModel,
    taskToOpen: String?,
    currentConversationId: String?,
    isNewChatMode: Boolean,
    topLevelPresentation: TopLevelPresentationState,
    onInitialTaskHandled: () -> Unit,
    hideTasks: () -> Unit,
) {
    SettingsOverlayHost(
        visible = showTasks,
        onDismiss = {
            taskEditorSession.clear()
            hideTasks()
        },
        onExitFinished = {
            topLevelPresentation.release(TopLevelPresentation.TASKS)
        },
        onEnterFinished = {
            val preview = taskEditorSession.historyPreview
            if (preview.phase == TaskHistoryPreviewPhase.RETURNING) {
                taskEditorSession.markHistoryReturnOverlayCovered(preview.generation)
            }
        },
    ) {
        com.newoether.agora.ui.tasks.TasksScreen(
            viewModel = viewModel,
            editorSession = taskEditorSession,
            taskListState = tasksListState,
            backHandlingEnabled = showTasks,
            initialTaskId = taskToOpen,
            onInitialTaskHandled = onInitialTaskHandled,
            onBack = {
                taskEditorSession.clear()
                hideTasks()
            },
            onOpenConversation = { conversationId ->
                taskEditorSession.openHistory(
                    previewConversationId = conversationId,
                    currentConversationId = currentConversationId,
                    isNewChatMode = isNewChatMode,
                )
                hideTasks()
                viewModel.selectConversation(conversationId)
            }
        )
    }
}

@Composable
private fun MainChatHost(
    viewModel: ChatViewModel,
    initialComposerFocusReady: Boolean,
    ingress: ChatIngress,
    destinations: ChatDestinations,
    screenshotDestination: String?,
    session: MainPreviewSession,
    topLevelPresentation: TopLevelPresentationState,
    openMediaPreview: (List<String>, Int) -> Unit,
    onSnackbarOffsetChanged: (Dp) -> Unit,
) {
    val focusManager = LocalFocusManager.current

    fun openPdf(pages: List<String>, index: Int, fromDialog: Boolean) {
        focusManager.clearFocus()
        viewModel.mediaPreview.showPdf(pages, index)
        session.open(pages, index, fromDialog)
        topLevelPresentation.present(TopLevelPresentation.MEDIA_PREVIEW)
    }

    // Only native chat resolves shell:// Markdown images; Remote stays outside this provider.
    CompositionLocalProvider(
        LocalShellMarkdownMedia provides viewModel.shellMarkdownMedia,
        LocalSnackbarMessage provides { message -> viewModel.emitSnackbar(message) },
        com.newoether.agora.ui.chat.bottombar.LocalSpeechInput provides viewModel.speechInput,
        com.newoether.agora.viewmodel.LocalSpeechOutput provides viewModel.speechOutput,
        com.newoether.agora.viewmodel.LocalVoiceChat provides viewModel.voiceChat,
    ) {
        ChatApp(
            viewModel = viewModel,
            initialComposerFocusReady = initialComposerFocusReady,
            ingress = ingress,
            destinations = destinations,
            openDrawerOnStart = screenshotDestination == "drawer",
            initialScrollToTop = screenshotDestination == "chat",
            onFileContentClick = { name, content ->
                focusManager.clearFocus()
                topLevelPresentation.present(TopLevelPresentation.TEXT_PREVIEW)
                viewModel.mediaPreview.showFile(name, content)
            },
            previews = ComposerPreviews(
                media = openMediaPreview, file = viewModel.mediaPreview::showFile,
                pdf = { pages, index -> openPdf(pages, index, false) },
                previewPage = { pages, index -> openPdf(pages, index, true) },
                pdfSelection = session.pdfViewerSelection,
                togglePage = session::toggle,
                initializeSelection = { session.pdfViewerSelection = it },
                fullScreenUrls = session.target?.urls,
            ),
            topLevelPresentation = topLevelPresentation.owner,
            onSnackbarOffsetChanged = onSnackbarOffsetChanged,
        )
    }
}

internal fun consumeNotificationTarget(
    target: kotlinx.coroutines.flow.MutableStateFlow<String?>,
    expectedId: String,
): Boolean = target.compareAndSet(expectedId, null)

private fun restoreTaskOrigin(taskEditorSession: TaskEditorSessionViewModel, viewModel: ChatViewModel) {
    taskEditorSession.requestHistoryReturn()
    taskEditorSession.beginHistoryReturnRestore { restore, onRestoreFailure ->
        if (restore.originWasNewChat) {
            viewModel.restoreNewChatDestination(onRestoreFailure)
        } else {
            restore.originConversationId?.let { origin ->
                viewModel.restoreConversationDestination(origin, onRestoreFailure)
            }
        }
    }
}

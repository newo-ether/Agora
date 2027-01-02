package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.ui.platform.LocalContext
import com.newoether.agora.AgoraApplication
import com.newoether.agora.PHONE_USE_SUPPORTED
import com.newoether.agora.api.LlmProvider
import com.newoether.agora.data.BUILT_IN_REMOTE_PROVIDERS
import com.newoether.agora.data.repository.LocalModelSettings
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.sync.PeerSyncService
import com.newoether.agora.viewmodel.CustomModelConfigurationController
import com.newoether.agora.viewmodel.SshHostKeyVerifier
import com.newoether.agora.viewmodel.RemoteEmbeddingConnectionTester
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import com.newoether.agora.R
import com.newoether.agora.phone.PhoneUseIcon
import com.newoether.agora.ui.icons.SyncDesktopIcon
import com.newoether.agora.ui.icons.VoiceWaveformIcon
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.chat.PeerRecordSheet
import com.newoether.agora.ui.settings.datacontrol.SettingsDataControlPage
import com.newoether.agora.viewmodel.ChatViewModel

/** When true, [SettingsGroup] inside a [SettingsGroupColumn] suppresses its own bottom padding
 *  (spacing is handled by the column's [Arrangement.spacedBy] instead). */
val LocalSettingsGroupSpacing = staticCompositionLocalOf { false }
internal val LocalSettingsPaneBackButtonVisible = staticCompositionLocalOf { true }

@Composable
internal fun SettingsSecondaryPane(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalSettingsPaneBackButtonVisible provides true, content = content)
}

/** Settings page content container: uniform 24dp spacing between groups (and any other elements),
 *  with zero trailing after the last element. */
@Composable
fun SettingsGroupColumn(
    modifier: Modifier = Modifier,
    spacing: Dp = 24.dp,
    content: @Composable ColumnScope.() -> Unit
) {
    CompositionLocalProvider(LocalSettingsGroupSpacing provides true) {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
            content = content
        )
    }
}

@Composable
fun SettingsGroup(
    title: String,
    modifier: Modifier = Modifier,
    bottomPadding: androidx.compose.ui.unit.Dp = 24.dp,
    items: List<@Composable () -> Unit>
) {
    val effectiveBottom = if (LocalSettingsGroupSpacing.current) 0.dp else bottomPadding
    Column(modifier = modifier.fillMaxWidth().padding(bottom = effectiveBottom)) {
        SettingsGroupLabel(title)
        Column(modifier = Modifier.fillMaxWidth()) {
            items.forEachIndexed { index, item ->
                SettingsGroupRow(index, items.size, item)
            }
        }
    }
}

@Composable
internal fun SettingsGroupRow(index: Int, count: Int, content: @Composable () -> Unit) {
    Surface(
        shape = settingsGroupRowShape(index, count),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth().padding(top = if (index > 0) 2.dp else 0.dp),
        content = content,
    )
}

/** Group heading above a list of [SettingsGroup] rows. */
@Composable
internal fun SettingsGroupLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
    )
}

/** Corner shape of row [index] in a group of [count] rows, for lists that place the rows themselves
 *  into a LazyColumn instead of handing the whole group to [SettingsGroup]. */
internal fun settingsGroupRowShape(index: Int, count: Int): Shape = when {
    count == 1 -> RoundedCornerShape(24.dp)
    index == 0 -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 5.dp, bottomEnd = 5.dp)
    index == count - 1 -> RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
    else -> RoundedCornerShape(5.dp)
}

// Columns propagate the first heading center, including when they hold several labeled fields.
private val HeadingCenter = HorizontalAlignmentLine(::minOf)
private val HeadingTop = HorizontalAlignmentLine(::minOf)

internal fun Modifier.settingsHeading() = layout { measurable, constraints ->
    val heading = measurable.measure(constraints)
    layout(heading.width, heading.height, mapOf(HeadingTop to 0, HeadingCenter to heading.height / 2)) {
        heading.placeRelative(0, 0)
    }
}

// A tall action already leaves space above its centered label. Count that space once.
private fun Modifier.settingsHeadingInset() = layout { measurable, constraints ->
    val row = measurable.measure(constraints)
    val innerTop = row[HeadingTop].takeUnless { it == AlignmentLine.Unspecified } ?: 0
    val inset = (16.dp.roundToPx() - innerTop).coerceAtLeast(4.dp.roundToPx())
    layout(row.width, constraints.constrainHeight(row.height + inset)) {
        row.placeRelative(0, inset)
    }
}

/** Shared body for a [SettingsGroup] item with a primary-tinted leading icon and content column. */
@Composable
fun SettingsIconContent(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val iconSize = 24.dp
    val iconCenter = with(LocalDensity.current) { iconSize.roundToPx() / 2 }
    Column(modifier = modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
        Row(modifier = Modifier.fillMaxWidth().settingsHeadingInset()) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(iconSize).alignBy { it.measuredHeight / 2 }
                    .testTag("settings-leading-icon"),
            )
            Spacer(Modifier.width(16.dp))
            Column(
                modifier = Modifier.weight(1f).alignBy {
                    val center = it[HeadingCenter]
                    if (center == AlignmentLine.Unspecified) iconCenter else center
                },
                content = content,
            )
        }
    }
}

/** SettingsItem side padding for rows using sheetOptionClickable: 16dp less the 8dp sheet inset. */
internal val SETTINGS_ITEM_SHEET_PADDING = 16.dp - com.newoether.agora.ui.components.SHEET_OPTION_INSET

@Composable
fun SettingsItem(
    modifier: Modifier = Modifier,
    headlineContent: @Composable () -> Unit,
    supportingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    leadingSpacing: Dp = 16.dp,
    startPadding: Dp = 16.dp,
    endPadding: Dp = 16.dp,
    bottomPadding: Dp? = null,
) {
    val verticalPadding = if (supportingContent == null) 12.dp else 16.dp
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = startPadding,
                end = endPadding,
                top = verticalPadding,
                bottom = bottomPadding ?: verticalPadding,
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leadingContent != null) {
            CompositionLocalProvider(
                LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant
            ) {
                leadingContent()
            }
            Spacer(modifier = Modifier.width(leadingSpacing))
        }
        Column(modifier = Modifier.weight(1f)) {
            CompositionLocalProvider(
                LocalTextStyle provides MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                LocalContentColor provides MaterialTheme.colorScheme.onSurface
            ) {
                headlineContent()
            }
            if (supportingContent != null) {
                Spacer(modifier = Modifier.height(3.dp))
                CompositionLocalProvider(
                    LocalTextStyle provides MaterialTheme.typography.bodyMedium,
                    LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    supportingContent()
                }
            }
        }
        if (trailingContent != null) {
            Spacer(modifier = Modifier.width(16.dp))
            trailingContent()
        }
    }
}

/**
 * Canonical centered add action for settings groups.
 *
 * Keep this aligned with the settings row contract instead of recreating its
 * dimensions in individual pages.
 */
@Composable
fun SettingsAddItem(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val contentColor = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = contentColor,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                color = contentColor,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

internal data class SettingsCategory(
    val key: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    val icon: ImageVector? = null,
    @param:DrawableRes val iconRes: Int? = null,
)

internal data class SettingsGroupData(
    val titleRes: Int? = null,
    val items: List<SettingsCategory>
)

internal val baseSettingsGroups = listOf(
    SettingsGroupData(titleRes = R.string.settings_group_services, items = listOf(
        SettingsCategory("provider", R.string.settings_provider, R.string.settings_provider_desc, Icons.Rounded.Api),
        SettingsCategory("models", R.string.settings_models, R.string.settings_models_desc, Icons.Rounded.Layers),
    )),
    SettingsGroupData(titleRes = R.string.settings_group_responses, items = listOf(
        SettingsCategory("prompts", R.string.settings_prompts, R.string.settings_prompts_desc, Icons.Rounded.Psychology),
        SettingsCategory("generation", R.string.settings_generation, R.string.settings_generation_desc, Icons.Rounded.Tune),
        SettingsCategory("context", R.string.context_title, R.string.context_desc, Icons.Rounded.Memory),
        SettingsCategory("titlegen", R.string.settings_title_gen, R.string.settings_title_gen_desc, Icons.Rounded.Edit),
        SettingsCategory("notifications", R.string.settings_notifications, R.string.settings_notifications_desc, Icons.Rounded.Notifications),
    )),
    SettingsGroupData(titleRes = R.string.settings_group_multimodal, items = listOf(
        SettingsCategory("transcription", R.string.settings_transcription, R.string.settings_transcription_desc, Icons.Rounded.ImageSearch),
        SettingsCategory("imagegen", R.string.settings_image_gen, R.string.settings_image_gen_desc, Icons.Rounded.AddPhotoAlternate),
        SettingsCategory("voice", R.string.settings_voice, R.string.settings_voice_desc, VoiceWaveformIcon),
    )),
    SettingsGroupData(titleRes = R.string.settings_group_tools, items = listOf(
        SettingsCategory("websearch", R.string.settings_web_search, R.string.settings_web_search_desc, Icons.Rounded.Language),
        SettingsCategory("search", R.string.search_title, R.string.search_desc, Icons.Rounded.Search),
        SettingsCategory("shell", R.string.shell_title, R.string.shell_desc, Icons.Rounded.Terminal),
        SettingsCategory(
            "mcp",
            R.string.mcp_title,
            R.string.mcp_desc,
            iconRes = R.drawable.ic_mcp,
        ),
        SettingsCategory("phoneuse", R.string.phone_title, R.string.phone_description, PhoneUseIcon),
        SettingsCategory("automation", R.string.settings_automation, R.string.settings_automation_desc, Icons.Rounded.Repeat),
        SettingsCategory("todo", R.string.settings_todo, R.string.settings_todo_desc, Icons.Rounded.Checklist),
        SettingsCategory("subagents", R.string.settings_subagents, R.string.settings_subagents_desc, Icons.Rounded.AccountTree),
        SettingsCategory("interaction", R.string.settings_interaction, R.string.settings_interaction_desc, Icons.Rounded.QuestionAnswer),
    )),
    SettingsGroupData(titleRes = R.string.settings_group_network, items = listOf(
        SettingsCategory("proxy", R.string.settings_proxy, R.string.settings_proxy_desc, Icons.Rounded.Lan),
        SettingsCategory("webui", R.string.settings_webui, R.string.settings_webui_desc, Icons.Rounded.Web),
    )),
    SettingsGroupData(titleRes = R.string.remote_devices, items = listOf(
        SettingsCategory("remote", R.string.remote_title, R.string.remote_tools_desc, Icons.Rounded.Devices),
        SettingsCategory("sync", R.string.peer_title, R.string.peer_desc, SyncDesktopIcon),
    )),
    SettingsGroupData(titleRes = R.string.settings_group_memory_data, items = listOf(
        SettingsCategory("memory", R.string.settings_memory, R.string.settings_memory_desc, Icons.Rounded.Description),
        SettingsCategory("skills", R.string.settings_skills, R.string.settings_skills_desc, Icons.Rounded.Extension),
        SettingsCategory("datacontrol", R.string.settings_data_control, R.string.settings_data_control_desc, Icons.Rounded.Storage),
        SettingsCategory("usage", R.string.settings_usage, R.string.settings_usage_desc, Icons.Rounded.BarChart),
    )),
    SettingsGroupData(titleRes = R.string.settings_group_appearance_language, items = listOf(
        SettingsCategory("appearance", R.string.settings_appearance, R.string.settings_appearance_desc, Icons.Rounded.Palette),
        SettingsCategory("language", R.string.language_title, R.string.language_desc, Icons.Rounded.Translate),
    )),
)

internal val developerSettingsGroup = SettingsGroupData(
    titleRes = R.string.settings_group_developer,
    items = listOf(
        SettingsCategory(
            "developer",
            R.string.settings_developer,
            R.string.settings_developer_desc,
            Icons.Rounded.BugReport,
        ),
    ),
)

internal val aboutSettingsGroup = SettingsGroupData(
    titleRes = R.string.settings_group_about,
    items = listOf(
        SettingsCategory("about", R.string.settings_about, R.string.settings_about_desc, Icons.Rounded.Info),
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    initialCategory: String? = null,
) {
    var selectedCategory by rememberSaveable { mutableStateOf(initialCategory) }
    LaunchedEffect(initialCategory) {
        if (initialCategory != null) selectedCategory = initialCategory
    }
    val developerOptionsEnabled by viewModel.settings.application.developerOptionsEnabled.state.collectAsState()
    val settingsGroups = remember(developerOptionsEnabled) {
        buildList {
            addAll(baseSettingsGroups.map { group ->
                if (PHONE_USE_SUPPORTED) group
                else group.copy(items = group.items.filterNot { it.key == "phoneuse" })
            })
            if (developerOptionsEnabled) add(developerSettingsGroup)
            add(aboutSettingsGroup)
        }
    }
    val listState = rememberLazyListState()
    val navigationListState = rememberLazyListState()
    val scrollRetention = remember { SettingsScrollRetention() }
    CompositionLocalProvider(
        LocalSettingsScrollRetention provides scrollRetention,
        LocalSnackbarMessage provides { message -> viewModel.emitSnackbar(message) },
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val twoPane = maxWidth >= SettingsTwoPaneMinWidth
            BackHandler {
                if (twoPane || selectedCategory == null) onBack() else selectedCategory = null
            }
            if (twoPane) {
                SettingsTwoPaneScreen(
                    destination = { SettingsDestination(it, viewModel, onBack) },
                    settingsGroups = settingsGroups,
                    navigationListState = navigationListState,
                    selectedCategory = selectedCategory ?: "provider",
                    onCategorySelected = { selectedCategory = it },
                    onBack = onBack,
                )
            } else {
                GuardedAnimatedContent(
                    targetState = selectedCategory,
                    forward = selectedCategory != null,
                ) { category ->
                    if (category != null) {
                        SettingsDestination(
                            category = category,
                            viewModel = viewModel,
                            onBack = { selectedCategory = null },
                        )
                    } else {
                        SettingsCategoryHome(
                            settingsGroups = settingsGroups,
                            listState = listState,
                            onBack = onBack,
                            onCategorySelected = { selectedCategory = it },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDestination(
    category: String,
    viewModel: ChatViewModel,
    onBack: () -> Unit,
) {
    val settings = viewModel.settings
    fun documentation() = settings.application.showDocumentationFab.state
    when (category) {
        "prompts" -> SettingsPromptsPage(settings.prompts, documentation(), onBack)
        "models" -> SettingsModelsPage(
            models = settings.models,
            providers = settings.providers,
            generation = settings.generation,
            customModelConfiguration = viewModel.customModelConfiguration,
            syncState = viewModel.providerModelSyncUi.isSyncing,
            fetchAvailableModels = viewModel.providerModelSyncUi::fetchAvailableModels,
            documentation = documentation(),
            onBack = onBack,
        )
        "generation" -> SettingsGenerationPage(
            generation = settings.generation,
            attachments = settings.attachments,
            tools = settings.tools,
            installingRootfs = viewModel.sandboxManager?.isInstallingRootfs,
            sandboxReady = { viewModel.sandboxAttachmentReady },
            documentation = documentation(),
            onBack = onBack,
        )
        "context" -> SettingsContextPage(
            generation = settings.generation,
            compaction = settings.compaction,
            models = settings.models,
            providers = settings.providers,
            documentation = documentation(),
            onBack = onBack,
        )
        "websearch" -> SettingsWebSearchPage(settings.webSearch, documentation(), onBack)
        "imagegen" -> SettingsImageGenPage(
            images = settings.images,
            models = settings.models,
            providers = settings.providers,
            documentation = documentation(),
            onBack = onBack,
        )
        "voice", "speechrecognition" -> SettingsVoicePage(
            speechInput = viewModel.speechInput,
            speechOutput = viewModel.speechOutput,
            voiceChat = viewModel.voiceChat,
            providers = settings.providers,
            language = settings.application.appLanguage,
            onBack = onBack,
        )
        "phoneuse" -> {
            val context = LocalContext.current
            SettingsPhoneUsePage(
                settings.phoneUse, settings.phoneUseStore,
                loadPermissions = { (context.applicationContext as AgoraApplication).awaitContainer()?.phoneUse?.permissions },
                onBack = onBack,
            )
        }
        "shell" -> {
            val verifier = remember { lazy { SshHostKeyVerifier() } }
            SettingsShellPage(
                tools = settings.tools,
                shell = settings.shell,
                isSandboxFlavor = viewModel.isSandboxFlavor,
                loadSandbox = { viewModel.sandboxManager },
                onConfirmChange = { viewModel.shellConfirmation.setEnabled(it) },
                verifyHostKey = { verifier.value.verify(it) },
                documentation = documentation(),
                onBack = onBack,
            )
        }
        "interaction" -> SettingsInteractionPage(settings.tools, onBack)
        "todo" -> SettingsTodoPage(settings.tools, settings.plan, onBack)
        "subagents" -> SettingsSubagentPage(
            automation = settings.automation,
            models = settings.models,
            providers = settings.providers,
            appearance = settings.appearance,
            onBack = onBack,
        )
        "remote" -> SettingsRemotePage(onBack)
        "mcp" -> SettingsMcpPage(
            mcp = settings.mcp,
            mcpServerSnapshots = viewModel.mcpServerSnapshots,
            refreshMcpServer = viewModel::refreshMcpServer,
            refreshMcpServersOnPageEntry = viewModel::refreshMcpServersOnPageEntry,
            documentation = documentation(),
            onBack = onBack,
        )
        "automation" -> SettingsAutomationPage(settings.automation, documentation(), onBack)
        "proxy" -> SettingsProxyPage(settings.proxy, documentation(), onBack)
        "webui" -> {
            val context = LocalContext.current
            val webUi = remember { (context.applicationContext as AgoraApplication).requireContainer().webUi }
            SettingsWebUiPage(webUi, onBack)
        }
        "sync" -> {
            val context = LocalContext.current
            val service by produceState<PeerSyncService?>(null, context) {
                value = withContext(Dispatchers.IO) {
                    (context.applicationContext as AgoraApplication).requireContainer().peerSync
                }
            }
            service?.let { peer ->
                PeerSyncPage(
                    peer = peer,
                    chatList = viewModel.conversations,
                    recordSheet = { record, audience, dismiss ->
                        PeerRecordSheet(viewModel.peerCommands, peer, record, audience, dismiss)
                    },
                    onBack = onBack,
                )
            }
        }
        "language" -> SettingsLanguagePage(settings.application, viewModel::emitSnackbar, onBack)
        "titlegen" -> SettingsTitleGenPage(
            titles = settings.titles,
            models = settings.models,
            providers = settings.providers,
            documentation = documentation(),
            onBack = onBack,
        )
        "transcription" -> SettingsTranscriptionPage(
            images = settings.images,
            models = settings.models,
            providers = settings.providers,
            documentation = documentation(),
            onBack = onBack,
        )
        "search" -> {
            val tester = remember { lazy { RemoteEmbeddingConnectionTester() } }
            SettingsSearchPage(
                search = settings.search,
                tools = settings.tools,
                application = settings.application,
                ragManager = viewModel.ragManager,
                testEmbedding = { model, url, key -> tester.value.test(model, url, key) },
                onBack = onBack,
            )
        }
        "memory" -> SettingsMemoryPage(settings.tools, viewModel.memoryManager, documentation(), onBack)
        "skills" -> SettingsSkillsPage(settings.tools, viewModel.skillManager, documentation(), onBack)
        "datacontrol" -> SettingsDataControlPage(
            dataControl = viewModel.dataControl,
            importExport = viewModel.importExport,
            preferences = settings.backup,
            deleteConversation = viewModel::deleteConversation,
            documentation = documentation(),
            onBack = onBack,
        )
        "usage" -> SettingsUsagePage(viewModel.dataControl, settings.models, settings.providers, onBack)
        "appearance" -> SettingsAppearancePage(
            appearance = settings.appearance,
            fontScales = settings.fontScales,
            documentation = documentation(),
            onBack = onBack,
        )
        "notifications" -> SettingsNotificationsPage(settings.notifications, onBack)
        "developer" -> SettingsDeveloperPage(settings.application, onBack, onDisabled = onBack)
        "about" -> SettingsAboutPage(
            application = settings.application,
            checkForUpdates = viewModel::checkForUpdates,
            showUpdateDialog = viewModel::showUpdateDialog,
            onBack = onBack,
        )
        // Provider is also the fallback for unknown or restored legacy keys.
        else -> ProviderDestination(
            providers = settings.providers,
            localModels = settings.localModels,
            customModelConfiguration = viewModel.customModelConfiguration,
            getProviderInstanceOrNull = viewModel::getProviderInstanceOrNull,
            documentation = documentation(),
            onBack = onBack,
        )
    }
}

@Composable
private fun ProviderDestination(
    providers: ProviderSettings,
    localModels: LocalModelSettings,
    customModelConfiguration: CustomModelConfigurationController,
    getProviderInstanceOrNull: (String) -> LlmProvider?,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as AgoraApplication
    SettingsProviderPage(
        providers = providers,
        localModels = localModels,
        customModelConfiguration = customModelConfiguration,
        accountState = { name -> app.requireContainer().oauthAccount(name)?.state },
        documentation = documentation,
        onBack = onBack,
    ) { provider, close, saved ->
        val creating = provider == null
        val name = provider.orEmpty()
        val container = remember { app.requireContainer() }
        val account = remember(provider) {
            if (creating || name !in BUILT_IN_REMOTE_PROVIDERS) null else container.oauthAccount(name)
        }
        ProviderRemoteEditor(
            providerName = name,
            providers = providers,
            customModelConfiguration = customModelConfiguration,
            getProviderInstanceOrNull = getProviderInstanceOrNull,
            documentation = documentation,
            oauthAccount = account,
            onSignInChange = { signIn ->
                if (account != null) container.launchAccountAction(name, signIn)
            },
            onCancelAccount = { if (account != null) container.cancelAccountAction(name) },
            creating = creating,
            onBack = close,
            onSaved = saved,
        )
    }
}

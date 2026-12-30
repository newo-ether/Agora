package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
import com.newoether.agora.data.repository.ApplicationSettings
import com.newoether.agora.data.repository.SearchSettings
import com.newoether.agora.data.repository.ToolsSettings
import com.newoether.agora.data.settledSearchMethod
import com.newoether.agora.ui.common.PersistedSliderFeedbackGate
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.ui.icons.ModelSearchIcon
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet as ModalBottomSheet
import com.newoether.agora.util.Constants
import com.newoether.agora.viewmodel.EmbeddingCacheRowPhase
import com.newoether.agora.viewmodel.EmbeddingCacheRowSnapshot
import com.newoether.agora.viewmodel.RagManager
import com.newoether.agora.viewmodel.rowPhase
import kotlinx.coroutines.launch

private data class SearchMethodOption(val key: String, @param:androidx.annotation.StringRes val labelRes: Int)

private val searchMethods = listOf(
    SearchMethodOption("keyword", R.string.search_method_keyword),
    SearchMethodOption(Constants.SEARCH_METHOD_RAG, R.string.search_method_rag)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSearchPage(
    search: SearchSettings,
    tools: ToolsSettings,
    application: ApplicationSettings,
    ragManager: RagManager,
    testEmbedding: suspend (model: String, baseUrl: String, apiKey: String) -> String?,
    onBack: () -> Unit,
) {
    val embeddings by search.embeddingCatalog.collectAsState()
    val embeddingModels = embeddings.models
    val cacheRows by ragManager.cacheRows.collectAsState()
    val showDocFab by application.showDocumentationFab.state.collectAsState()
    val embeddingModelIds = remember(embeddingModels) { embeddingModels.map(EmbeddingModelConfig::id) }
    LaunchedEffect(ragManager, embeddingModelIds) {
        ragManager.observeCachePresentation()
    }

    var editorRoute by remember { mutableStateOf<EmbeddingEditorRoute?>(null) }
    var showDeleteDialog by remember { mutableStateOf<EmbeddingModelConfig?>(null) }
    var showRecacheConfirm by remember { mutableStateOf<EmbeddingModelConfig?>(null) }
    var showTypePicker by remember { mutableStateOf(false) }
    var typeActionInFlight by remember { mutableStateOf(false) }
    var typeActionGeneration by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val motionPolicy = LocalAgoraMotionPolicy.current
    val typeSheetState = rememberModalBottomSheetState()

    // Start the editor transition and the sheet dismissal from the same tap, keeping the sheet
    // composed until its hide animation completes (same contract as the prompt template picker).
    val pickType: (EmbeddingModelType) -> Unit = { type ->
        if (!typeActionInFlight) {
            typeActionInFlight = true
            val generation = ++typeActionGeneration
            editorRoute = newEmbeddingRoute(type)
            if (motionPolicy.allowSpatialTransitions) {
                scope.launch {
                    try {
                        typeSheetState.hide()
                    } finally {
                        if (typeActionGeneration == generation) {
                            showTypePicker = false
                            typeActionInFlight = false
                        }
                    }
                }
            } else {
                showTypePicker = false
                typeActionInFlight = false
            }
        }
    }

    BackHandler(enabled = editorRoute != null) { editorRoute = null }

    GuardedAnimatedContent(
        targetState = editorRoute,
        forward = editorRoute != null,
        contentKey = { route -> route?.initial?.id },
    ) { route ->
        if (route != null) {
            SettingsSecondaryPane {
                val modelId = route.initial.id
                EmbeddingModelEditor(
                    initial = route.initial,
                    isNew = route.isNew,
                    ragManager = ragManager,
                    testEmbedding = testEmbedding,
                    cacheRow = cacheRows[modelId],
                    onCache = { ragManager.cacheMessagesForModel(route.initial) },
                    onStopCache = { ragManager.stopCache(route.initial) },
                    onRecache = { showRecacheConfirm = route.initial },
                    onBack = { editorRoute = null },
                    showDocFab = showDocFab,
                )
            }
        } else {
            SearchSettingsList(
                search = search,
                tools = tools,
                application = application,
                onAutoCacheChange = ragManager::setAutoCacheEnabled,
                ragAvailable = embeddingModels.isNotEmpty(),
                cacheCountFailed = cacheRows.values.any { it.countFailed && it.cached == null && !it.workActive },
                showDocFab = showDocFab,
                onBack = onBack,
            ) {
                EmbeddingModelsGroup(
                    embeddingModels, embeddings.active?.id, cacheRows,
                    onAddModel = {
                        typeActionGeneration += 1
                        typeActionInFlight = false
                        showTypePicker = true
                    },
                    onEditModel = { editorRoute = EmbeddingEditorRoute(it, isNew = false) },
                    onDeleteModel = { showDeleteDialog = it },
                    onRecacheModel = { showRecacheConfirm = it },
                    onSelect = { ragManager.setActiveEmbeddingModel(it) },
                    onStop = { ragManager.stopCache(it) },
                    onCache = { ragManager.cacheMessagesForModel(it) },
                )
            }
        }
    }

    if (showTypePicker) {
        ModalBottomSheet(
            onDismissRequest = {
                typeActionGeneration += 1
                typeActionInFlight = false
                showTypePicker = false
            },
            sheetState = typeSheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            DialogWindowEdgeToEdge()
            Text(
                text = stringResource(R.string.embedding_choose_type),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            listOf(
                Triple(EmbeddingModelType.REMOTE, R.string.embedding_type_remote, R.string.embedding_type_remote_desc),
                Triple(EmbeddingModelType.LOCAL, R.string.embedding_type_local, R.string.embedding_type_local_desc),
            ).forEach { (type, titleRes, descRes) ->
                SettingsItem(
                    headlineContent = { Text(stringResource(titleRes), fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(stringResource(descRes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    leadingContent = {
                        Icon(
                            if (type == EmbeddingModelType.REMOTE) Icons.Rounded.Api else LocalModelIcon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    startPadding = SETTINGS_ITEM_SHEET_PADDING,
                    endPadding = SETTINGS_ITEM_SHEET_PADDING,
                    modifier = Modifier.fillMaxWidth().sheetOptionClickable(enabled = !typeActionInFlight) {
                        pickType(type)
                    },
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    showRecacheConfirm?.let { model ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showRecacheConfirm = null },
            title = { Text(stringResource(R.string.recache_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.recache_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    ragManager.cacheMessagesForModel(model, recache = true)
                    showRecacheConfirm = null
                }) { Text(stringResource(R.string.recache_action)) }
            },
            dismissButton = {
                TextButton(onClick = { showRecacheConfirm = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    showDeleteDialog?.let { model ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showDeleteDialog = null },
            title = { Text(stringResource(R.string.delete_model_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.delete_model_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    ragManager.deleteEmbeddingModel(model)
                    showDeleteDialog = null
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun SearchSettingsList(
    search: SearchSettings,
    tools: ToolsSettings,
    application: ApplicationSettings,
    onAutoCacheChange: (Boolean) -> Unit,
    ragAvailable: Boolean,
    cacheCountFailed: Boolean,
    showDocFab: Boolean,
    onBack: () -> Unit,
    embeddingModelsGroup: @Composable () -> Unit,
) {
    val accessPastConversations by tools.accessPastConversations.state.collectAsState()
    val autoCacheEnabled by application.autoCacheEnabled.state.collectAsState()
    val showUncachedNotification by application.showUncachedNotification.state.collectAsState()
    val modelSearchMethod by search.modelSearchMethod.state.collectAsState()
    val manualSearchMethod by search.manualSearchMethod.state.collectAsState()
    val searchContextWindow by search.searchContextWindow.state.collectAsState()
    val searchMatchLimit by search.searchMatchLimit.state.collectAsState()
    val ragThreshold by search.ragThreshold.state.collectAsState()

    val searchContextGate = remember {
        PersistedSliderFeedbackGate(initialPersisted = searchContextWindow, toDisplay = Int::toFloat)
    }
    val searchMatchGate = remember {
        PersistedSliderFeedbackGate(initialPersisted = searchMatchLimit, toDisplay = Int::toFloat)
    }
    val ragThresholdGate = remember {
        PersistedSliderFeedbackGate(
            initialPersisted = ragThreshold,
            toDisplay = { it },
            equivalent = { left, right -> kotlin.math.abs(left - right) < 0.0001f },
        )
    }
    LaunchedEffect(searchContextWindow) { searchContextGate.reconcile(searchContextWindow) }
    LaunchedEffect(searchMatchLimit) { searchMatchGate.reconcile(searchMatchLimit) }
    LaunchedEffect(ragThreshold) { ragThresholdGate.reconcile(ragThreshold) }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.search_title),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("search.md") }
    ) {
        SettingsGroupColumn {
            if (cacheCountFailed) {
                Text(
                    text = "${stringResource(R.string.search_title)}: ${stringResource(R.string.tool_state_failed)}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SettingsGroup(
                title = stringResource(R.string.memory_access_title),
                items = listOf {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.memory_access_past)) },
                        supportingContent = { Text(stringResource(R.string.memory_access_past_desc)) },
                        leadingContent = { Icon(Icons.Rounded.Chat, null, tint = MaterialTheme.colorScheme.primary) },
                        trailingContent = {
                            Switch(
                                checked = accessPastConversations,
                                onCheckedChange = { tools.accessPastConversations.set(it) },
                            )
                        },
                        modifier = Modifier.clickable {
                            tools.accessPastConversations.set(!accessPastConversations)
                        }
                    )
                }
            )

            SettingsGroup(
                title = stringResource(R.string.auto_cache_title),
                items = buildList {
                    add {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.auto_cache)) },
                            supportingContent = { Text(stringResource(R.string.auto_cache_desc)) },
                            leadingContent = { Icon(Icons.Rounded.Cached, null, tint = MaterialTheme.colorScheme.primary) },
                            trailingContent = {
                                Switch(
                                    checked = autoCacheEnabled,
                                    onCheckedChange = onAutoCacheChange,
                                )
                            },
                            modifier = Modifier.clickable { onAutoCacheChange(!autoCacheEnabled) }
                        )
                    }
                    if (!autoCacheEnabled) {
                        add {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.show_uncached_notification)) },
                                supportingContent = { Text(stringResource(R.string.show_uncached_notification_desc)) },
                                leadingContent = {
                                    Icon(Icons.Rounded.Notifications, null, tint = MaterialTheme.colorScheme.primary)
                                },
                                trailingContent = {
                                    Switch(
                                        checked = showUncachedNotification,
                                        onCheckedChange = application.showUncachedNotification::set,
                                    )
                                },
                                modifier = Modifier.clickable {
                                    application.showUncachedNotification.set(!showUncachedNotification)
                                }
                            )
                        }
                    }
                }
            )

            SettingsGroup(
                title = stringResource(R.string.search_methods_title),
                items = listOf(
                    {
                        SearchMethodItem(
                            titleRes = R.string.model_search_method,
                            descRes = R.string.model_search_method_desc,
                            icon = ModelSearchIcon,
                            selected = settledSearchMethod(modelSearchMethod, ragAvailable),
                            ragAvailable = ragAvailable,
                            onSelect = search.modelSearchMethod::set,
                        )
                    },
                    {
                        SearchMethodItem(
                            titleRes = R.string.manual_search_method,
                            descRes = R.string.manual_search_method_desc,
                            icon = Icons.Rounded.ManageSearch,
                            selected = settledSearchMethod(manualSearchMethod, ragAvailable),
                            ragAvailable = ragAvailable,
                            onSelect = search.manualSearchMethod::set,
                        )
                    },
                )
            )

            embeddingModelsGroup()

            SearchAdvancedSettings(
                searchContextWindow = searchContextWindow,
                searchMatchLimit = searchMatchLimit,
                ragThreshold = ragThreshold,
                searchContextGate = searchContextGate,
                searchMatchGate = searchMatchGate,
                ragThresholdGate = ragThresholdGate,
                onSearchContextWindowChange = search.searchContextWindow::set,
                onSearchMatchLimitChange = search.searchMatchLimit::set,
                onRagThresholdChange = search.ragThreshold::set,
            )
        }
        if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

/** One "search method" row: label on the right opens a keyword / RAG menu. */
@Composable
private fun SearchMethodItem(
    @androidx.annotation.StringRes titleRes: Int,
    @androidx.annotation.StringRes descRes: Int,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: String,
    ragAvailable: Boolean,
    onSelect: (String) -> Unit,
) {
    SettingsChoiceItem(
        titleRes = titleRes,
        descRes = descRes,
        icon = icon,
        selected = selected,
        choices = searchMethods.map { it.key to it.labelRes },
        enabled = { it != Constants.SEARCH_METHOD_RAG || ragAvailable },
        onSelect = onSelect,
    )
}

@Composable
private fun EmbeddingModelsGroup(
    embeddingModels: List<EmbeddingModelConfig>,
    activeEmbeddingModelId: String?,
    cacheRows: Map<String, EmbeddingCacheRowSnapshot>,
    onAddModel: () -> Unit,
    onEditModel: (EmbeddingModelConfig) -> Unit,
    onDeleteModel: (EmbeddingModelConfig) -> Unit,
    onRecacheModel: (EmbeddingModelConfig) -> Unit,
    onSelect: (EmbeddingModelConfig) -> Unit,
    onStop: (EmbeddingModelConfig) -> Unit,
    onCache: (EmbeddingModelConfig) -> Unit,
) {
    var showMenuForModel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(embeddingModels.size) { showMenuForModel = null }
    SettingsGroup(
        title = stringResource(R.string.embedding_title),
        items = buildList {
            if (embeddingModels.isEmpty()) {
                add {
                    SettingsItem(
                        headlineContent = {
                            Text(
                                stringResource(R.string.no_embedding_models),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        leadingContent = {
                            Icon(
                                Icons.Rounded.Layers,
                                null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            )
                        },
                        modifier = Modifier.heightIn(min = 64.dp)
                    )
                }
            }
            embeddingModels.forEach { model ->
                add {
                    val cacheRow = cacheRows[model.id]
                    val cachePhase = cacheRow.rowPhase()
                    val stopping = cacheRow?.workActive == true
                    val cacheActionEnabled = stopping || cachePhase == EmbeddingCacheRowPhase.CACHE ||
                        cachePhase == EmbeddingCacheRowPhase.RECACHE
                    SettingsItem(
                        headlineContent = { Text(model.name) },
                        supportingContent = { EmbeddingModelStatusText(model, cacheRow) },
                        leadingContent = {
                            RadioButton(
                                selected = model.id == activeEmbeddingModelId,
                                onClick = { onSelect(model) }
                            )
                        },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                EmbeddingCacheProgress(cacheRow = cacheRow)
                                Box {
                                    IconButton(onClick = { showMenuForModel = model.id }) {
                                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.options))
                                    }
                                    AgoraDropdownMenu(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        tonalElevation = 16.dp,
                                        expanded = showMenuForModel == model.id,
                                        onDismissRequest = { showMenuForModel = null }
                                    ) {
                                        AgoraDropdownMenuItem(
                                            text = {
                                                Text(
                                                    stringResource(
                                                        if (stopping) {
                                                            R.string.cache_stop_action
                                                        } else if (cachePhase == EmbeddingCacheRowPhase.RECACHE) {
                                                            R.string.recache_action
                                                        } else {
                                                            R.string.cache_action
                                                        },
                                                    ),
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(if (stopping) Icons.Rounded.Stop else Icons.Rounded.Cached, null)
                                            },
                                            enabled = cacheActionEnabled,
                                            onClick = {
                                                showMenuForModel = null
                                                if (stopping) {
                                                    onStop(model)
                                                } else if (cachePhase == EmbeddingCacheRowPhase.RECACHE) {
                                                    onRecacheModel(model)
                                                } else {
                                                    onCache(model)
                                                }
                                            },
                                        )
                                        AgoraDropdownMenuItem(
                                            text = { Text(stringResource(R.string.edit)) },
                                            leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                            onClick = {
                                                showMenuForModel = null
                                                onEditModel(model)
                                            }
                                        )
                                        AgoraDropdownMenuItem(
                                            text = {
                                                Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                                            },
                                            leadingIcon = {
                                                Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error)
                                            },
                                            onClick = {
                                                showMenuForModel = null
                                                onDeleteModel(model)
                                            }
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier.clickable { onSelect(model) }
                    )
                }
            }
            add {
                SettingsAddItem(label = stringResource(R.string.embedding_add_model), onClick = onAddModel)
            }
        }
    )
}

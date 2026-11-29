package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.ui.icons.ModelSearchIcon
import androidx.compose.material.icons.rounded.Cached
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ManageSearch
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.EmbeddingModelConfig
import com.newoether.agora.data.EmbeddingModelType
import com.newoether.agora.data.settledSearchMethod
import com.newoether.agora.ui.common.PersistedSliderFeedbackGate
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet as ModalBottomSheet
import com.newoether.agora.util.Constants
import com.newoether.agora.viewmodel.ChatViewModel
import com.newoether.agora.viewmodel.EmbeddingCacheRowPhase
import com.newoether.agora.viewmodel.rowPhase
import kotlinx.coroutines.launch

private data class SearchMethodOption(val key: String, @androidx.annotation.StringRes val labelRes: Int)

private val searchMethods = listOf(
    SearchMethodOption("keyword", R.string.search_method_keyword),
    SearchMethodOption(Constants.SEARCH_METHOD_RAG, R.string.search_method_rag)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSearchPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val embeddingModels by viewModel.settings.embeddingModels.collectAsState()
    val cacheRows by viewModel.ragManager.cacheRows.collectAsState()
    val showDocFab by viewModel.settings.showDocumentationFab.collectAsState()
    val embeddingModelIds = remember(embeddingModels) { embeddingModels.map(EmbeddingModelConfig::id) }
    LaunchedEffect(viewModel.ragManager, embeddingModelIds) {
        viewModel.ragManager.observeCachePresentation()
    }

    var editorRoute by remember { mutableStateOf<EmbeddingEditorRoute?>(null) }
    var showDeleteDialog by remember { mutableStateOf<String?>(null) }
    var showRecacheConfirm by remember { mutableStateOf<String?>(null) }
    var showTypePicker by remember { mutableStateOf(false) }
    var typeActionInFlight by remember { mutableStateOf(false) }
    var typeActionGeneration by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val motionPolicy = LocalAgoraMotionPolicy.current
    val typeSheetState = rememberModalBottomSheetState()

    // Start the editor transition and the sheet dismissal from the same tap, keeping the sheet
    // composed until its hide animation completes (same contract as the prompt template picker).
    val pickType: (EmbeddingModelType, String) -> Unit = { type, engine ->
        if (!typeActionInFlight) {
            typeActionInFlight = true
            val generation = ++typeActionGeneration
            editorRoute = newEmbeddingRoute(type, engine)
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
                    viewModel = viewModel,
                    cacheRow = cacheRows[modelId],
                    onCache = { viewModel.ragManager.cacheMessagesForModel(modelId) },
                    onRecache = { showRecacheConfirm = modelId },
                    onBack = { editorRoute = null },
                    showDocFab = showDocFab,
                    defaultEngine = route.defaultEngine,
                )
            }
        } else {
            SearchSettingsList(
                viewModel = viewModel,
                showDocFab = showDocFab,
                onBack = onBack,
                onAddModel = {
                    typeActionGeneration += 1
                    typeActionInFlight = false
                    showTypePicker = true
                },
                onEditModel = { editorRoute = EmbeddingEditorRoute(it, isNew = false, it.engineType) },
                onDeleteModel = { showDeleteDialog = it },
                onRecacheModel = { showRecacheConfirm = it },
            )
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
                Triple(
                    EmbeddingModelType.REMOTE to "",
                    R.string.embedding_type_remote,
                    R.string.embedding_type_remote_desc,
                ),
                Triple(
                    EmbeddingModelType.LOCAL to EmbeddingModelConfig.ENGINE_LITERT_LM,
                    R.string.import_model_litert,
                    R.string.embedding_type_litert_desc,
                ),
                Triple(
                    EmbeddingModelType.LOCAL to EmbeddingModelConfig.ENGINE_GGUF,
                    R.string.import_model_gguf,
                    R.string.embedding_type_local_desc,
                ),
            ).forEach { (config, titleRes, descRes) ->
                val (type, engine) = config
                SettingsItem(
                    headlineContent = { Text(stringResource(titleRes), fontWeight = FontWeight.Medium) },
                    supportingContent = {
                        Text(stringResource(descRes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    leadingContent = {
                        Icon(
                            when {
                                type == EmbeddingModelType.REMOTE -> Icons.Rounded.Api
                                engine == EmbeddingModelConfig.ENGINE_LITERT_LM -> Icons.Rounded.Bolt
                                else -> LocalModelIcon
                            },
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    startPadding = SETTINGS_ITEM_SHEET_PADDING,
                    endPadding = SETTINGS_ITEM_SHEET_PADDING,
                    modifier = Modifier.fillMaxWidth().sheetOptionClickable(enabled = !typeActionInFlight) {
                        pickType(type, engine)
                    },
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    showRecacheConfirm?.let { modelId ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showRecacheConfirm = null },
            title = { Text(stringResource(R.string.recache_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.recache_confirm_message)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.ragManager.cacheMessagesForModel(modelId, recache = true)
                    showRecacheConfirm = null
                }) { Text(stringResource(R.string.recache_action)) }
            },
            dismissButton = {
                TextButton(onClick = { showRecacheConfirm = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    showDeleteDialog?.let { modelId ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showDeleteDialog = null },
            title = { Text(stringResource(R.string.delete_model_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.delete_model_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.ragManager.deleteEmbeddingModel(modelId)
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
    viewModel: ChatViewModel,
    showDocFab: Boolean,
    onBack: () -> Unit,
    onAddModel: () -> Unit,
    onEditModel: (EmbeddingModelConfig) -> Unit,
    onDeleteModel: (String) -> Unit,
    onRecacheModel: (String) -> Unit,
) {
    val accessPastConversations by viewModel.settings.accessPastConversations.collectAsState()
    val autoCacheEnabled by viewModel.settings.autoCacheEnabled.collectAsState()
    val showUncachedNotification by viewModel.settings.showUncachedNotification.collectAsState()
    val modelSearchMethod by viewModel.settings.modelSearchMethod.collectAsState()
    val manualSearchMethod by viewModel.settings.manualSearchMethod.collectAsState()
    val embeddingModels by viewModel.settings.embeddingModels.collectAsState()
    val activeEmbeddingModelId by viewModel.settings.activeEmbeddingModelId.collectAsState()
    val cacheRows by viewModel.ragManager.cacheRows.collectAsState()
    val searchContextWindow by viewModel.settings.searchContextWindow.collectAsState()
    val searchMatchLimit by viewModel.settings.searchMatchLimit.collectAsState()
    val ragThreshold by viewModel.settings.ragThreshold.collectAsState()
    var showMenuForModel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(embeddingModels.size) { showMenuForModel = null }
    // Semantic retrieval cannot run without an embedding model; present keyword until one exists.
    val ragAvailable = embeddingModels.isNotEmpty()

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
            if (cacheRows.values.any { it.countFailed && it.cached == null && !it.workActive }) {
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
                                onCheckedChange = { viewModel.settings.setAccessPastConversations(it) },
                            )
                        },
                        modifier = Modifier.clickable {
                            viewModel.settings.setAccessPastConversations(!accessPastConversations)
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
                                    onCheckedChange = { viewModel.ragManager.setAutoCacheEnabled(it) },
                                )
                            },
                            modifier = Modifier.clickable { viewModel.ragManager.setAutoCacheEnabled(!autoCacheEnabled) }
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
                                        onCheckedChange = viewModel.settings::setShowUncachedNotification,
                                    )
                                },
                                modifier = Modifier.clickable {
                                    viewModel.settings.setShowUncachedNotification(!showUncachedNotification)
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
                            onSelect = viewModel.settings::setModelSearchMethod,
                        )
                    },
                    {
                        SearchMethodItem(
                            titleRes = R.string.manual_search_method,
                            descRes = R.string.manual_search_method_desc,
                            icon = Icons.Rounded.ManageSearch,
                            selected = settledSearchMethod(manualSearchMethod, ragAvailable),
                            ragAvailable = ragAvailable,
                            onSelect = viewModel.settings::setManualSearchMethod,
                        )
                    },
                )
            )

            SettingsGroup(
                title = stringResource(R.string.embedding_title),
                items = buildList {
                    add {
                        val isTensor = android.os.Build.HARDWARE.contains("tensor", ignoreCase = true) ||
                            android.os.Build.SOC_MODEL.contains("tensor", ignoreCase = true)
                        SettingsItem(
                            headlineContent = {
                                Text(stringResource(R.string.litert_acceleration_title), fontWeight = FontWeight.Medium)
                            },
                            supportingContent = {
                                Text(
                                    if (isTensor) stringResource(R.string.litert_status_tensor_detected)
                                    else stringResource(R.string.litert_acceleration_desc),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                )
                            },
                            leadingContent = {
                                Icon(
                                    Icons.Rounded.Bolt,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp),
                                )
                            },
                            trailingContent = {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                ) {
                                    Text(
                                        text = if (isTensor) "Tensor NPU" else "LiteRT-LM",
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            },
                        )
                    }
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
                            val cacheActionEnabled = cachePhase == EmbeddingCacheRowPhase.CACHE ||
                                cachePhase == EmbeddingCacheRowPhase.RECACHE
                            val isLiteRt = model.type == EmbeddingModelType.LOCAL && model.engineType == EmbeddingModelConfig.ENGINE_LITERT_LM
                            val isGguf = model.type == EmbeddingModelType.LOCAL && model.engineType == EmbeddingModelConfig.ENGINE_GGUF
                            SettingsItem(
                                headlineContent = { Text(model.name) },
                                supportingContent = {
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        if (model.type == EmbeddingModelType.LOCAL) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier.padding(top = 1.dp),
                                            ) {
                                                Surface(
                                                    shape = RoundedCornerShape(5.dp),
                                                    color = if (isLiteRt) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                                                    contentColor = if (isLiteRt) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                                                ) {
                                                    Text(
                                                        text = if (isLiteRt) "LiteRT-LM" else "GGUF",
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                    )
                                                }
                                                if (isLiteRt) {
                                                    Surface(
                                                        shape = RoundedCornerShape(5.dp),
                                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    ) {
                                                        Text(
                                                            text = model.backend,
                                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                            style = MaterialTheme.typography.labelSmall,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        EmbeddingModelStatusText(model, cacheRow)
                                    }
                                },
                                leadingContent = {
                                    RadioButton(
                                        selected = model.id == activeEmbeddingModelId,
                                        onClick = { viewModel.ragManager.setActiveEmbeddingModel(model.id) }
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
                                                                if (cachePhase == EmbeddingCacheRowPhase.RECACHE) {
                                                                    R.string.recache_action
                                                                } else {
                                                                    R.string.cache_action
                                                                },
                                                            ),
                                                        )
                                                    },
                                                    leadingIcon = { Icon(Icons.Rounded.Cached, null) },
                                                    enabled = cacheActionEnabled,
                                                    onClick = {
                                                        showMenuForModel = null
                                                        if (cachePhase == EmbeddingCacheRowPhase.RECACHE) {
                                                            onRecacheModel(model.id)
                                                        } else {
                                                            viewModel.ragManager.cacheMessagesForModel(model.id)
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
                                                        onDeleteModel(model.id)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.clickable { viewModel.ragManager.setActiveEmbeddingModel(model.id) }
                            )
                        }
                    }
                    add {
                        SettingsAddItem(label = stringResource(R.string.embedding_add_model), onClick = onAddModel)
                    }
                }
            )

            SearchAdvancedSettings(
                searchContextWindow = searchContextWindow,
                searchMatchLimit = searchMatchLimit,
                ragThreshold = ragThreshold,
                searchContextGate = searchContextGate,
                searchMatchGate = searchMatchGate,
                ragThresholdGate = ragThresholdGate,
                onSearchContextWindowChange = viewModel.settings::setSearchContextWindow,
                onSearchMatchLimitChange = viewModel.settings::setSearchMatchLimit,
                onRagThresholdChange = viewModel.settings::setRagThreshold,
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

package com.newoether.agora.ui.settings

import com.newoether.agora.ui.providerLabel
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.modelAliasDisplayName
import com.newoether.agora.data.modelApiDisplayName
import com.newoether.agora.data.modelProviderNameShown
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.repository.GenerationSettings
import com.newoether.agora.data.repository.ModelSettings
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.model.ModelId
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.components.optionClickable
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.util.Constants
import com.newoether.agora.util.noOpBringIntoView
import com.newoether.agora.viewmodel.CustomModelConfigurationController
import kotlinx.coroutines.flow.StateFlow

// Shape constants matching SettingsGroup's per-position rounding (top / bottom corners by place).
private val FullRounded   = RoundedCornerShape(24.dp)
private val TopRounded    = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 5.dp, bottomEnd = 5.dp)
private val BottomRounded = RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
private val MidRounded    = RoundedCornerShape(5.dp)
internal val FlatShape     = RoundedCornerShape(0.dp)
internal val FlatToBottom  = RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp)
internal val FiveBottom    = RoundedCornerShape(bottomStart = 5.dp, bottomEnd = 5.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsModelsPage(
    models: ModelSettings,
    providers: ProviderSettings,
    generation: GenerationSettings,
    customModelConfiguration: CustomModelConfigurationController,
    syncState: StateFlow<Boolean>,
    fetchAvailableModels: (onlyIfChanged: Boolean) -> Unit,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    val allowSpatialTransitions = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val enabledModels by models.enabled.collectAsState()
    val availableModels by models.available.collectAsState()
    val customModels by models.custom.collectAsState()
    val customProviders by providers.customProviders.collectAsState()
    val modelAliases by models.aliases.collectAsState()
    val modelContexts by models.contexts.collectAsState()
    val globalContext by generation.maxContextWindow.state.collectAsState()
    val modelProviderNames by models.providerNames.collectAsState()
    val selectedModel by models.selected.collectAsState()
    val isSyncingModels by syncState.collectAsState()
    var showActiveModelDialog by remember { mutableStateOf(false) }
    var showModelAliasDialog by remember { mutableStateOf<String?>(null) }
    val draft = rememberManualModelDraft()
    var modelSearchQuery by rememberSaveable { mutableStateOf("") }
    val catalog = ModelCatalog(enabledModels, modelAliases, customProviders)
    val expansion = remember { ProviderExpansion() }
    val expandedProviders = expansion.expandedProviders
    val modelBlockHeights = expansion.modelBlockHeights

    val showDocFab by documentation.collectAsState()
    val providerList by providers.providerList.collectAsState()
    // Groups and choices follow the user's Provider list order; removed built-ins are hidden.
    val providerChoices = providerList
    val manualProviderOrder = remember(customProviders, providerList) {
        providerList.map { name -> customProviders.firstOrNull { it.name == name }?.providerId ?: name }
    }
    val manualModelGroups = remember(customModels, manualProviderOrder) {
        customModelGroups(customModels, manualProviderOrder)
    }
    val accountTemplate = stringResource(R.string.provider_account_name)
    val autoFetchedModelGroups = remember(
        accountTemplate,
        availableModels,
        customModels,
        modelAliases,
        modelSearchQuery,
        providerList,
    ) {
        fetchedModelGroups(
            availableModels = availableModels,
            customModels = customModels,
            modelAliases = modelAliases,
            query = modelSearchQuery,
            accountTemplate = accountTemplate,
            providerOrder = providerList,
        )
    }
    val normalizedSearchQuery = modelSearchQuery.trim()
    val searchActive = normalizedSearchQuery.isNotEmpty()
    val autoProviderStateKeys = remember(availableModels) {
        availableModels.keys.mapTo(linkedSetOf()) { providerName -> "auto:$providerName" }
    }

    LaunchedEffect(providerChoices) { draft.ensureProvider(providerChoices) }
    // Search-driven bulk changes are intentional jump cuts. Replacing the transition-state
    // identity lets the content start at its destination, while header taps keep mutating the
    // same state object and therefore retain their normal expand/collapse animation.
    LaunchedEffect(searchActive) {
        val knownAutoProviders = expandedProviders.keys
            .filterTo(linkedSetOf()) { it.startsWith("auto:") }
            .apply { addAll(autoProviderStateKeys) }
        knownAutoProviders.forEach { providerStateKey ->
            expandedProviders[providerStateKey] = MutableTransitionState(searchActive)
            if (!searchActive) modelBlockHeights[providerStateKey] = 0f
        }
    }

    // A provider fetched during an active search joins expanded without replaying the bulk
    // transition or reopening a provider that the user manually collapsed.
    LaunchedEffect(searchActive, autoProviderStateKeys) {
        if (searchActive) {
            autoProviderStateKeys.forEach { providerStateKey ->
                if (providerStateKey !in expandedProviders) {
                    expandedProviders[providerStateKey] = MutableTransitionState(true)
                }
            }
        }
    }

    // Auto-fetch models when entering the page if provider config has changed
    LaunchedEffect(Unit) {
        fetchAvailableModels(true)
    }

    CollapsingSettingsLazyScaffold(
        title = stringResource(R.string.models_title),
        onBack = onBack,
        contentHorizontalPadding = 0.dp,
        floatingActionButton = { if (showDocFab) DocumentationFab("models.md") }
    ) {
        defaultModelSection(catalog, selectedModel) { showActiveModelDialog = true }
        manualModelSection(
            catalog, expansion, manualModelGroups, allowSpatialTransitions,
            onAdd = { draft.startNew(providerChoices) },
            onEdit = { draft.startEditing(it, catalog) },
            onEnabledChange = models::setEnabled,
        )
        fetchedModelSection(
            catalog, expansion, autoFetchedModelGroups, allowSpatialTransitions,
            modelSearchQuery, isSyncingModels,
            onSearch = { modelSearchQuery = it },
            onSync = { fetchAvailableModels(false) },
            onAlias = { showModelAliasDialog = it },
            onEnabledChange = models::setEnabled,
        )
        if (showDocFab) {
            item(key = "doc_spacer") { Spacer(modifier = Modifier.height(80.dp)) }
        }
    }

    if (showActiveModelDialog) {
        ActiveModelDialog(catalog, selectedModel, { showActiveModelDialog = false }) {
            models.selectDefault(it, selectedModel)
        }
    }
    draft.CustomModelDialog(
        models = models,
        stableReference = providers::stableReference,
        customModels = customModels,
        modelContexts = modelContexts,
        globalContext = globalContext,
        modelProviderNames = modelProviderNames,
        customModelConfiguration = customModelConfiguration,
        providerChoices = providerChoices,
        catalog = catalog,
    )
    draft.DeleteModelDialog(catalog) { customModelConfiguration.deleteModel(it) }

    // ── Model Alias Dialog ──
    showModelAliasDialog?.let { model ->
        val rawAlias = modelAliases[model].orEmpty()
        val displayAlias = modelAliasDisplayName(model, modelAliases, customProviders)
        val aliasState = rememberTextFieldState(displayAlias)
        val contextDraft = rememberModelContextDraft(model, modelContexts[model])
        var showProviderName by remember(model) { mutableStateOf(modelProviderNameShown(model, modelProviderNames)) }

        AlertDialog(
            modifier = Modifier.clearFocusOnTap(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showModelAliasDialog = null },
            title = { Text(stringResource(R.string.models_rename), fontWeight = FontWeight.Bold) },
            text = {
                val displayApiModelName = modelApiDisplayName(model, customProviders)
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.models_rename_current, displayApiModelName), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(modifier = Modifier.noOpBringIntoView()) {
                        OutlinedTextField(
                            state = aliasState,
                            label = { Text(stringResource(R.string.models_alias_hint)) },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(displayApiModelName) }
                        )
                    }
                    ModelProviderNameSwitch(showProviderName) { showProviderName = it }
                    if (ModelId.parse(model).providerName != Constants.PROVIDER_LOCAL) {
                        ModelContextField(contextDraft, model, globalContext)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = contextDraft.valid, onClick = {
                    val editedAlias = aliasState.text.toString()
                    models.updateModelAlias(
                        model,
                        modelAliasToPersist(
                            rawAlias = rawAlias,
                            initialDisplayAlias = displayAlias,
                            editedAlias = editedAlias,
                        ),
                        showProviderName = showProviderName,
                        contextEdit = contextDraft.edit,
                    )
                    showModelAliasDialog = null
                }) { Text(stringResource(R.string.provider_save)) }
            },
            dismissButton = { TextButton(onClick = { showModelAliasDialog = null }) { Text(stringResource(R.string.provider_cancel)) } }
        )
    }
}

private fun LazyListScope.defaultModelSection(
    catalog: ModelCatalog,
    selectedModel: String,
    onChoose: () -> Unit,
) {
    val (enabledModels, modelAliases, customProviders) = catalog
    item(key = "section_default_title") {
        SectionLabel(
            text = stringResource(R.string.models_default),
            firstInPage = true
        )
    }

    item(key = "default_model") {
        val activeParsed = com.newoether.agora.model.ModelId.parse(selectedModel)
        val providerName = providerDisplayName(
            activeParsed.providerName,
            customProviders,
        )
        val activeDisplayName = modelAliasDisplayName(
            selectedModel,
            modelAliases,
            customProviders,
        )
        val activeIconRes = providerIcon(providerName)
        val isActiveLocal = providerName.equals(Constants.PROVIDER_LOCAL, ignoreCase = true)
        val hasEnabledModels = enabledModels.isNotEmpty()

        CardSurface(shape = FullRounded) {
            SettingsItem(
                headlineContent = {
                    Text(
                        if (!hasEnabledModels) stringResource(R.string.models_no_models) else activeDisplayName,
                        color = if (!hasEnabledModels) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                    )
                },
                supportingContent = if (hasEnabledModels) {
                    {
                        Text(
                            providerLabel(providerName, customProviders),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(
                                alpha = 0.6f,
                            ),
                        )
                    }
                } else null,
                leadingContent = {
                    val tint = if (hasEnabledModels) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                    when {
                        !hasEnabledModels -> Icon(Icons.Rounded.Layers, null, tint = tint, modifier = Modifier.size(24.dp))
                        isActiveLocal -> Icon(LocalModelIcon, null, tint = tint, modifier = Modifier.size(24.dp))
                        activeIconRes != 0 -> Icon(painterResource(activeIconRes), null, tint = tint, modifier = Modifier.size(24.dp))
                        else -> Icon(Icons.Rounded.Layers, null, tint = tint, modifier = Modifier.size(24.dp))
                    }
                },
                modifier = Modifier.heightIn(min = 66.dp).clickable(enabled = hasEnabledModels) { onChoose() }
            )
        }
    }
}

@Composable
private fun ActiveModelDialog(
    catalog: ModelCatalog,
    selectedModel: String,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit,
) {
    val (enabledModels, modelAliases, customProviders) = catalog
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = { onDismiss() },
        title = { Text(stringResource(R.string.models_select_default), fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(enabledModels.toList(), key = { it }) { model ->
                    val parsed = com.newoether.agora.model.ModelId.parse(model)
                    val displayName = modelAliasDisplayName(
                        model,
                        modelAliases,
                        customProviders,
                    )
                    val providerName = providerDisplayName(
                        parsed.providerName,
                        customProviders,
                    )

                    SettingsItem(
                        headlineContent = {
                            Text(displayName, fontWeight = if (model == selectedModel) FontWeight.Bold else FontWeight.Normal)
                        },
                        supportingContent = {
                            Text(
                                providerLabel(providerName, customProviders),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        leadingContent = {
                            RadioButton(
                                selected = model == selectedModel,
                                onClick = {
                                    onSelect(model)
                                    onDismiss()
                                }
                            )
                        },
                        modifier = Modifier.optionClickable {
                            onSelect(model)
                            onDismiss()
                        }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.provider_close)) } }
    )
}

private fun LazyListScope.manualModelSection(
    catalog: ModelCatalog,
    expansion: ProviderExpansion,
    manualModelGroups: List<ModelProviderGroup>,
    allowSpatialTransitions: Boolean,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onEnabledChange: (String, Boolean) -> Unit,
) {
    item(key = "section_manual_title") {
        SectionLabel(
            text = stringResource(R.string.models_manual),
            firstInPage = false
        )
    }

    if (manualModelGroups.isEmpty()) {
        item(key = "manual_empty") {
            CardSurface(shape = TopRounded) {
                SettingsItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.models_manual_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Layers,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        )
                    },
                    modifier = Modifier.heightIn(min = 64.dp),
                )
            }
        }
    } else {
        modelProviderGroups(
            keyPrefix = "manual",
            groups = manualModelGroups,
            firstHeaderStartsSection = true,
            lastGroupClosesSection = false,
            allowSpatialTransitions = allowSpatialTransitions,
            searchActive = false,
            catalog = catalog,
            expansion = expansion,
            onAliasClick = null,
            onDetailsClick = onEdit,
            onEnabledChange = onEnabledChange,
        )
    }

    item(key = "manual_add") {
        CardSurface(shape = BottomRounded, addTopGap = true) {
            SettingsAddItem(
                label = stringResource(R.string.models_add_custom),
                onClick = onAdd,
            )
        }
    }
}

private fun LazyListScope.fetchedModelSection(
    catalog: ModelCatalog,
    expansion: ProviderExpansion,
    autoFetchedModelGroups: List<ModelProviderGroup>,
    allowSpatialTransitions: Boolean,
    modelSearchQuery: String,
    isSyncingModels: Boolean,
    onSearch: (String) -> Unit,
    onSync: () -> Unit,
    onAlias: (String) -> Unit,
    onEnabledChange: (String, Boolean) -> Unit,
) {
    val normalizedSearchQuery = modelSearchQuery.trim()
    val searchActive = normalizedSearchQuery.isNotEmpty()
    item(key = "section_auto_fetch_title") {
        SectionLabel(
            text = stringResource(R.string.models_auto_fetch),
            firstInPage = false
        )
    }

    item(key = "sync") {
        CardSurface(shape = TopRounded) {
            SettingsItem(
                headlineContent = {
                    Crossfade(
                        targetState = isSyncingModels,
                        animationSpec = tween(durationMillis = 250),
                        label = "modelSyncHeadline",
                    ) { syncing ->
                        Text(
                            stringResource(
                                if (syncing) R.string.models_syncing else R.string.models_sync
                            )
                        )
                    }
                },
                supportingContent = { Text(stringResource(R.string.models_sync_desc)) },
                leadingContent = {
                    Crossfade(
                        targetState = isSyncingModels,
                        animationSpec = tween(durationMillis = 250),
                        label = "modelSyncLeading",
                    ) { syncing ->
                        if (syncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.5.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                },
                modifier = Modifier.clickable { onSync() }
            )
        }
    }

    item(key = "auto_search") {
        CardSurface(shape = MidRounded, addTopGap = true) {
            Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                OutlinedTextField(
                    value = modelSearchQuery,
                    onValueChange = { onSearch(it) },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.models_search_hint)) },
                    leadingIcon = {
                        Icon(Icons.Rounded.Search, contentDescription = null)
                    },
                    trailingIcon = if (modelSearchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { onSearch("") }) {
                                Icon(
                                    Icons.Rounded.Clear,
                                    contentDescription =
                                        stringResource(R.string.models_clear_search),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        disabledBorderColor = Color.Transparent,
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    if (autoFetchedModelGroups.isEmpty()) {
        item(key = "auto_empty") {
            CardSurface(shape = BottomRounded, addTopGap = true) {
                SettingsItem(
                    headlineContent = {
                        Text(
                            stringResource(
                                if (normalizedSearchQuery.isEmpty()) {
                                    R.string.models_auto_empty
                                } else {
                                    R.string.models_search_empty
                                }
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        )
                    },
                    modifier = Modifier.heightIn(min = 64.dp),
                )
            }
        }
    } else {
        modelProviderGroups(
            keyPrefix = "auto",
            groups = autoFetchedModelGroups,
            firstHeaderStartsSection = false,
            lastGroupClosesSection = true,
            allowSpatialTransitions = allowSpatialTransitions,
            searchActive = searchActive,
            catalog = catalog,
            expansion = expansion,
            onAliasClick = onAlias,
            onDetailsClick = null,
            onEnabledChange = onEnabledChange,
        )
    }
}

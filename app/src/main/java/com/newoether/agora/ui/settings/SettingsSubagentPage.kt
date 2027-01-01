package com.newoether.agora.ui.settings

import com.newoether.agora.ui.providerLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.DEFAULT_SUBAGENT_MAX_CONCURRENT
import com.newoether.agora.data.DEFAULT_SUBAGENT_MAX_TOTAL
import com.newoether.agora.data.SUBAGENT_MAX_CONCURRENT_RANGE
import com.newoether.agora.data.SUBAGENT_MAX_TOTAL_RANGE
import com.newoether.agora.data.SubagentCapsuleDisplayModes
import com.newoether.agora.data.modelAliasDisplayName
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.repository.AppearanceSettings
import com.newoether.agora.data.repository.AutomationSettings
import com.newoether.agora.data.repository.ModelSettings
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.model.ModelId
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.optionClickable
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.util.Constants

@Composable
internal fun SettingsSubagentPage(
    automation: AutomationSettings,
    models: ModelSettings,
    providers: ProviderSettings,
    appearance: AppearanceSettings,
    onBack: () -> Unit,
) {
    val subagentToolsEnabled by automation.subagentToolsEnabled.state.collectAsState()
    val subagentDeleteEnabled by automation.subagentDeleteEnabled.state.collectAsState()
    val subagentMaxTotal by automation.subagentMaxTotal.state.collectAsState()
    val subagentMaxConcurrent by automation.subagentMaxConcurrent.state.collectAsState()
    val subagentEnabledModels by models.subagentEnabled.collectAsState()
    val subagentRecommendedModel by models.subagentRecommended.collectAsState()
    val capsuleDisplayMode by appearance.subagentCapsuleDisplayMode.state.collectAsState()
    val enabledModels by models.enabled.collectAsState()
    val modelAliases by models.aliases.collectAsState()
    val customProviders by providers.customProviders.collectAsState()

    SettingsSubagentContent(
        subagentToolsEnabled = subagentToolsEnabled,
        models = SubagentModelSelection(
            subagentEnabledModels = subagentEnabledModels,
            subagentRecommendedModel = subagentRecommendedModel,
            onAddModels = models::addSubagentModels,
            onRemoveModel = models::removeSubagentModel,
            onRecommendedModelChange = models::setSubagentRecommendedModel,
        ),
        catalog = ModelCatalog(
            enabledModels = enabledModels,
            modelAliases = modelAliases,
            customProviders = customProviders,
        ),
        onSubagentToolsEnabledChange = automation.subagentToolsEnabled::set,
        onBack = onBack,
        capsuleDisplayMode = capsuleDisplayMode,
        onCapsuleDisplayModeChange = appearance.subagentCapsuleDisplayMode::set,
        limits = SubagentLimits(
            subagentMaxTotal = subagentMaxTotal,
            subagentMaxConcurrent = subagentMaxConcurrent,
            onSubagentMaxTotalChange = automation.subagentMaxTotal::set,
            onSubagentMaxConcurrentChange = automation.subagentMaxConcurrent::set,
        ),
        subagentDeleteEnabled = subagentDeleteEnabled,
        onSubagentDeleteEnabledChange = automation.subagentDeleteEnabled::set,
    )
}

internal class SubagentModelSelection(
    val subagentEnabledModels: Set<String>?,
    val subagentRecommendedModel: String?,
    val onAddModels: (Set<String>) -> Unit,
    val onRemoveModel: (String) -> Unit,
    val onRecommendedModelChange: (String?) -> Unit,
)

internal class SubagentLimits(
    val subagentMaxTotal: Int = DEFAULT_SUBAGENT_MAX_TOTAL,
    val subagentMaxConcurrent: Int = DEFAULT_SUBAGENT_MAX_CONCURRENT,
    val onSubagentMaxTotalChange: (Int) -> Unit = {},
    val onSubagentMaxConcurrentChange: (Int) -> Unit = {},
)

@Composable
internal fun SettingsSubagentContent(
    subagentToolsEnabled: Boolean,
    catalog: ModelCatalog,
    models: SubagentModelSelection,
    limits: SubagentLimits = SubagentLimits(),
    onSubagentToolsEnabledChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    capsuleDisplayMode: String = SubagentCapsuleDisplayModes.DEFAULT,
    onCapsuleDisplayModeChange: (String) -> Unit = {},
    subagentDeleteEnabled: Boolean = false,
    onSubagentDeleteEnabledChange: (Boolean) -> Unit = {},
) {
    val displayMode = SubagentCapsuleDisplayModes.normalize(capsuleDisplayMode)
    val displayOptions = listOf(
        SubagentCapsuleDisplayModes.INDIVIDUAL to R.string.subagents_capsule_display_individual,
        SubagentCapsuleDisplayModes.GROUPED to R.string.subagents_capsule_display_grouped,
    )

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_subagents),
        onBack = onBack,
        scrollState = rememberSettingsScrollState(),
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_subagents),
                items = buildList {
                    add {
                        SettingsSwitchItem(
                            title = stringResource(R.string.subagents_enable),
                            description = stringResource(R.string.subagents_enable_desc),
                            icon = Icons.Rounded.AccountTree,
                            checked = subagentToolsEnabled,
                            onCheckedChange = onSubagentToolsEnabledChange,
                        )
                    }
                    if (subagentToolsEnabled) add {
                        SettingsSwitchItem(
                            title = stringResource(R.string.subagents_allow_delete),
                            description = stringResource(R.string.subagents_allow_delete_desc),
                            icon = Icons.Rounded.Delete,
                            checked = subagentDeleteEnabled,
                            onCheckedChange = onSubagentDeleteEnabledChange,
                        )
                    }
                },
            )
            if (subagentToolsEnabled) {
                SubagentModelGroups(catalog, models)
            }
            SettingsGroup(
                title = stringResource(R.string.subagents_capsule_display_title),
                items = listOf {
                    SettingsChoiceItem(
                        titleRes = R.string.subagents_capsule_display_title,
                        descRes = R.string.subagents_capsule_display_desc,
                        icon = Icons.Rounded.AccountTree,
                        selected = displayMode,
                        choices = displayOptions,
                        modifier = Modifier.testTag("subagent-capsule-display"),
                    ) { mode ->
                        if (mode != displayMode) onCapsuleDisplayModeChange(mode)
                    }
                },
            )
            SubagentLimitGroup(limits)
        }
    }
}

@Composable
private fun SubagentLimitGroup(
    limits: SubagentLimits,
) {
    SettingsGroup(
        title = stringResource(R.string.subagents_limits_title),
        items = listOf(
            {
                SubagentLimitSlider(
                    value = limits.subagentMaxTotal,
                    valueRange = SUBAGENT_MAX_TOTAL_RANGE,
                    title = R.string.subagents_max_total,
                    description = R.string.subagents_max_total_desc,
                    onValueChange = limits.onSubagentMaxTotalChange,
                    modifier = Modifier.testTag("subagent-max-total"),
                )
            },
            {
                SubagentLimitSlider(
                    value = limits.subagentMaxConcurrent,
                    valueRange = SUBAGENT_MAX_CONCURRENT_RANGE.first..minOf(
                        SUBAGENT_MAX_CONCURRENT_RANGE.last,
                        limits.subagentMaxTotal.coerceIn(SUBAGENT_MAX_TOTAL_RANGE),
                    ),
                    title = R.string.subagents_max_concurrent,
                    description = R.string.subagents_max_concurrent_desc,
                    onValueChange = limits.onSubagentMaxConcurrentChange,
                    modifier = Modifier.testTag("subagent-max-concurrent"),
                )
            },
        ),
    )
}

@Composable
private fun SubagentModelGroups(
    catalog: ModelCatalog,
    models: SubagentModelSelection,
) {
    val (enabledModels, modelAliases, customProviders) = catalog
    val subagentEnabledModels = models.subagentEnabledModels
    val subagentRecommendedModel = models.subagentRecommendedModel
    val allowedModels = remember(subagentEnabledModels, enabledModels) {
        subagentEnabledModels.orEmpty().intersect(enabledModels).sorted()
    }
    val availableToAdd = remember(enabledModels, allowedModels) {
        (enabledModels - allowedModels.toSet()).sorted()
    }
    val recommendedModel = subagentRecommendedModel?.takeIf { it in allowedModels }
    var showRecommendedDialog by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showMenuForModel by remember { mutableStateOf<String?>(null) }
    SettingsGroup(
        title = stringResource(R.string.subagents_recommended_model_title),
        items = listOf {
            val providerName = recommendedModel?.let {
                providerDisplayName(ModelId.parse(it).providerName, customProviders)
            }
            SettingsItem(
                headlineContent = {
                    Text(
                        recommendedModel?.let {
                            modelAliasDisplayName(it, modelAliases, customProviders)
                        } ?: stringResource(R.string.subagents_no_recommended_model),
                        color = if (recommendedModel == null) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else MaterialTheme.colorScheme.onSurface,
                    )
                },
                supportingContent = providerName?.let { provider ->
                    {
                        Text(
                            providerLabel(provider, customProviders),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }
                },
                leadingContent = { SubagentModelIcon(providerName) },
                modifier = Modifier
                    .testTag("subagent-recommended-model")
                    .heightIn(min = 64.dp)
                    .clickable(enabled = allowedModels.isNotEmpty()) {
                        showRecommendedDialog = true
                    },
            )
        },
    )
    SettingsGroup(
        title = stringResource(R.string.subagents_model_list_title),
        items = buildList {
            if (allowedModels.isEmpty()) {
                add {
                    SettingsItem(
                        headlineContent = {
                            Text(
                                stringResource(R.string.subagents_no_models),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(R.string.subagents_no_models_desc),
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        },
                        leadingContent = { SubagentModelIcon(null) },
                        modifier = Modifier.heightIn(min = 64.dp),
                    )
                }
            }
            for (model in allowedModels) {
                add {
                    val providerName = providerDisplayName(
                        ModelId.parse(model).providerName,
                        customProviders,
                    )
                    SettingsItem(
                        headlineContent = {
                            Text(modelAliasDisplayName(model, modelAliases, customProviders))
                        },
                        supportingContent = {
                            Text(
                                providerLabel(providerName, customProviders),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            )
                        },
                        leadingContent = { SubagentModelIcon(providerName) },
                        trailingContent = {
                            Box {
                                IconButton(
                                    onClick = { showMenuForModel = model },
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.MoreVert,
                                        contentDescription = stringResource(R.string.options),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                AgoraDropdownMenu(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                    tonalElevation = 16.dp,
                                    expanded = showMenuForModel == model,
                                    onDismissRequest = { showMenuForModel = null },
                                ) {
                                    AgoraDropdownMenuItem(
                                        text = {
                                            Text(
                                                stringResource(R.string.delete),
                                                color = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                Icons.Rounded.Delete,
                                                null,
                                                tint = MaterialTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            showMenuForModel = null
                                            models.onRemoveModel(model)
                                        },
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .testTag("subagent-model:$model")
                            .clickable { showMenuForModel = model },
                    )
                }
            }
            if (availableToAdd.isNotEmpty()) {
                add {
                    SettingsAddItem(
                        label = stringResource(R.string.subagents_add_models),
                        onClick = { showAddDialog = true },
                    )
                }
            }
        },
    )

    if (showRecommendedDialog) {
        RecommendedModelDialog(catalog, allowedModels, recommendedModel, models.onRecommendedModelChange) {
            showRecommendedDialog = false
        }
    }
    if (showAddDialog) {
        AddSubagentModelsDialog(catalog, availableToAdd, models.onAddModels) { showAddDialog = false }
    }
}

@Composable
private fun RecommendedModelDialog(
    catalog: ModelCatalog,
    allowedModels: List<String>,
    recommendedModel: String?,
    onRecommendedModelChange: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val (_, modelAliases, customProviders) = catalog
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = { onDismiss() },
        title = {
            Text(
                stringResource(R.string.subagents_recommended_model_title),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                item(key = "no-preference") {
                    SettingsItem(
                        headlineContent = {
                            Text(stringResource(R.string.subagents_no_recommended_model))
                        },
                        leadingContent = {
                            RadioButton(
                                selected = recommendedModel == null,
                                onClick = {
                                    onRecommendedModelChange(null)
                                    onDismiss()
                                },
                            )
                        },
                        modifier = Modifier.optionClickable {
                            onRecommendedModelChange(null)
                            onDismiss()
                        },
                    )
                }
                items(allowedModels, key = { it }) { model ->
                    SettingsItem(
                        headlineContent = {
                            Text(
                                modelAliasDisplayName(model, modelAliases, customProviders),
                                fontWeight = if (recommendedModel == model) {
                                    FontWeight.Bold
                                } else FontWeight.Normal,
                            )
                        },
                        supportingContent = {
                            Text(
                                providerLabel(providerDisplayName(ModelId.parse(model).providerName, customProviders), customProviders),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        leadingContent = {
                            RadioButton(
                                selected = recommendedModel == model,
                                onClick = {
                                    onRecommendedModelChange(model)
                                    onDismiss()
                                },
                            )
                        },
                        modifier = Modifier.optionClickable {
                            onRecommendedModelChange(model)
                            onDismiss()
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss() }) {
                Text(stringResource(R.string.provider_cancel))
            }
        },
    )
}

@Composable
private fun AddSubagentModelsDialog(
    catalog: ModelCatalog,
    availableToAdd: List<String>,
    onAddModels: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val (_, modelAliases, customProviders) = catalog
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val selectedAvailable = selected.intersect(availableToAdd.toSet())
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = { onDismiss() },
        title = {
            Text(stringResource(R.string.subagents_add_models_title), fontWeight = FontWeight.Bold)
        },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(availableToAdd, key = { it }) { model ->
                    val checked = model in selected
                    SettingsItem(
                        headlineContent = {
                            Text(modelAliasDisplayName(model, modelAliases, customProviders))
                        },
                        supportingContent = {
                            Text(
                                providerLabel(providerDisplayName(ModelId.parse(model).providerName, customProviders), customProviders),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        },
                        leadingContent = {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = {
                                    selected = if (checked) selected - model else selected + model
                                },
                            )
                        },
                        modifier = Modifier.optionClickable {
                            selected = if (checked) selected - model else selected + model
                        },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onAddModels(selectedAvailable)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.provider_add))
            }
        },
        dismissButton = {
            TextButton(onClick = { onDismiss() }) {
                Text(stringResource(R.string.provider_cancel))
            }
        },
    )
}

@Composable
private fun SubagentModelIcon(providerName: String?) {
    val icon = providerName?.let(::providerIcon) ?: 0
    val tint = if (providerName == null) {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
    } else MaterialTheme.colorScheme.primary
    when {
        providerName == null -> Icon(Icons.Rounded.Layers, null, tint = tint, modifier = Modifier.size(24.dp))
        providerName.equals(Constants.PROVIDER_LOCAL, ignoreCase = true) -> {
            Icon(LocalModelIcon, null, tint = tint, modifier = Modifier.size(24.dp))
        }
        icon != 0 -> Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(24.dp))
        else -> Icon(Icons.Rounded.Api, null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

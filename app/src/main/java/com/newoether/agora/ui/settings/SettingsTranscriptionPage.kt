package com.newoether.agora.ui.settings

import com.newoether.agora.ui.providerLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.modelAliasDisplayName
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.repository.ImagesSettings
import com.newoether.agora.data.repository.ModelSettings
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.ui.common.PersistedSliderFeedbackGate
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.optionClickable
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.util.Constants
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsTranscriptionPage(
    images: ImagesSettings,
    models: ModelSettings,
    providers: ProviderSettings,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    val imageTranscriptionEnabled by images.imageTranscriptionEnabled.state.collectAsState()
    val transcriptionEnabledModels by images.imageTranscriptionEnabledModels.collectAsState()
    val transcriptionModel by images.imageTranscriptionModel.state.collectAsState()
    val batchSize by images.imageTranscriptionBatchSize.state.collectAsState()
    val transcriptionPrompt by images.imageTranscriptionPrompt.state.collectAsState()
    val modelAliases by models.aliases.collectAsState()
    val enabledModels by models.enabled.collectAsState()
    val customProviders by providers.customProviders.collectAsState()
    var showModelDialog by remember { mutableStateOf(false) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showPromptDialog by remember { mutableStateOf(false) }
    var showMenuForModel by remember { mutableStateOf<String?>(null) }
    val catalog = ModelCatalog(enabledModels, modelAliases, customProviders)
    val batchSizeGate = remember {
        PersistedSliderFeedbackGate(
            initialPersisted = batchSize,
            toDisplay = Int::toFloat,
        )
    }
    LaunchedEffect(batchSize) { batchSizeGate.reconcile(batchSize) }
    val showDocFab by documentation.collectAsState()

    val availableToAdd = remember(enabledModels, transcriptionEnabledModels) {
        enabledModels.filter { it !in transcriptionEnabledModels }.sortedBy { it }
    }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_transcription),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("transcription.md") }
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_transcription),
                items = listOf({
                    SettingsItem(
                        headlineContent = {
                            Text(stringResource(R.string.transcription_enable))
                        },
                        supportingContent = {
                            Text(stringResource(R.string.settings_transcription_desc))
                        },
                        leadingContent = {
                            Icon(
                                Icons.Rounded.Image,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = imageTranscriptionEnabled,
                                onCheckedChange =
                                    images.imageTranscriptionEnabled::set,
                            )
                        },
                        modifier = Modifier.clickable {
                            images.imageTranscriptionEnabled.set(
                                !imageTranscriptionEnabled
                            )
                        },
                    )
                }),
            )

            if (imageTranscriptionEnabled) {
                TranscriptionModelGroups(
                    catalog, transcriptionModel, transcriptionEnabledModels, availableToAdd.isNotEmpty(),
                    showMenuForModel, onMenu = { showMenuForModel = it },
                    onChoose = { showModelDialog = true },
                    onAdd = { showAddDialog = true },
                    onRemove = { images.removeImageTranscriptionModel(it) },
                )
                SettingsGroup(
                    title = stringResource(R.string.advanced_title),
                    items = buildList {
                        add {
                            PromptSettingItem(
                                title = stringResource(R.string.transcription_prompt),
                                description = stringResource(R.string.transcription_prompt_desc),
                                prompt = transcriptionPrompt,
                                onClick = { showPromptDialog = true }
                            )
                        }
                        add {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 16.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        Icons.Rounded.Image,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = stringResource(R.string.transcription_batch_size),
                                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                                color = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.weight(1f)
                                            )
                                            Text(
                                                text = batchSizeGate.displayed.toInt().toString(),
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(end = 8.dp)
                                            )
                                        }
                                        Text(
                                            text = stringResource(R.string.transcription_batch_size_desc),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 4.dp)
                                        )
                                        Slider(
                                            value = batchSizeGate.displayed,
                                            onValueChange = batchSizeGate::updateFromGesture,
                                            onValueChangeFinished = {
                                                val committed = batchSizeGate.displayed.toInt()
                                                if (committed == batchSize) {
                                                    batchSizeGate.settleWithoutWrite(
                                                        batchSize,
                                                        committed.toFloat(),
                                                    )
                                                } else {
                                                    batchSizeGate.expectPersisted(
                                                        committed,
                                                        committed.toFloat(),
                                                    )
                                                    images.imageTranscriptionBatchSize.set(committed)
                                                }
                                            },
                                            valueRange = 1f..10f,
                                            steps = 8,
                                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                )
            }
        }
        if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }

    if (showModelDialog) {
        ChooseTranscriptionModel(catalog, transcriptionModel, images.imageTranscriptionModel::set) {
            showModelDialog = false
        }
    }

    if (showAddDialog) {
        AddTranscriptionModels(catalog, availableToAdd, { images.addImageTranscriptionModels(it) }) {
            showAddDialog = false
        }
    }

    if (showPromptDialog) {
        PromptEditDialog(
            title = stringResource(R.string.transcription_prompt),
            initialPrompt = transcriptionPrompt,
            onDismiss = { showPromptDialog = false },
            onSave = { images.imageTranscriptionPrompt.set(it) }
        )
    }
}

@Composable
private fun TranscriptionModelGroups(
    catalog: ModelCatalog,
    transcriptionModel: String?,
    transcriptionEnabledModels: Set<String>,
    canAdd: Boolean,
    showMenuForModel: String?,
    onMenu: (String?) -> Unit,
    onChoose: () -> Unit,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
) {
    val (enabledModels, modelAliases, customProviders) = catalog
        SettingsGroup(
            title = stringResource(R.string.transcription_model),
            items = listOf({
                val displayName = transcriptionModel?.let {
                    modelAliasDisplayName(it, modelAliases, customProviders)
                } ?: stringResource(R.string.transcription_no_model)
                val selectedProvider = transcriptionModel?.let {
                    providerDisplayName(
                        com.newoether.agora.model.ModelId.parse(it).providerName,
                        customProviders,
                    )
                }
                val selectedIconRes = selectedProvider?.let { providerIcon(it) } ?: 0
                val isSelectedLocal = selectedProvider.equals(Constants.PROVIDER_LOCAL, ignoreCase = true)
                SettingsItem(
                    headlineContent = {
                        Text(
                            displayName,
                            color = if (transcriptionModel == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                        )
                    },
                    supportingContent = if (transcriptionModel != null) {
                        { Text(providerLabel(selectedProvider ?: "", customProviders), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) }
                    } else null,
                    leadingContent = {
                        when {
                            transcriptionModel == null -> Icon(Icons.Rounded.Layers, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                            isSelectedLocal -> Icon(LocalModelIcon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                            selectedIconRes != 0 -> Icon(painterResource(selectedIconRes), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                            else -> Icon(Icons.Rounded.Api, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                        }
                    },
                    modifier = Modifier.heightIn(min = 64.dp).clickable(enabled = enabledModels.isNotEmpty()) { onChoose() }
                )
            })
        )

        SettingsGroup(
            title = stringResource(R.string.transcription_enabled_models),
        items = buildList {
            if (transcriptionEnabledModels.isEmpty()) {
                add {
                    SettingsItem(
                        headlineContent = { Text(stringResource(R.string.transcription_no_models_enabled), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                        supportingContent = { Text(stringResource(R.string.transcription_no_models_hint), color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) },
                        leadingContent = { Icon(Icons.Rounded.Layers, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)) },
                        modifier = Modifier.heightIn(min = 64.dp)
                    )
                }
            } else {
                val sorted = transcriptionEnabledModels.toList().sortedBy { it }
                for (model in sorted) {
                    val parsedModel = com.newoether.agora.model.ModelId.parse(model)
                    val displayName = modelAliasDisplayName(
                        model,
                        modelAliases,
                        customProviders,
                    )
                    val providerName = providerDisplayName(
                        parsedModel.providerName,
                        customProviders,
                    )
                    add {
                        val iconRes = providerIcon(providerName)
                        val isLocal = providerName.equals(Constants.PROVIDER_LOCAL, ignoreCase = true)
                        SettingsItem(
                            headlineContent = { Text(displayName) },
                            supportingContent = { Text(providerLabel(providerName, customProviders), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)) },
                            leadingContent = {
                                when {
                                    isLocal -> Icon(LocalModelIcon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                                    iconRes != 0 -> Icon(painterResource(iconRes), null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                                    else -> Icon(Icons.Rounded.Api, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                                }
                            },
                            trailingContent = {
                                Box {
                                    IconButton(onClick = { onMenu(model) }, modifier = Modifier.size(24.dp)) {
                                        Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.options), modifier = Modifier.size(18.dp))
                                    }
                                    AgoraDropdownMenu(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        tonalElevation = 16.dp,
                                        expanded = showMenuForModel == model,
                                        onDismissRequest = { onMenu(null) }
                                    ) {
                                        AgoraDropdownMenuItem(
                                            text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                                            leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                            onClick = {
                                                onMenu(null)
                                                onRemove(model)
                                            }
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.clickable { onMenu(model) }
                        )
                    }
                }
            }
            if (canAdd) {
                add {
                    SettingsAddItem(
                        label = stringResource(R.string.transcription_add_model),
                        onClick = { onAdd() },
                    )
                }
            }
        }
    )
}

@Composable
private fun ChooseTranscriptionModel(
    catalog: ModelCatalog,
    transcriptionModel: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val (enabledModels, modelAliases, customProviders) = catalog
    val enabledModelsList = enabledModels.toList()
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = { onDismiss() },
        title = { Text(stringResource(R.string.transcription_select_model), fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(enabledModelsList, key = { it }) { model ->
                    val dialogParsed = com.newoether.agora.model.ModelId.parse(model)
                    val displayName = modelAliasDisplayName(
                        model,
                        modelAliases,
                        customProviders,
                    )
                    SettingsItem(
                        headlineContent = { Text(displayName, fontWeight = if (transcriptionModel == model) FontWeight.Bold else FontWeight.Normal) },
                        supportingContent = { Text(providerLabel(providerDisplayName(dialogParsed.providerName, customProviders), customProviders), style = MaterialTheme.typography.bodySmall) },
                        leadingContent = {
                            RadioButton(selected = transcriptionModel == model, onClick = {
                                onSelect(model)
                                onDismiss()
                            })
                        },
                        modifier = Modifier.optionClickable {
                            onSelect(model)
                            onDismiss()
                        }
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.provider_cancel)) } }
    )
}

@Composable
private fun AddTranscriptionModels(
    catalog: ModelCatalog,
    availableToAdd: List<String>,
    onAdd: (Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val (_, modelAliases, customProviders) = catalog
    var selected by remember { mutableStateOf(emptySet<String>()) }
    val availableList = availableToAdd
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = { onDismiss() },
        title = { Text(stringResource(R.string.transcription_add_model), fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(modifier = Modifier.fillMaxWidth()) {
                items(availableList, key = { it }) { model ->
                    val addParsed = com.newoether.agora.model.ModelId.parse(model)
                    val displayName = modelAliasDisplayName(
                        model,
                        modelAliases,
                        customProviders,
                    )
                    val checked = model in selected
                    SettingsItem(
                        headlineContent = { Text(displayName) },
                        supportingContent = { Text(providerLabel(providerDisplayName(addParsed.providerName, customProviders), customProviders), style = MaterialTheme.typography.bodySmall) },
                        leadingContent = {
                            Checkbox(checked = checked, onCheckedChange = {
                                selected = if (checked) selected - model else selected + model
                            })
                        },
                        modifier = Modifier.optionClickable {
                            selected = if (checked) selected - model else selected + model
                        }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onAdd(selected)
                onDismiss()
            }) { Text(stringResource(R.string.provider_add)) }
        },
        dismissButton = {
            TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.provider_cancel)) }
        }
    )
}

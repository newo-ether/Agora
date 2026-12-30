package com.newoether.agora.ui.settings

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.modelAliasDisplayName
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.providerNameShownByDefault
import com.newoether.agora.model.ModelId
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.util.noOpBringIntoView
import com.newoether.agora.viewmodel.ChatViewModel

internal class ManualModelDraft(
    provider: MutableState<String>,
    id: MutableState<String>,
    alias: MutableState<String>,
    rawAlias: MutableState<String>,
) {
    var customModelProvider by provider
    var customModelId by id
    var customModelAlias by alias
    var customModelRawAlias by rawAlias
    var showCustomModelDialog by mutableStateOf(false)
    var editingCustomModel by mutableStateOf<String?>(null)
    var deletingCustomModel by mutableStateOf<String?>(null)
    var customModelProviderMenuExpanded by mutableStateOf(false)

    fun ensureProvider(providerChoices: List<String>) {
        if (customModelProvider !in providerChoices) {
            customModelProvider = providerChoices.firstOrNull().orEmpty()
        }
    }

    fun startNew(providerChoices: List<String>) {
        editingCustomModel = null
        customModelId = ""
        customModelAlias = ""
        customModelRawAlias = ""
        ensureProvider(providerChoices)
        showCustomModelDialog = true
    }

    fun startEditing(model: String, catalog: ModelCatalog) {
        val (_, modelAliases, customProviders) = catalog
        val parsed = ModelId.parse(model)
        editingCustomModel = model
        customModelProvider = providerDisplayName(
            parsed.providerName,
            customProviders,
        )
        customModelId = parsed.modelName
        customModelRawAlias = modelAliases[model].orEmpty()
        customModelAlias = modelAliasDisplayName(
            model,
            modelAliases,
            customProviders,
        )
        showCustomModelDialog = true
    }
}

@Composable
internal fun rememberManualModelDraft(): ManualModelDraft {
    val provider = rememberSaveable { mutableStateOf("") }
    val id = rememberSaveable { mutableStateOf("") }
    val alias = rememberSaveable { mutableStateOf("") }
    val rawAlias = rememberSaveable { mutableStateOf("") }
    return remember { ManualModelDraft(provider, id, alias, rawAlias) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ManualModelDraft.CustomModelDialog(
    viewModel: ChatViewModel,
    providerChoices: List<String>,
    catalog: ModelCatalog,
) {
    val (_, modelAliases, customProviders) = catalog
    val customModels by viewModel.settings.models.custom.collectAsState()
    val modelContexts by viewModel.settings.models.contexts.collectAsState()
    val globalContext by viewModel.settings.generation.maxContextWindow.state.collectAsState()
    val modelProviderNames by viewModel.settings.models.providerNames.collectAsState()
    if (!showCustomModelDialog) return
    val originalModelId = editingCustomModel
    val normalizedProvider = customModelProvider.trim()
    val normalizedModelId = customModelId.trim()
    val normalizedAlias = customModelAlias.trim()
    val unchangedDisplayAlias = originalModelId?.let { model ->
        modelAliasDisplayName(model, modelAliases, customProviders)
    }.orEmpty()
    var showProviderNameChoice by remember(originalModelId) {
        mutableStateOf(originalModelId?.let { modelProviderNames[it] })
    }
    val aliasToPersist = if (originalModelId != null) {
        modelAliasToPersist(
            rawAlias = customModelRawAlias,
            initialDisplayAlias = unchangedDisplayAlias,
            editedAlias = customModelAlias,
        )
    } else {
        normalizedAlias
    }
    val pendingModelId = if (
        normalizedProvider.isNotEmpty() &&
        normalizedModelId.isNotEmpty()
    ) {
        ModelId(viewModel.settings.providers.stableReference(normalizedProvider), normalizedModelId).prefixed
    } else {
        ""
    }
    // A fetched model can already have an override when it becomes a custom entry.
    val savedContext = originalModelId?.let(modelContexts::get) ?: modelContexts[pendingModelId]
    val contextDraft = rememberModelContextDraft(originalModelId, savedContext)
    // Until the owner touches the switch it follows the Provider picked in this dialog.
    val showProviderName = showProviderNameChoice
        ?: pendingModelId.takeIf(String::isNotEmpty)?.let(::providerNameShownByDefault)
        ?: false
    val modelAlreadyExists =
        pendingModelId in customModels && pendingModelId != originalModelId
    val canSaveModel = pendingModelId.isNotEmpty() && !modelAlreadyExists && contextDraft.valid

    AlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = {
            customModelProviderMenuExpanded = false
            showCustomModelDialog = false
        },
        title = {
            Text(
                stringResource(
                    if (originalModelId == null) {
                        R.string.models_add_custom
                    } else {
                        R.string.models_edit_custom
                    }
                ),
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                CustomModelProviderPicker(
                    customModelProvider = customModelProvider,
                    customModelProviderMenuExpanded = customModelProviderMenuExpanded,
                    providerChoices = providerChoices,
                    onExpandedChange = { customModelProviderMenuExpanded = it },
                    onProviderChange = { customModelProvider = it },
                )

                Spacer(modifier = Modifier.height(12.dp))

                Box(modifier = Modifier.noOpBringIntoView()) {
                    OutlinedTextField(
                        value = customModelId,
                        onValueChange = { customModelId = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.model_id_label)) },
                        leadingIcon = { Icon(Icons.Rounded.Tag, contentDescription = null) },
                        isError = modelAlreadyExists,
                        supportingText = if (modelAlreadyExists) {
                            { Text(stringResource(R.string.models_custom_exists)) }
                        } else {
                            null
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Box(modifier = Modifier.noOpBringIntoView()) {
                    OutlinedTextField(
                        value = customModelAlias,
                        onValueChange = { customModelAlias = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.models_alias_hint)) },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                ModelProviderNameSwitch(showProviderName) { showProviderNameChoice = it }
                ModelContextField(contextDraft, pendingModelId, globalContext)
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (originalModelId != null) {
                    TextButton(
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error,
                        ),
                        onClick = {
                            customModelProviderMenuExpanded = false
                            showCustomModelDialog = false
                            deletingCustomModel = originalModelId
                        },
                    ) {
                        Text(stringResource(R.string.delete))
                    }
                }

                Spacer(modifier = Modifier.weight(1f))

                TextButton(
                    onClick = {
                        customModelProviderMenuExpanded = false
                        showCustomModelDialog = false
                    }
                ) {
                    Text(stringResource(R.string.provider_cancel))
                }

                TextButton(
                    enabled = canSaveModel,
                    onClick = {
                        if (originalModelId == null) {
                            viewModel.settings.models.addCustomModel(
                                provider = normalizedProvider,
                                modelName = normalizedModelId,
                                alias = aliasToPersist,
                                showProviderName = showProviderName,
                                contextEdit = contextDraft.edit,
                            )
                        } else {
                            viewModel.customModelConfiguration.updateModel(
                                oldModelId = originalModelId,
                                provider = normalizedProvider,
                                modelId = normalizedModelId,
                                alias = aliasToPersist,
                                showProviderName = showProviderName,
                                contextEdit = contextDraft.edit,
                            )
                        }
                        customModelProviderMenuExpanded = false
                        showCustomModelDialog = false
                    },
                ) {
                    Text(
                        stringResource(
                            if (originalModelId == null) {
                                R.string.add
                            } else {
                                R.string.save
                            }
                        )
                    )
                }
            }
        },
    )
}

@Composable
internal fun ManualModelDraft.DeleteModelDialog(
    catalog: ModelCatalog,
    onDelete: (String) -> Unit,
) {
    val (_, modelAliases, customProviders) = catalog
    deletingCustomModel?.let { model ->
        val displayName = modelAliasDisplayName(model, modelAliases, customProviders)
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { deletingCustomModel = null },
            title = {
                Text(
                    stringResource(R.string.models_delete_custom_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.models_delete_custom_text,
                        displayName,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    onClick = {
                        onDelete(model)
                        deletingCustomModel = null
                    },
                ) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingCustomModel = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

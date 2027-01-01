package com.newoether.agora.ui.settings

import com.newoether.agora.ui.providerLabel
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.modelAliasDisplayName
import com.newoether.agora.ui.modelLabel
import com.newoether.agora.data.modelProviderNameShown
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.repository.ModelSettings
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.data.repository.TitlesSettings
import com.newoether.agora.ui.components.optionClickable
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsTitleGenPage(
    titles: TitlesSettings,
    models: ModelSettings,
    providers: ProviderSettings,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
) {
    val titleGenEnabled by titles.titleGenerationEnabled.state.collectAsState()
    val titleGenModel by titles.titleGenerationModel.state.collectAsState()
    val titleGenPrompt by titles.titleGenerationPrompt.state.collectAsState()
    val titleGenNotificationsEnabled by
        titles.titleGenerationNotificationsEnabled.state.collectAsState()
    val modelAliases by models.aliases.collectAsState()
    val modelProviderNames by models.providerNames.collectAsState()
    val enabledModels by models.enabled.collectAsState()
    val customProviders by providers.customProviders.collectAsState()
    var showTitleModelDialog by remember { mutableStateOf(false) }
    var showPromptDialog by remember { mutableStateOf(false) }
    val showDocFab by documentation.collectAsState()

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_title_gen),
        onBack = onBack,
        floatingActionButton = { if (showDocFab) DocumentationFab("title-generation.md") }
    ) {
            SettingsGroupColumn {
                SettingsGroup(
                    title = stringResource(R.string.settings_title_gen),
                    items = buildList {
                        add {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.title_gen_auto)) },
                                supportingContent = { Text(stringResource(R.string.title_gen_auto_desc)) },
                                leadingContent = { Icon(Icons.Rounded.Edit, null, tint = MaterialTheme.colorScheme.primary) },
                                trailingContent = {
                                    Switch(checked = titleGenEnabled, onCheckedChange = { titles.titleGenerationEnabled.set(it) })
                                },
                                modifier = Modifier.clickable { titles.titleGenerationEnabled.set(!titleGenEnabled) }
                            )
                        }
                        if (titleGenEnabled) {
                            add {
                                SettingsItem(
                                    headlineContent = { Text(stringResource(R.string.title_gen_model)) },
                                    supportingContent = {
                                        val displayName = if (titleGenModel == null) stringResource(R.string.title_gen_current_model) else {
                                            modelLabel(titleGenModel!!, modelAliases, customProviders, modelProviderNameShown(titleGenModel, modelProviderNames))
                                        }
                                        Text(displayName)
                                    },
                                    leadingContent = { Icon(Icons.Rounded.Layers, null, tint = MaterialTheme.colorScheme.primary) },
                                    modifier = Modifier.clickable { showTitleModelDialog = true }
                                )
                            }
                        }
                        add {
                            SettingsItem(
                                headlineContent = {
                                    Text(stringResource(R.string.title_gen_notifications))
                                },
                                supportingContent = {
                                    Text(stringResource(R.string.title_gen_notifications_desc))
                                },
                                leadingContent = {
                                    Icon(
                                        Icons.Rounded.Notifications,
                                        null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                trailingContent = {
                                    Switch(
                                        checked = titleGenNotificationsEnabled,
                                        onCheckedChange =
                                            titles.titleGenerationNotificationsEnabled::set,
                                    )
                                },
                                modifier = Modifier.clickable {
                                    titles.titleGenerationNotificationsEnabled.set(
                                        !titleGenNotificationsEnabled,
                                    )
                                },
                            )
                        }
                    }
                )
                SettingsGroup(
                    title = stringResource(R.string.advanced_title),
                    items = listOf({
                        PromptSettingItem(
                            title = stringResource(R.string.title_gen_prompt),
                            description = stringResource(R.string.title_gen_prompt_desc),
                            prompt = titleGenPrompt,
                            onClick = { showPromptDialog = true }
                        )
                    })
                )
            }
            if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }

    if (showTitleModelDialog) {
        val enabledModelsList = enabledModels.toList()
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { showTitleModelDialog = false },
            title = { Text(stringResource(R.string.title_gen_select_model), fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    item {
                        SettingsItem(
                            headlineContent = { Text(stringResource(R.string.title_gen_current_model), fontWeight = if (titleGenModel == null) FontWeight.Bold else FontWeight.Normal) },
                            leadingContent = {
                                RadioButton(selected = titleGenModel == null, onClick = {
                                    titles.titleGenerationModel.set(null)
                                    showTitleModelDialog = false
                                })
                            },
                            modifier = Modifier.optionClickable {
                                titles.titleGenerationModel.set(null)
                                showTitleModelDialog = false
                            }
                        )
                    }
                    items(enabledModelsList, key = { it }) { model ->
                        val titleParsed = com.newoether.agora.model.ModelId.parse(model)
                        val displayName = modelAliasDisplayName(
                            model,
                            modelAliases,
                            customProviders,
                        )
                        SettingsItem(
                            headlineContent = { Text(displayName, fontWeight = if (titleGenModel == model) FontWeight.Bold else FontWeight.Normal) },
                            supportingContent = { Text(providerLabel(providerDisplayName(titleParsed.providerName, customProviders), customProviders), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)) },
                            leadingContent = {
                                RadioButton(selected = titleGenModel == model, onClick = {
                                    titles.titleGenerationModel.set(model)
                                    showTitleModelDialog = false
                                })
                            },
                            modifier = Modifier.optionClickable {
                                titles.titleGenerationModel.set(model)
                                showTitleModelDialog = false
                            }
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showTitleModelDialog = false }) { Text(stringResource(R.string.provider_cancel)) } }
        )
    }

    if (showPromptDialog) {
        PromptEditDialog(
            title = stringResource(R.string.title_gen_prompt),
            initialPrompt = titleGenPrompt,
            onDismiss = { showPromptDialog = false },
            onSave = { titles.titleGenerationPrompt.set(it) }
        )
    }
}

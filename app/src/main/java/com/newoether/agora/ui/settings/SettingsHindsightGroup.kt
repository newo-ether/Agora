package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Label
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.HindsightBanksResult
import com.newoether.agora.data.HindsightMemoryBackend
import com.newoether.agora.data.HindsightScope
import com.newoether.agora.data.repository.setHindsightMemoryApiKey
import com.newoether.agora.data.repository.setHindsightMemoryAutoRecall
import com.newoether.agora.data.repository.setHindsightMemoryAutoRetain
import com.newoether.agora.data.repository.setHindsightMemoryBaseUrl
import com.newoether.agora.data.repository.setHindsightMemoryBankId
import com.newoether.agora.data.repository.setHindsightMemoryConversationTags
import com.newoether.agora.data.repository.setHindsightMemoryGlobalScope
import com.newoether.agora.data.repository.setHindsightMemoryMentalModels
import com.newoether.agora.data.repository.setHindsightMemoryProjectName
import com.newoether.agora.data.repository.setHindsightMemoryRecallBudget
import com.newoether.agora.data.repository.setHindsightMemoryRecallMaxTokens
import com.newoether.agora.data.repository.setHindsightMemoryRetainEveryNTurns
import com.newoether.agora.data.repository.setHindsightMemoryRetainMode
import com.newoether.agora.data.repository.setHindsightMemoryScoping
import com.newoether.agora.data.repository.setHindsightMemoryEnabled
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

/**
 * The Hindsight memory backend section of the memory settings page. Bank selection, scoping,
 * automatic recall/retain and mental models follow the omp backend's knobs.
 */
@Composable
internal fun SettingsHindsightGroup(viewModel: ChatViewModel) {
    val settings by viewModel.settings.hindsightMemory.collectAsState()
    SettingsGroup(
        title = stringResource(R.string.hindsight_memory_title),
        // Like the proxy page, only the master switch shows while the backend is off;
        // nothing below it is actionable then anyway.
        items = buildList {
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.hindsight_memory_enable)) },
                    supportingContent = { Text(stringResource(R.string.hindsight_memory_enable_desc)) },
                    leadingContent = { Icon(Icons.Rounded.Memory, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        Switch(checked = settings.enabled, onCheckedChange = { viewModel.settings.setHindsightMemoryEnabled(it) })
                    },
                    modifier = Modifier.clickable { viewModel.settings.setHindsightMemoryEnabled(!settings.enabled) }
                )
            }
            if (!settings.enabled) return@buildList
            add {
                SettingsIconContent(icon = Icons.Rounded.Link) {
                    HindsightConnectionFields(
                        settings = settings,
                        viewModel = viewModel,
                    )
                }
            }
            add {
                HindsightBankPicker(
                    currentBank = HindsightScope.effectiveBankId(settings),
                    explicitBank = settings.config.bankId.trim(),
                    viewModel = viewModel,
                )
            }
            add {
                SettingsIconContent(icon = Icons.Rounded.Storage) {
                    McpLabeledField(
                        label = stringResource(R.string.hindsight_project_name),
                        value = settings.projectName,
                        onValueChange = { viewModel.settings.setHindsightMemoryProjectName(it) },
                    )
                }
            }
            add {
                SettingsChoiceItem(
                    titleRes = R.string.hindsight_scoping,
                    descRes = R.string.hindsight_scoping_desc,
                    icon = Icons.Rounded.AccountTree,
                    selected = HindsightScope.scoping(settings.scoping),
                    choices = HindsightScope.SCOPINGS.map { scope ->
                        scope to when (scope) {
                            HindsightScope.PER_PROJECT -> R.string.hindsight_scoping_per_project
                            HindsightScope.GLOBAL -> R.string.hindsight_scoping_global
                            else -> R.string.hindsight_scoping_per_project_tagged
                        }
                    },
                    onSelect = { viewModel.settings.setHindsightMemoryScoping(it) },
                )
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.hindsight_global_scope)) },
                    supportingContent = { Text(stringResource(R.string.hindsight_global_scope_desc)) },
                    leadingContent = { Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        Switch(
                            checked = settings.globalScopeEnabled,
                            onCheckedChange = { viewModel.settings.setHindsightMemoryGlobalScope(it) },
                        )
                    },
                    modifier = Modifier.clickable {
                        viewModel.settings.setHindsightMemoryGlobalScope(!settings.globalScopeEnabled)
                    }
                )
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.hindsight_auto_recall)) },
                    supportingContent = { Text(stringResource(R.string.hindsight_auto_recall_desc)) },
                    leadingContent = { Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        Switch(checked = settings.autoRecallEnabled, onCheckedChange = { viewModel.settings.setHindsightMemoryAutoRecall(it) })
                    },
                    modifier = Modifier.clickable { viewModel.settings.setHindsightMemoryAutoRecall(!settings.autoRecallEnabled) }
                )
            }
            add {
                SettingsChoiceItem(
                    titleRes = R.string.hindsight_recall_budget,
                    descRes = R.string.hindsight_recall_budget_desc,
                    icon = Icons.Rounded.Search,
                    selected = HindsightScope.recallBudget(settings.recallBudget),
                    choices = HindsightScope.BUDGETS.map { budget ->
                        budget to when (budget) {
                            "low" -> R.string.hindsight_budget_low
                            "high" -> R.string.hindsight_budget_high
                            else -> R.string.hindsight_budget_mid
                        }
                    },
                    onSelect = { viewModel.settings.setHindsightMemoryRecallBudget(it) },
                )
            }
            add {
                SettingsIconContent(icon = Icons.Rounded.DataObject) {
                    HindsightNumberField(
                        label = stringResource(R.string.hindsight_recall_max_tokens),
                        current = settings.recallMaxTokens,
                        onSave = { viewModel.settings.setHindsightMemoryRecallMaxTokens(it) },
                    )
                }
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.hindsight_auto_retain)) },
                    supportingContent = { Text(stringResource(R.string.hindsight_auto_retain_desc)) },
                    leadingContent = { Icon(Icons.Rounded.Save, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        Switch(checked = settings.autoRetainEnabled, onCheckedChange = { viewModel.settings.setHindsightMemoryAutoRetain(it) })
                    },
                    modifier = Modifier.clickable { viewModel.settings.setHindsightMemoryAutoRetain(!settings.autoRetainEnabled) }
                )
            }
            add {
                SettingsIconContent(icon = Icons.Rounded.Repeat) {
                    HindsightNumberField(
                        label = stringResource(R.string.hindsight_retain_every_n),
                        current = settings.retainEveryNTurns,
                        onSave = { viewModel.settings.setHindsightMemoryRetainEveryNTurns(it) },
                    )
                }
            }
            add {
                SettingsChoiceItem(
                    titleRes = R.string.hindsight_retain_mode,
                    descRes = R.string.hindsight_retain_mode_desc,
                    icon = Icons.Rounded.Description,
                    selected = HindsightScope.retainMode(settings.retainMode),
                    choices = HindsightScope.RETAIN_MODES.map { mode ->
                        mode to if (mode == HindsightScope.RETAIN_MODE_LAST_TURN) {
                            R.string.hindsight_retain_mode_last
                        } else {
                            R.string.hindsight_retain_mode_full
                        }
                    },
                    onSelect = { viewModel.settings.setHindsightMemoryRetainMode(it) },
                )
            }
            add {
                SettingsIconContent(icon = Icons.Rounded.Label) {
                    HindsightTagField(
                        current = settings.conversationTags,
                        onSave = { viewModel.settings.setHindsightMemoryConversationTags(it.joinToString(",")) },
                    )
                }
            }
            add {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.hindsight_mental_models)) },
                    supportingContent = { Text(stringResource(R.string.hindsight_mental_models_desc)) },
                    leadingContent = { Icon(Icons.Rounded.Psychology, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        Switch(checked = settings.mentalModelsEnabled, onCheckedChange = { viewModel.settings.setHindsightMemoryMentalModels(it) })
                    },
                    modifier = Modifier.clickable { viewModel.settings.setHindsightMemoryMentalModels(!settings.mentalModelsEnabled) }
                )
            }
        }
    )
}

@Composable
private fun HindsightBankPicker(currentBank: String, explicitBank: String, viewModel: ChatViewModel) {
    val backend = remember { HindsightMemoryBackend() }
    val settings by viewModel.settings.hindsightMemory.collectAsState()
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var manualDialog by remember { mutableStateOf(false) }
    var manualDraft by remember { mutableStateOf("") }
    var banks by remember { mutableStateOf<HindsightBanksResult?>(null) }
    var loading by remember { mutableStateOf(false) }

    fun loadBanks() {
        if (loading) return
        loading = true
        scope.launch {
            val snapshot = settings
            banks = backend.listBanks(snapshot.config.copy(bankId = ""), snapshot.recallTimeoutMs)
            loading = false
        }
    }
    SettingsItem(
        headlineContent = { Text(stringResource(R.string.hindsight_bank)) },
        supportingContent = {
            Text(
                stringResource(R.string.hindsight_bank_current, currentBank) + " · " + stringResource(
                    if (explicitBank.isEmpty()) R.string.hindsight_bank_mode_auto else R.string.hindsight_bank_mode_manual,
                )
            )
        },
        leadingContent = { Icon(Icons.Rounded.Storage, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = {
            Box {
                TextButton(onClick = { loadBanks(); expanded = true }) {
                    Icon(Icons.Rounded.Refresh, stringResource(R.string.hindsight_bank_refresh))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.hindsight_bank_pick))
                }
                AgoraDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    AgoraDropdownMenuItem(
                        text = { Text(stringResource(R.string.hindsight_bank_manual)) },
                        onClick = {
                            manualDraft = explicitBank
                            manualDialog = true
                            expanded = false
                        },
                    )
                    val result = banks
                    when {
                        loading -> AgoraDropdownMenuItem(text = { Text(stringResource(R.string.hindsight_bank_loading)) }, onClick = {})
                        result == null -> AgoraDropdownMenuItem(text = { Text(stringResource(R.string.hindsight_bank_loading)) }, onClick = {})
                        result.banks.isEmpty() -> AgoraDropdownMenuItem(
                            text = { Text(result.error ?: stringResource(R.string.hindsight_bank_empty)) },
                            onClick = {},
                        )

                        else -> result.banks.forEach { bank ->
                            AgoraDropdownMenuItem(
                                text = {
                                    Text(
                                        if (bank.name.isBlank()) bank.id
                                        else "${bank.name} (${"${bank.id}"} · ${bank.factCount})",
                                    )
                                },
                                onClick = {
                                    viewModel.settings.setHindsightMemoryBankId(bank.id)
                                    expanded = false
                                },
                            )
                        }
                    }
                    if (explicitBank.isNotEmpty()) {
                        AgoraDropdownMenuItem(
                            text = { Text(stringResource(R.string.hindsight_bank_reset)) },
                            onClick = {
                                viewModel.settings.setHindsightMemoryBankId("")
                                expanded = false
                            },
                        )
                    }
                }
            }
        },
    )
    if (manualDialog) {
        AlertDialog(
            onDismissRequest = { manualDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text(stringResource(R.string.hindsight_bank)) },
            text = {
                OutlinedTextField(
                    value = manualDraft,
                    onValueChange = { manualDraft = it },
                    label = { Text(stringResource(R.string.hindsight_memory_bank_id)) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.settings.setHindsightMemoryBankId(manualDraft.trim())
                        manualDialog = false
                    },
                ) { Text(stringResource(R.string.save)) }
            },
            dismissButton = {
                TextButton(onClick = { manualDialog = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun HindsightNumberField(label: String, current: Int, onSave: (Int) -> Unit) {
    var text by remember(current) { mutableStateOf(current.toString()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        McpLabeledField(
            label = label,
            value = text,
            onValueChange = { text = it },
            keyboardType = KeyboardType.Number,
        )
        TextButton(
            onClick = { onSave(text.trim().toIntOrNull()?.coerceAtLeast(1) ?: current) },
            enabled = text.trim().toIntOrNull() != null && text.trim().toIntOrNull() != current,
        ) { Text(stringResource(R.string.save)) }
    }
}

@Composable
private fun HindsightTagField(current: List<String>, onSave: (List<String>) -> Unit) {
    var text by remember(current) { mutableStateOf(current.joinToString(", ")) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        McpLabeledField(
            label = stringResource(R.string.hindsight_conversation_tags),
            value = text,
            onValueChange = { text = it },
        )
        Text(
            stringResource(R.string.hindsight_conversation_tags_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = { onSave(HindsightScope.parseTags(text)) }) { Text(stringResource(R.string.save)) }
    }
}

@Composable
private fun HindsightConnectionFields(
    settings: com.newoether.agora.data.HindsightMemorySettings,
    viewModel: ChatViewModel,
) {
    var url by remember(settings.config.baseUrl) { mutableStateOf(settings.config.baseUrl) }
    var apiKey by remember(settings.config.apiKey) { mutableStateOf(settings.config.apiKey) }
    val changed = url.trim() != settings.config.baseUrl.trim() || apiKey != settings.config.apiKey
    val urlValid = url.isBlank() || url.trim().startsWith("http://") || url.trim().startsWith("https://")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        McpLabeledField(
            label = stringResource(R.string.hindsight_memory_base_url),
            value = url,
            onValueChange = { url = it },
            isError = !urlValid,
            keyboardType = KeyboardType.Uri,
            placeholder = "https://api.hindsight.ai",
        )
        McpLabeledField(
            label = stringResource(R.string.hindsight_memory_api_key),
            value = apiKey,
            onValueChange = { apiKey = it },
            password = true,
        )
        TextButton(
            onClick = {
                viewModel.settings.setHindsightMemoryBaseUrl(url.trim())
                viewModel.settings.setHindsightMemoryApiKey(apiKey)
            },
            enabled = urlValid && changed,
        ) {
            Icon(Icons.Rounded.Save, stringResource(R.string.save))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.save))
        }
    }
}

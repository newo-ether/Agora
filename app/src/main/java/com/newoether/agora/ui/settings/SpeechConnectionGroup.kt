package com.newoether.agora.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

@Composable
internal fun SpeechConnectionGroup(
    baseUrl: String,
    apiKey: String,
    model: String,
    models: List<String>,
    modelHint: String,
    savedKeyProvider: String?,
    useSavedKey: Boolean,
    onUrl: (String) -> Unit,
    onKey: (String) -> Unit,
    onUseSavedKey: (Boolean) -> Unit,
    onModel: (String) -> Unit,
    provider: @Composable () -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.speech_connection),
        items = buildList {
            add { provider() }
            add {
                SettingsIconContent(icon = Icons.Rounded.Link) {
                    McpLabeledField(
                        label = stringResource(R.string.speech_base_url),
                        value = baseUrl,
                        onValueChange = onUrl,
                        keyboardType = KeyboardType.Uri,
                        placeholder = "https://api.example.com/v1",
                    )
                }
            }
            if (savedKeyProvider != null) {
                add {
                    SettingsSwitchItem(
                        title = stringResource(R.string.embedding_use_saved_key, savedKeyProvider),
                        description = stringResource(R.string.speech_use_saved_key_desc),
                        icon = Icons.Rounded.VpnKey,
                        checked = useSavedKey,
                        onCheckedChange = onUseSavedKey,
                    )
                }
            }
            if (savedKeyProvider == null || !useSavedKey) {
                add {
                    SettingsIconContent(icon = Icons.Rounded.VpnKey) {
                        McpLabeledField(
                            label = stringResource(R.string.embedding_api_key),
                            value = apiKey,
                            onValueChange = onKey,
                            password = true,
                            placeholder = stringResource(R.string.embedding_api_key_hint),
                        )
                    }
                }
            }
            add {
                SettingsIconContent(icon = Icons.Rounded.Tag) {
                    var modelMenu by remember { mutableStateOf(false) }
                    McpLabeledField(
                        label = stringResource(R.string.model_id_label),
                        value = model,
                        onValueChange = onModel,
                        placeholder = modelHint,
                        trailingContent = if (models.size > 1) {
                            {
                                Box {
                                    IconButton(onClick = { modelMenu = true }) {
                                        Icon(Icons.Rounded.ArrowDropDown, stringResource(R.string.speech_model_presets))
                                    }
                                    AgoraDropdownMenu(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        tonalElevation = 16.dp,
                                        expanded = modelMenu,
                                        onDismissRequest = { modelMenu = false },
                                    ) {
                                        models.forEach { model ->
                                            AgoraDropdownMenuItem(
                                                text = { Text(model) },
                                                onClick = {
                                                    onModel(model)
                                                    modelMenu = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        },
                    )
                }
            }
        },
    )
}

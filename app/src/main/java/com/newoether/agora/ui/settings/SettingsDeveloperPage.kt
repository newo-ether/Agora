package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.diagnostics.DeveloperDiagnostics
import com.newoether.agora.viewmodel.ChatViewModel
import kotlinx.coroutines.launch

@Composable
fun SettingsDeveloperPage(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
    onDisabled: () -> Unit,
) {
    val coroutineScope = rememberCoroutineScope()
    val developerModeEnabled by viewModel.settings.application.developerOptionsEnabled.state.collectAsState()
    val debugModelEnabled by viewModel.settings.application.debugModelEnabled.state.collectAsState()
    val voicePhaseLabelEnabled by viewModel.settings.application.voicePhaseLabelEnabled.state.collectAsState()
    var showCapturePage by rememberSaveable { mutableStateOf(false) }
    var showDisableDialog by rememberSaveable { mutableStateOf(false) }
    val exportFailedMessage = stringResource(R.string.developer_options_export_failed)

    BackHandler(enabled = showCapturePage) {
        showCapturePage = false
    }

    if (showDisableDialog) {
        AlertDialog(
            onDismissRequest = { showDisableDialog = false },
            icon = { Icon(Icons.Rounded.BugReport, contentDescription = null) },
            title = { Text(stringResource(R.string.developer_options_disable_title)) },
            text = { Text(stringResource(R.string.developer_options_disable_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDisableDialog = false
                        coroutineScope.launch {
                            DeveloperDiagnostics.disableAndClear()
                            viewModel.settings
                                .application.developerOptionsEnabled.set(false)
                                .join()
                            onDisabled()
                        }
                    },
                ) {
                    Text(stringResource(R.string.developer_options_disable_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableDialog = false }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }

    GuardedAnimatedContent(
        targetState = showCapturePage,
        forward = showCapturePage,
    ) { captureVisible ->
        if (captureVisible) {
            SettingsSecondaryPane {
                SettingsDeveloperCapturePage(
                    onBack = { showCapturePage = false },
                    onExportFailed = { viewModel.emitSnackbar(exportFailedMessage) },
                )
            }
        } else {
            CollapsingSettingsScaffold(
                title = stringResource(R.string.developer_options_title),
                onBack = onBack,
            ) {
                SettingsGroupColumn {
                    SettingsGroup(
                        title = stringResource(R.string.developer_options_features_group),
                        items = listOf(
                            {
                                SettingsItem(
                                    modifier = Modifier.clickable(enabled = developerModeEnabled) {
                                        showDisableDialog = true
                                    },
                                    headlineContent = {
                                        Text(stringResource(R.string.settings_developer))
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.developer_options_mode_description,
                                            ),
                                        )
                                    },
                                    leadingContent = {
                                        Icon(Icons.Rounded.BugReport, contentDescription = null)
                                    },
                                    trailingContent = {
                                        Switch(
                                            checked = developerModeEnabled,
                                            onCheckedChange = { checked ->
                                                if (!checked) {
                                                    showDisableDialog = true
                                                }
                                            },
                                        )
                                    },
                                )
                            },
                            {
                                SettingsItem(
                                    modifier = Modifier.clickable {
                                        showCapturePage = true
                                    },
                                    headlineContent = {
                                        Text(stringResource(R.string.developer_options_capture))
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.developer_options_capture_description,
                                            ),
                                        )
                                    },
                                    leadingContent = {
                                        Icon(Icons.Rounded.Visibility, contentDescription = null)
                                    },
                                )
                            },
                            {
                                SettingsItem(
                                    modifier = Modifier.clickable(enabled = developerModeEnabled) {
                                        viewModel.settings.application.debugModelEnabled.set(!debugModelEnabled)
                                    },
                                    headlineContent = {
                                        Text(
                                            stringResource(
                                                R.string.developer_options_debug_model,
                                            ),
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.developer_options_debug_model_description,
                                            ),
                                        )
                                    },
                                    leadingContent = {
                                        Icon(Icons.Rounded.Science, contentDescription = null)
                                    },
                                    trailingContent = {
                                        Switch(
                                            checked = debugModelEnabled,
                                            enabled = developerModeEnabled,
                                            onCheckedChange = viewModel.settings.application.debugModelEnabled::set,
                                        )
                                    },
                                )
                            },
                            {
                                SettingsItem(
                                    modifier = Modifier.clickable(enabled = developerModeEnabled) {
                                        viewModel.settings.application.voicePhaseLabelEnabled.set(!voicePhaseLabelEnabled)
                                    },
                                    headlineContent = {
                                        Text(
                                            stringResource(
                                                R.string.developer_options_voice_phase_label,
                                            ),
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.developer_options_voice_phase_label_description,
                                            ),
                                        )
                                    },
                                    leadingContent = {
                                        Icon(Icons.Rounded.GraphicEq, contentDescription = null)
                                    },
                                    trailingContent = {
                                        Switch(
                                            checked = voicePhaseLabelEnabled,
                                            enabled = developerModeEnabled,
                                            onCheckedChange = viewModel.settings.application.voicePhaseLabelEnabled::set,
                                        )
                                    },
                                )
                            },
                        ),
                    )
                }
            }
        }
    }
}

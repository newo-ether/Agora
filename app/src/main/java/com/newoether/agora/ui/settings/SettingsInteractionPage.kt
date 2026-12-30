package com.newoether.agora.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.viewmodel.ChatViewModel

/**
 * Settings for the ways the assistant interrupts the user: right now the `ask_user` tool, which
 * puts a decision back to the user instead of guessing at it.
 */
@Composable
fun SettingsInteractionPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val askUserEnabled by viewModel.settings.tools.askUserEnabled.state.collectAsState()
    val timeoutMinutes by viewModel.settings.tools.askUserTimeoutMinutes.state.collectAsState()
    SettingsInteractionContent(
        askUserEnabled = askUserEnabled,
        timeoutMinutes = timeoutMinutes,
        onEnabledChange = viewModel.settings.tools.askUserEnabled::set,
        onTimeoutChange = viewModel.settings.tools.askUserTimeoutMinutes::set,
        onBack = onBack,
    )
}

@Composable
internal fun SettingsInteractionContent(
    askUserEnabled: Boolean,
    timeoutMinutes: Int,
    onEnabledChange: (Boolean) -> Unit,
    onTimeoutChange: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val scrollState = rememberSettingsScrollState()
    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_interaction),
        onBack = onBack,
        scrollState = scrollState,
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_interaction),
                items = buildList {
                    add {
                        SettingsSwitchItem(
                            title = stringResource(R.string.ask_user_enable),
                            description = stringResource(R.string.ask_user_enable_desc),
                            icon = Icons.AutoMirrored.Outlined.HelpOutline,
                            checked = askUserEnabled,
                            onCheckedChange = onEnabledChange,
                        )
                    }
                    add {
                        InteractionTimeoutSlider(
                            value = timeoutMinutes,
                            onValueChange = onTimeoutChange,
                        )
                    }
                },
            )
        }
    }
}

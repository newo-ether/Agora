package com.newoether.agora.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import com.newoether.agora.R
import com.newoether.agora.viewmodel.ChatViewModel

@Composable
fun SettingsTodoPage(viewModel: ChatViewModel, onBack: () -> Unit) {
    val todoEnabled by viewModel.settings.tools.todoEnabled.state.collectAsState()
    val goal by viewModel.settings.plan.goalEnabled.state.collectAsState()
    val inject by viewModel.settings.plan.planAfterCompact.state.collectAsState()
    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_todo),
        onBack = onBack,
        scrollState = rememberSettingsScrollState(),
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.settings_todo),
                items = listOf(
                    {
                        SettingsSwitchItem(
                            title = stringResource(R.string.todo_enable),
                            description = stringResource(R.string.todo_enable_desc),
                            icon = Icons.Rounded.Checklist,
                            checked = todoEnabled,
                            onCheckedChange = viewModel.settings.tools.todoEnabled::set,
                        )
                    },
                    {
                        SettingsSwitchItem(
                            title = stringResource(R.string.goal_enable),
                            description = stringResource(R.string.goal_enable_desc),
                            icon = Icons.Rounded.Flag,
                            checked = goal,
                            onCheckedChange = viewModel.settings.plan.goalEnabled::set,
                        )
                    },
                    {
                        SettingsSwitchItem(
                            title = stringResource(R.string.plan_inject),
                            description = stringResource(R.string.plan_inject_desc),
                            icon = Icons.Rounded.NoteAdd,
                            checked = inject,
                            onCheckedChange = viewModel.settings.plan.planAfterCompact::set,
                        )
                    },
                ),
            )
        }
    }
}

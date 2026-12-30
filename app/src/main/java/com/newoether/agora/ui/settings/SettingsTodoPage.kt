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
import com.newoether.agora.data.repository.PlanSettings
import com.newoether.agora.data.repository.ToolsSettings

@Composable
internal fun SettingsTodoPage(
    tools: ToolsSettings,
    plan: PlanSettings,
    onBack: () -> Unit,
) {
    val todoEnabled by tools.todoEnabled.state.collectAsState()
    val goal by plan.goalEnabled.state.collectAsState()
    val inject by plan.planAfterCompact.state.collectAsState()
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
                            onCheckedChange = tools.todoEnabled::set,
                        )
                    },
                    {
                        SettingsSwitchItem(
                            title = stringResource(R.string.goal_enable),
                            description = stringResource(R.string.goal_enable_desc),
                            icon = Icons.Rounded.Flag,
                            checked = goal,
                            onCheckedChange = plan.goalEnabled::set,
                        )
                    },
                    {
                        SettingsSwitchItem(
                            title = stringResource(R.string.plan_inject),
                            description = stringResource(R.string.plan_inject_desc),
                            icon = Icons.Rounded.NoteAdd,
                            checked = inject,
                            onCheckedChange = plan.planAfterCompact::set,
                        )
                    },
                ),
            )
        }
    }
}

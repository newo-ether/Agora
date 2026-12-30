package com.newoether.agora.ui.settings

import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
                    { PlanSetting(Icons.Rounded.Checklist, R.string.todo_enable, R.string.todo_enable_desc,
                        todoEnabled, viewModel.settings.tools.todoEnabled::set) },
                    { PlanSetting(Icons.Rounded.Flag, R.string.goal_enable, R.string.goal_enable_desc,
                        goal, viewModel.settings.plan.goalEnabled::set) },
                    { PlanSetting(Icons.Rounded.NoteAdd, R.string.plan_inject, R.string.plan_inject_desc,
                        inject, viewModel.settings.plan.planAfterCompact::set) },
                ),
            )
        }
    }
}

@Composable
private fun PlanSetting(
    icon: ImageVector, title: Int, description: Int, enabled: Boolean, onChange: (Boolean) -> Unit,
) {
    SettingsItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(description)) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(checked = enabled, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = enabled, role = Role.Switch, onValueChange = onChange),
    )
}

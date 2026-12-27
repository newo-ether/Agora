package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.sheetOptionClickable
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet

private val counts = (0..GenerationRetries.MAX_COUNT).toList()

@Composable
internal fun GenerationRetryGroup(
    options: GenerationRetries,
    onChange: ((GenerationRetries) -> GenerationRetries) -> Unit,
) {
    var showConditions by rememberSaveable { mutableStateOf(false) }
    SettingsGroup(
        title = stringResource(R.string.gen_retry_title),
        items = listOf(
            {
                SettingsPresetSlider(
                    persistedValue = options.count,
                    presets = counts,
                    icon = Icons.Rounded.Refresh,
                    title = stringResource(R.string.gen_retry_count),
                    description = stringResource(R.string.gen_retry_count_desc),
                    label = { if (it == 0) stringResource(R.string.gen_retry_off) else it.toString() },
                    onValueChange = { count -> onChange { it.copy(count = count) } },
                )
            },
            {
                SettingsItem(
                    modifier = Modifier.clickable(role = Role.Button) { showConditions = true },
                    headlineContent = { Text(stringResource(R.string.gen_retry_conditions)) },
                    supportingContent = {
                        Text(stringResource(if (options.conditions.isEmpty()) R.string.gen_retry_none
                            else R.string.gen_retry_conditions_desc))
                    },
                    leadingContent = {
                        Icon(Icons.Rounded.FilterList, null, tint = MaterialTheme.colorScheme.primary)
                    },
                    trailingContent = {
                        Text(
                            stringResource(R.string.gen_retry_selected, options.conditions.size, RetryCondition.entries.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                )
            },
            {
                SettingsPresetSlider(
                    persistedValue = options.cooldownSeconds,
                    presets = GenerationRetries.cooldownPresets,
                    icon = Icons.Outlined.Timer,
                    title = stringResource(R.string.gen_retry_wait),
                    description = stringResource(R.string.gen_retry_wait_desc),
                    label = {
                        if (it == 0) stringResource(R.string.gen_retry_auto)
                        else stringResource(R.string.gen_retry_seconds, it)
                    },
                    onValueChange = { seconds -> onChange { it.copy(cooldownSeconds = seconds) } },
                )
            },
        ),
    )
    if (showConditions) {
        RetryConditionSheet(
            selected = options.conditions,
            onChange = { change -> onChange { it.copy(conditions = change(it.conditions)) } },
            onDismiss = { showConditions = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RetryConditionSheet(
    selected: Set<RetryCondition>,
    onChange: ((Set<RetryCondition>) -> Set<RetryCondition>) -> Unit,
    onDismiss: () -> Unit,
) {
    MotionAwareModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        DialogWindowEdgeToEdge()
        val all = selected.size == RetryCondition.entries.size
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.gen_retry_conditions),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            TextButton(onClick = { onChange { if (all) emptySet() else RetryCondition.all } }) {
                Text(stringResource(if (all) R.string.deselect_all else R.string.select_all))
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
            RetryCondition.entries.forEach { condition ->
                val checked = condition in selected
                SettingsItem(
                    headlineContent = { Text(stringResource(condition.label())) },
                    leadingContent = condition.httpCode?.let { code ->
                        @Composable {
                            Text(
                                code.toString(), modifier = Modifier.widthIn(min = 36.dp),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    },
                    trailingContent = { Checkbox(checked, onCheckedChange = null) },
                    startPadding = SETTINGS_ITEM_SHEET_PADDING,
                    endPadding = SETTINGS_ITEM_SHEET_PADDING,
                    modifier = Modifier
                        .sheetOptionClickable(role = Role.Checkbox) {
                            onChange { current -> if (condition in current) current - condition else current + condition }
                        }
                        .semantics { toggleableState = ToggleableState(checked) },
                )
                if (condition == RetryCondition.OVERLOADED) {
                    HorizontalDivider(Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun RetryCondition.label() = when (this) {
    RetryCondition.REQUEST_TIMEOUT -> R.string.gen_retry_408
    RetryCondition.TOO_EARLY -> R.string.gen_retry_425
    RetryCondition.RATE_LIMIT -> R.string.gen_retry_429
    RetryCondition.SERVER_ERROR -> R.string.gen_retry_500
    RetryCondition.BAD_GATEWAY -> R.string.gen_retry_502
    RetryCondition.UNAVAILABLE -> R.string.gen_retry_503
    RetryCondition.GATEWAY_TIMEOUT -> R.string.gen_retry_504
    RetryCondition.OVERLOADED -> R.string.gen_retry_529
    RetryCondition.CONNECTION -> R.string.gen_retry_connection
    RetryCondition.TIMEOUT -> R.string.gen_retry_timeout
    RetryCondition.INTERRUPTED -> R.string.gen_retry_interrupted
    RetryCondition.UPSTREAM -> R.string.gen_retry_upstream
}

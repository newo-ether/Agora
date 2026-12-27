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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition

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
                    presets = GenerationRetries.countPresets,
                    icon = Icons.Rounded.Refresh,
                    title = stringResource(R.string.gen_retry_count),
                    description = stringResource(R.string.gen_retry_count_desc),
                    label = {
                        when (it) {
                            0 -> stringResource(R.string.gen_retry_off)
                            GenerationRetries.UNLIMITED -> stringResource(R.string.gen_retry_unlimited)
                            else -> it.toString()
                        }
                    },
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
        RetryConditionDialog(
            selected = options.conditions,
            onChange = { change -> onChange { it.copy(conditions = change(it.conditions)) } },
            onDismiss = { showConditions = false },
        )
    }
}

@Composable
private fun RetryConditionDialog(
    selected: Set<RetryCondition>,
    onChange: ((Set<RetryCondition>) -> Set<RetryCondition>) -> Unit,
    onDismiss: () -> Unit,
) {
    val all = selected.size == RetryCondition.entries.size
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gen_retry_conditions)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                RetryCondition.entries.forEach { condition ->
                    val checked = condition in selected
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .toggleable(value = checked, role = Role.Checkbox) {
                                onChange { current ->
                                    if (condition in current) current - condition else current + condition
                                }
                            }
                            .heightIn(min = 48.dp)
                            .padding(vertical = 6.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        condition.httpCode?.let { code ->
                            Text(code.toString(), modifier = Modifier.widthIn(min = 32.dp),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold)
                        }
                        Text(stringResource(condition.label()), Modifier.weight(1f))
                        Checkbox(checked, onCheckedChange = null)
                    }
                    if (condition == RetryCondition.OVERLOADED) {
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { onChange { if (all) emptySet() else RetryCondition.all } }) {
                Text(stringResource(if (all) R.string.deselect_all else R.string.select_all))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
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

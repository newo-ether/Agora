package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

/** Resource-backed choices use the same popup as formatted and numeric settings. */
@Composable
internal fun SettingsChoiceItem(
    titleRes: Int,
    descRes: Int,
    icon: ImageVector,
    selected: String,
    choices: List<Pair<String, Int>>,
    enabled: (String) -> Boolean = { true },
    supporting: String? = null,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit,
) {
    SettingsChoiceItem(
        title = stringResource(titleRes),
        description = supporting ?: stringResource(descRes),
        icon = icon,
        selected = selected,
        choices = choices.map { (key, label) -> key to stringResource(label) },
        enabled = enabled,
        modifier = modifier,
        onSelect = onSelect,
    )
}

/** Keep the current value and the menu anchor in the same end-aligned slot. */
@Composable
internal fun <T> SettingsChoiceItem(
    title: String,
    description: String,
    icon: ImageVector,
    selected: T,
    choices: List<Pair<T, String>>,
    modifier: Modifier = Modifier,
    selectedLabel: String = choices.firstOrNull { it.first == selected }?.second.orEmpty(),
    enabled: (T) -> Boolean = { true },
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    SettingsItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(description) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = {
            Box {
                Text(
                    selectedLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.width(96.dp).padding(end = 4.dp),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AgoraDropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    tonalElevation = 16.dp,
                ) {
                    choices.forEach { (key, label) ->
                        val available = enabled(key)
                        val isSelected = selected == key
                        val disabled = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        AgoraDropdownMenuItem(
                            text = { Text(label, color = if (available) MaterialTheme.colorScheme.onSurface else disabled) },
                            modifier = Modifier.semantics { this.selected = isSelected },
                            enabled = available,
                            leadingIcon = {
                                if (isSelected) Icon(
                                    Icons.Rounded.Check, null,
                                    tint = if (available) MaterialTheme.colorScheme.primary else disabled,
                                )
                            },
                            onClick = {
                                if (available) {
                                    expanded = false
                                    onSelect(key)
                                }
                            },
                        )
                    }
                }
            }
        },
        modifier = modifier.clickable(role = Role.Button) { expanded = true },
    )
}

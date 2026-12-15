package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.AttachmentModes
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

internal fun embedLabel(type: String) = when (type) {
    "image" -> R.string.delivery_image
    "video" -> R.string.delivery_frames
    "pdf" -> R.string.delivery_pages
    else -> R.string.delivery_text
}

@Composable
internal fun AttachmentDefaultsGroup(
    modes: AttachmentModes, enabled: Boolean, available: Boolean,
    onSelect: (String, Boolean) -> Unit,
) {
    val rows = listOf(
        Triple("image", stringResource(R.string.photos), Icons.Rounded.Image),
        Triple("video", stringResource(R.string.videos), Icons.Rounded.Videocam),
        Triple("pdf", "PDF", Icons.Rounded.PictureAsPdf),
        Triple("file", stringResource(R.string.delivery_files), Icons.Rounded.AttachFile),
    )
    Column {
        SettingsGroup(title = stringResource(R.string.attachments_group_title), bottomPadding = 0.dp,
            items = rows.map { (type, title, icon) ->
                @Composable {
                    var expanded by remember(available) { mutableStateOf(false) }
                    val link = modes.link(type)
                    SettingsItem(
                        headlineContent = { Text(title) },
                        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
                        trailingContent = {
                            Box {
                                val label = when {
                                    !enabled || !link -> embedLabel(type)
                                    !available -> R.string.delivery_pending
                                    else -> R.string.delivery_link
                                }
                                Text(stringResource(label), style = MaterialTheme.typography.labelLarge,
                                    color = if (available) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.widthIn(max = 150.dp))
                                if (available) AgoraDropdownMenu(
                                    expanded = expanded, onDismissRequest = { expanded = false },
                                    containerColor = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 16.dp,
                                ) {
                                    listOf(true, false).forEach { option ->
                                        AgoraDropdownMenuItem(
                                            text = { Text(stringResource(if (option) R.string.delivery_link else embedLabel(type))) },
                                            leadingIcon = {
                                                if (link == option) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                                            },
                                            onClick = { expanded = false; onSelect(type, option) },
                                        )
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                            .then(if (available) Modifier.clickable { expanded = true } else Modifier)
                            .heightIn(min = 64.dp),
                    )
                }
            },
        )
        Text(
            stringResource(when {
                !enabled -> R.string.delivery_off
                !available -> R.string.delivery_blocked
                else -> R.string.delivery_default
            }),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

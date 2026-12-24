package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.sync.PeerRecord
import com.newoether.agora.ui.chat.peerTrashExpiry

internal enum class PeerSection(val label: Int) {
    RECOVERY(R.string.peer_recovery),
    CONFLICT(R.string.peer_title_conflict),
    REMOVED(R.string.peer_removed),
    TRASH(R.string.peer_trash),
}

internal fun peerSections(records: List<PeerRecord>) = records.groupBy {
    when {
        it.recovery -> PeerSection.RECOVERY
        it.purged -> null
        it.deleted > 0 && it.conversationId == null -> null
        it.deleted > 0 -> PeerSection.TRASH
        it.removed -> PeerSection.REMOVED
        it.other != null -> PeerSection.CONFLICT
        else -> null
    }
}

internal fun LazyListScope.peerManagementGroups(
    sections: Map<PeerSection?, List<PeerRecord>>,
    pending: Set<String>,
    onDetails: (PeerRecord) -> Unit,
    onEmptyTrash: (List<PeerRecord>) -> Unit,
) {
    for (section in PeerSection.entries) {
        val rows = sections[section] ?: continue
        item(key = "sync_section:" + section.name) {
            Spacer(Modifier.height(24.dp))
            if (section == PeerSection.TRASH) {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    SettingsGroupLabel(stringResource(section.label) + " · " + rows.size)
                    TextButton(onClick = { onEmptyTrash(rows) }) {
                        Text(stringResource(R.string.peer_empty_trash), color = MaterialTheme.colorScheme.error)
                    }
                }
            } else SettingsGroupLabel(stringResource(section.label))
        }
        itemsIndexed(rows, key = { _, record -> "peer:" + section.name + ":" + record.root }) { index, record ->
            SettingsGroupRow(index, rows.size) {
                SettingsItem(
                    modifier = Modifier.clickable { onDetails(record) },
                    headlineContent = {
                        val title = record.title.ifBlank { stringResource(R.string.new_chat) }
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = {
                        val detail = when (section) {
                            PeerSection.RECOVERY -> record.preview?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.peer_copy)
                            PeerSection.TRASH -> peerTrashExpiry(record)
                            PeerSection.CONFLICT -> record.other.orEmpty()
                            PeerSection.REMOVED -> stringResource(R.string.peer_reopen)
                        }
                        val status = if (record.root in pending) stringResource(R.string.peer_pending_chat) else ""
                        Text(listOf(status, detail).filter { it.isNotBlank() }.joinToString(" · "),
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    leadingContent = {
                        val icon = when (section) {
                            PeerSection.RECOVERY -> Icons.Rounded.Restore
                            PeerSection.TRASH -> Icons.Rounded.DeleteOutline
                            PeerSection.CONFLICT -> Icons.Rounded.Edit
                            PeerSection.REMOVED -> Icons.Rounded.ChatBubbleOutline
                        }
                        Icon(icon, null)
                    },
                )
            }
        }
    }
}

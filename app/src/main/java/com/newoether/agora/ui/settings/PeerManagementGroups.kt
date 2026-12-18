package com.newoether.agora.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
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

internal fun peerSections(records: List<PeerRecord>, pending: Set<String>) = records.groupBy {
    when {
        it.recovery -> PeerSection.RECOVERY
        it.purged -> if (it.root in pending) PeerSection.TRASH else null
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
) {
    for (section in PeerSection.entries) {
        val rows = sections[section] ?: continue
        item(key = "sync_section:" + section.name) {
            Spacer(Modifier.height(24.dp))
            SettingsGroupLabel(stringResource(section.label))
        }
        itemsIndexed(rows, key = { _, record -> "peer:" + section.name + ":" + record.root }) { index, record ->
            SettingsGroupRow(index, rows.size) {
                SettingsItem(
                    modifier = if (record.purged) Modifier else Modifier.clickable { onDetails(record) },
                    headlineContent = {
                        val title = if (record.purged) stringResource(R.string.peer_purged)
                            else record.title.ifBlank { stringResource(R.string.new_chat) }
                        Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = {
                        val detail = when (section) {
                            PeerSection.RECOVERY -> record.preview?.takeIf { it.isNotBlank() }
                                ?: stringResource(R.string.peer_copy)
                            PeerSection.TRASH -> if (record.purged) "" else peerTrashExpiry(record.deleted)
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

package com.newoether.agora.ui.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.remote.RemotePermission
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemotePermissionSheet(
    current: String?, sourceName: String, choices: List<RemotePermission>, dismiss: () -> Unit, apply: (String) -> Unit,
) {
    var confirm by remember(current, choices) { mutableStateOf<RemotePermission?>(null) }
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val spatial = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    var closing by remember { mutableStateOf(false) }
    fun choose(mode: String) {
        if (closing) return
        closing = true
        confirm = null
        if (mode != current) apply(mode)
        scope.launch {
            try {
                if (spatial) sheet.hide()
                if (!spatial || !sheet.isVisible) dismiss()
            } finally {
                closing = false
            }
        }
    }
    MotionAwareModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        com.newoether.agora.ui.components.DialogWindowEdgeToEdge()
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .navigationBarsPadding().padding(horizontal = 8.dp, vertical = 16.dp)
        ) {
            Text(
                text = stringResource(R.string.remote_permission),
                modifier = Modifier.padding(horizontal = 16.dp),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(16.dp))
            Column(Modifier.selectableGroup()) {
                for (option in choices) {
                    val key = option.wire
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(CircleShape)
                            .selectable(
                                selected = current == key,
                                enabled = !closing,
                                role = Role.RadioButton,
                                interactionSource = null,
                                indication = ripple(bounded = true),
                            ) {
                                if (option.warning != null && current != key) confirm = option else choose(key)
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == key, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Text(stringResource(option.label), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    confirm?.let { option ->
        val label = stringResource(option.label)
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(label, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(requireNotNull(option.warning), sourceName)) },
            confirmButton = { TextButton(onClick = { choose(option.wire) }) { Text(label) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

private val RemotePermission.warning: Int? get() = when (this) {
    RemotePermission.FULL, RemotePermission.FULL_ACCESS -> R.string.remote_full_warning
    RemotePermission.AUTO_REVIEW -> R.string.remote_auto_review_warning
    else -> null
}

private val RemotePermission.label: Int get() = when (this) {
    RemotePermission.ASK -> R.string.remote_ask
    RemotePermission.GUARDIAN -> R.string.remote_guardian
    RemotePermission.FULL -> R.string.remote_full
    RemotePermission.READ_ONLY -> R.string.remote_read_only
    RemotePermission.WORKSPACE_WRITE -> R.string.remote_workspace_write
    RemotePermission.FULL_ACCESS -> R.string.remote_full_access
    RemotePermission.AUTO_REVIEW -> R.string.remote_auto_review
}

@Composable
internal fun permissionLabel(mode: RemotePermission, pending: Boolean): String {
    val label = stringResource(mode.label)
    return if (pending) "◷  $label" else label
}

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
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemotePermissionSheet(current: String?, sourceName: String, dismiss: () -> Unit, apply: (String) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val spatial = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    var closing by remember { mutableStateOf(false) }
    fun choose(mode: String) {
        if (closing) return
        closing = true
        confirm = false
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
                for ((key, label) in listOf(
                    "ask" to R.string.remote_ask,
                    "guardian" to R.string.remote_guardian,
                    "full" to R.string.remote_full,
                )) {
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(CircleShape)
                            .selectable(
                                selected = current == key,
                                enabled = !closing,
                                role = Role.RadioButton,
                                interactionSource = null,
                                indication = ripple(bounded = true),
                            ) {
                                if (key == "full" && current != key) confirm = true else choose(key)
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == key, onClick = null)
                        Spacer(Modifier.width(16.dp))
                        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.remote_full), fontWeight = FontWeight.Bold) },
        text = { Text(stringResource(R.string.remote_full_warning, sourceName)) },
        confirmButton = { TextButton(onClick = { choose("full") }) { Text(stringResource(R.string.remote_full)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
internal fun permissionLabel(mode: String, pending: Boolean): String {
    val label = stringResource(when (mode) {
        "full" -> R.string.remote_full
        "guardian" -> R.string.remote_guardian
        "ask" -> R.string.remote_ask
        else -> return ""
    })
    return if (pending) "◷  $label" else label
}

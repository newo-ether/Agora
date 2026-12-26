package com.newoether.agora.ui.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.motion.MotionAwareModalBottomSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RemotePermissionSheet(current: String?, dismiss: () -> Unit, apply: (String) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    MotionAwareModalBottomSheet(onDismissRequest = dismiss, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        com.newoether.agora.ui.components.DialogWindowEdgeToEdge()
        Column(Modifier.navigationBarsPadding().padding(16.dp)) {
            Text(stringResource(R.string.remote_permission), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(12.dp))
            for ((key, label) in listOf("ask" to R.string.remote_ask, "guardian" to R.string.remote_guardian,
                "full" to R.string.remote_full)) {
                Row(Modifier.fillMaxWidth().selectable(current == key, role = Role.RadioButton) {
                    when {
                        current == key -> dismiss()
                        key == "full" -> confirm = true
                        else -> { dismiss(); apply(key) }
                    }
                }.padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(current == key, onClick = null)
                    Spacer(Modifier.width(16.dp))
                    Text(stringResource(label))
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.remote_full)) },
        text = { Text(stringResource(R.string.remote_full_warning)) },
        confirmButton = { TextButton(onClick = { dismiss(); apply("full") }) { Text(stringResource(R.string.remote_full)) } },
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

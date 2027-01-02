package com.newoether.agora.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.newoether.agora.R
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem

@Composable
internal fun TailcatField(
    label: String, value: String, onValueChange: (String) -> Unit, placeholder: String,
    modifier: Modifier = Modifier, supportingText: String? = null,
) {
    val tunnel = value.startsWith("tc")
    // Keep partial typing local. Only a tc-prefixed value can leave this mode.
    var partial by remember { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var previous by remember { mutableStateOf("") }
    val options = listOf("IP / URL", "Tailcat")
    key(tunnel) {
        McpLabeledField(
            label = if (tunnel) stringResource(R.string.tc_address) else label,
            value = if (value == "tc") partial else value,
            onValueChange = {
                val entry = if (tunnel || it.trim().startsWith("tc")) it.trim() else it
                partial = if (tunnel && !entry.startsWith("tc")) entry else ""
                onValueChange(if (tunnel && !entry.startsWith("tc")) "tc" else entry)
            },
            modifier = modifier,
            placeholder = if (tunnel) "tc…" else placeholder,
            password = tunnel,
            keyboardType = if (tunnel) KeyboardType.Password else KeyboardType.Uri,
            supportingText = if (tunnel) stringResource(R.string.tc_private) else supportingText,
            labelAction = {
                Box {
                    FilledTonalButton(onClick = { menu = true }) {
                        Text(options[if (tunnel) 1 else 0])
                        Icon(Icons.Rounded.ArrowDropDown, null)
                    }
                    AgoraDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        options.forEachIndexed { index, text ->
                            AgoraDropdownMenuItem(text = { Text(text) }, onClick = {
                                menu = false
                                if ((index == 1) != tunnel) {
                                    val next = previous.ifEmpty { if (tunnel) "" else "tc" }
                                    partial = ""
                                    previous = value
                                    onValueChange(next)
                                }
                            })
                        }
                    }
                }
            },
        )
    }
}

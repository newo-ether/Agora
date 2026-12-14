package com.newoether.agora.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R

@Composable
internal fun PromptDocumentField(
    document: PromptDocument,
    plain: Boolean,
    onPlainChange: (Boolean) -> Unit,
    onInsert: () -> Unit,
    label: @Composable (String) -> String,
) {
    val colors = MaterialTheme.colorScheme
    val names = document.known.associateWith { label(it) }
    val chips = remember(document, colors, names) {
        OutputTransformation {
            val matches = document.displayTokens(asCharSequence().toString()).toList()
            var shift = 0
            for (marker in matches) {
                val key = marker.groupValues[1]
                if (key.isEmpty()) {
                    val escape = marker.range.first + shift
                    replace(escape, escape + 1, "")
                    shift--
                    continue
                }
                val chip = "\u00a0" + names.getValue(key).replace(' ', '\u00a0') + "\u00a0"
                val start = marker.range.first + shift
                replace(start, start + marker.value.length, chip)
                addStyle(
                    SpanStyle(
                        background = colors.secondaryContainer,
                        color = colors.onSecondaryContainer,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    start, start + chip.length,
                )
                shift += chip.length - marker.value.length
            }
        }
    }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onInsert) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                Text(stringResource(R.string.template_add_variable))
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.toggleable(plain, role = Role.Switch, onValueChange = onPlainChange),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.prompt_plain), style = MaterialTheme.typography.labelMedium)
                Spacer(Modifier.width(8.dp))
                Switch(checked = plain, onCheckedChange = null)
            }
        }
        OutlinedTextField(
            state = document.state,
            modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 420.dp),
            shape = RoundedCornerShape(16.dp),
            textStyle = MaterialTheme.typography.bodyMedium.let {
                if (plain) it.copy(fontFamily = FontFamily.Monospace) else it
            },
            outputTransformation = if (plain) null else chips,
            isError = !document.valid,
            supportingText = if (document.valid) null else {
                { Text(stringResource(R.string.prompt_required)) }
            },
        )
    }
}

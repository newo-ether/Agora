package com.newoether.agora.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newoether.agora.R
import com.newoether.agora.ui.theme.WithUiFontSize

@Composable
internal fun InfoDialog(
    title: String,
    lines: List<String>,
    onDismiss: () -> Unit,
    selectable: Boolean = false,
) {
    AlertDialog(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = onDismiss,
        title = { WithUiFontSize { Text(title, fontWeight = FontWeight.Bold) } },
        text = {
            WithUiFontSize {
                val body: @Composable () -> Unit = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp)
                        lines.forEach { Text(it, style = style) }
                    }
                }
                if (selectable) SelectionContainer(content = body) else body()
            }
        },
        confirmButton = {
            WithUiFontSize { TextButton(onClick = onDismiss) { Text(stringResource(R.string.provider_close)) } }
        },
    )
}

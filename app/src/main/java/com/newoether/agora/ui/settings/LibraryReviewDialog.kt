package com.newoether.agora.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.newoether.agora.R
import com.newoether.agora.sync.*
import com.newoether.agora.ui.components.DialogWindowEdgeToEdge
import com.newoether.agora.ui.components.optionClickable

@Composable
internal fun LibraryReviewDialog(
    review: LibraryReview, kind: Int, category: String, peer: String, busy: Boolean, stale: Boolean,
    onDismiss: () -> Unit, onPage: (Int) -> Unit, onSave: (LibraryOption, String) -> Unit,
) {
    var pick by remember { mutableStateOf<LibraryOption?>(null) }
    var preview by remember { mutableStateOf<LibraryOption?>(null) }
    var removal by remember { mutableStateOf<LibraryOption?>(null) }
    val removing = removal != null
    var rename by remember { mutableStateOf("") }
    val choice = removal ?: pick
    val detail = preview
    val valid = validLibraryRename(kind, rename)
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    fun back() {
        if (busy) return
        when {
            detail != null -> preview = null
            removing -> removal = null
            else -> onDismiss()
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogWindowEdgeToEdge()
        Surface(
            Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 760.dp),
            shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(category, style = type.labelLarge, color = colors.primary)
                        Text(stringResource(when {
                            detail != null -> R.string.template_preview
                            !removing -> R.string.lib_compare
                            choice?.clear == true -> R.string.lib_clear_question
                            else -> R.string.lib_delete_question
                        }), style = type.titleLarge, fontWeight = FontWeight.Bold)
                    }
                    if (review.count > 1 && detail == null && !removing) {
                        IconButton({ onPage(review.index - 1) }, enabled = review.index > 0 && !busy) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.lib_previous))
                        }
                        Text("${review.index + 1} / ${review.count}", style = type.labelLarge)
                        IconButton({ onPage(review.index + 1) }, enabled = review.index + 1 < review.count && !busy) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowForward, stringResource(R.string.ask_user_next))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                val body = Modifier.weight(1f, fill = false).fillMaxWidth()
                when {
                    detail != null -> LibraryPreview(detail, peer, if (choice == detail) rename else "", body)
                    removing -> Column(body.verticalScroll(rememberScrollState()).padding(6.dp)) {
                        review.options.mapNotNull { it.name }.distinct().forEach { Text(it, style = type.titleMedium) }
                        Text(stringResource(if (kind == 4) R.string.lib_clear else R.string.lib_remove),
                            style = type.bodyMedium, color = colors.error)
                    }
                    else -> Column(body.verticalScroll(rememberScrollState()).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (stale && kind in 2..3 && review.options.count { !it.destructive } == 1) {
                            Text(stringResource(R.string.custom_provider_name_error), color = colors.error, style = type.bodyMedium)
                        } else if (stale) {
                            Text(stringResource(R.string.lib_stale), color = colors.error, style = type.bodyMedium)
                        }
                        Text(stringResource(R.string.lib_keep) +
                            if (kind == 1 || kind == 4) " " + stringResource(R.string.lib_impact) else "",
                            Modifier.padding(horizontal = 6.dp), style = type.bodyMedium, color = colors.onSurfaceVariant)
                        review.options.filterNot { it.destructive }.forEach { option ->
                            VersionCard(review, option, peer, choice == option, !busy,
                                onSelect = { if (pick != option) { pick = option; rename = "" } },
                                onPreview = { preview = option })
                        }
                        if (choice?.name != null) {
                            OutlinedTextField(rename, { rename = it }, Modifier.fillMaxWidth().testTag("LibraryRename"),
                                enabled = !busy, singleLine = true, isError = !valid, shape = RoundedCornerShape(16.dp),
                                label = { Text(stringResource(if (kind == 1) R.string.lib_new_title else R.string.lib_new_file)) },
                                placeholder = { Text(choice.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            if (!valid && rename.isNotEmpty()) Text(stringResource(R.string.custom_provider_name_error),
                                style = type.bodySmall, color = colors.error)
                        }
                        review.options.filter { it.destructive }.forEach { option ->
                            TextButton(
                                onClick = { removal = option }, enabled = !busy,
                                colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                                modifier = Modifier.testTag("RemoveLibrary"),
                            ) {
                                Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(if (option.clear) R.string.lib_clear else R.string.lib_remove))
                            }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    TextButton(::back, enabled = !busy) {
                        Text(stringResource(if (detail != null || removing) R.string.back else R.string.cancel))
                    }
                    if (detail == null) {
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { choice?.let { onSave(it, if (removing) "" else rename) } },
                            enabled = !busy && choice != null && (removing || !choice.destructive && valid),
                            colors = ButtonDefaults.buttonColors(containerColor = if (removing) colors.error else colors.primary,
                                contentColor = if (removing) colors.onError else colors.onPrimary),
                            modifier = Modifier.testTag("ApplyLibrary"),
                        ) {
                            Text(stringResource(when {
                                !removing -> R.string.save
                                kind == 4 -> R.string.developer_options_capture_clear_confirm
                                else -> R.string.delete
                            }))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun sourceLabel(option: LibraryOption, peer: String) = when (option.source) {
    LibrarySource.LOCAL -> stringResource(R.string.peer_local)
    LibrarySource.PEER -> peer
    LibrarySource.BOTH -> stringResource(R.string.lib_both)
    LibrarySource.COPY -> stringResource(R.string.lib_copy)
}

private fun fieldLabel(field: LibraryField) = when (field) {
    LibraryField.NAME -> R.string.model_name_label
    LibraryField.DESCRIPTION -> R.string.memory_desc_hint
    LibraryField.CONTENT -> R.string.memory_content_hint
    LibraryField.SYSTEM -> R.string.template_tab_system
    LibraryField.USER -> R.string.template_tab_user
    LibraryField.ASSISTANT -> R.string.template_tab_assistant
}

@Composable
private fun VersionCard(
    review: LibraryReview, option: LibraryOption, peer: String, checked: Boolean, enabled: Boolean,
    onSelect: () -> Unit, onPreview: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        Modifier.fillMaxWidth().semantics { selected = checked }.optionClickable(enabled, Role.RadioButton, onSelect),
        shape = RoundedCornerShape(24.dp), color = if (checked) colors.primaryContainer else colors.surface,
        border = if (checked) BorderStroke(2.dp, colors.primary) else null,
        contentColor = if (checked) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(checked, onClick = null)
                Spacer(Modifier.width(10.dp))
                Text(sourceLabel(option, peer), Modifier.weight(1f), style = type.titleSmall)
                TextButton(onPreview, enabled = enabled) { Text(stringResource(R.string.template_preview)) }
            }
            option.fields.forEach { (field, value) ->
                val offset = remember(review, option, field) {
                    review.options.mapNotNull { it.fields[field] }.filter { it != value }
                        .minOfOrNull { value.commonPrefixWith(it).length }
                }
                if (offset != null || field != LibraryField.NAME) {
                    Text(stringResource(fieldLabel(field)) + if (offset == null) "" else " · " + stringResource(R.string.lib_changed),
                        style = type.labelMedium, color = if (offset != null) colors.primary else LocalContentColor.current.copy(alpha = .72f),
                        modifier = Modifier.padding(top = 4.dp))
                }
                Text(if (value.isEmpty()) stringResource(R.string.template_preview_empty) else excerpt(value, offset),
                    style = if (field == LibraryField.NAME) type.titleMedium else type.bodyMedium,
                    maxLines = if (offset != null || field == LibraryField.CONTENT) 4 else 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal fun excerpt(value: String, offset: Int?): String {
    val start = maxOf(0, (offset ?: 0) - 22, if (offset == null) 0 else value.lastIndexOf('\n', offset - 1) + 1)
    val from = value.boundary(start)
    val to = value.boundary(minOf(value.length, from + 180))
    return (if (from > 0) "…" else "") + value.substring(from, to) + if (to < value.length) "…" else ""
}

private fun String.boundary(index: Int) =
    if (index in 1 until length && this[index].isLowSurrogate()) index - 1 else index

@Composable
private fun LibraryPreview(option: LibraryOption, peer: String, rename: String, modifier: Modifier) {
    LazyColumn(modifier.padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Text(sourceLabel(option, peer), style = MaterialTheme.typography.titleMedium) }
        option.fields.forEach { (field, original) ->
            val text = if (field == LibraryField.NAME && rename.isNotEmpty()) rename else original
            item { Text(stringResource(fieldLabel(field)), color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.labelLarge) }
            items(maxOf(1, (text.length + 2047) / 2048)) { i ->
                val chunk = text.substring(text.boundary(i * 2048), text.boundary(minOf(text.length, (i + 1) * 2048)))
                SelectionContainer { Text(chunk.ifEmpty { stringResource(R.string.template_preview_empty) },
                    style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

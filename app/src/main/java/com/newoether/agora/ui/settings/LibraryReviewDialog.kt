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
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Close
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
    val versions = remember(review) { review.options.filterNot { it.destructive } }
    val single = versions.singleOrNull()
    val commonName = versions.map { it.name }.distinct().singleOrNull()?.takeIf { it.isNotBlank() }
    var pick by remember { mutableStateOf(single) }
    var editing by remember { mutableStateOf(stale && single?.name != null) }
    var preview by remember { mutableStateOf<LibraryOption?>(null) }
    var removal by remember { mutableStateOf<LibraryOption?>(null) }
    val removing = removal != null || versions.isEmpty() && review.options.size == 1
    var rename by remember { mutableStateOf("") }
    val choice = removal ?: pick ?: review.options.singleOrNull()
    val detail = preview
    val valid = validLibraryRename(kind, rename)
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    fun back() {
        if (busy) return
        when {
            detail != null -> preview = null
            removal != null -> removal = null
            else -> onDismiss()
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogWindowEdgeToEdge()
        Surface(
            Modifier.padding(12.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 760.dp),
            shape = RoundedCornerShape(28.dp), color = colors.surfaceContainerHigh,
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(when {
                        detail != null -> stringResource(R.string.template_preview)
                        removing -> stringResource(if (choice?.clear == true) R.string.lib_clear_question else R.string.lib_delete_question)
                        commonName != null -> commonName
                        single != null -> category
                        else -> stringResource(R.string.lib_compare)
                    }, Modifier.weight(1f), style = type.titleLarge, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                Spacer(Modifier.height(14.dp))
                val body = Modifier.weight(1f, fill = false).fillMaxWidth()
                when {
                    detail != null -> LibraryPreview(detail, peer, if (choice == detail) rename else "", body)
                    removing -> Column(body.verticalScroll(rememberScrollState()).padding(6.dp)) {
                        review.options.mapNotNull { it.name }.distinct().forEach { Text(it, style = type.titleMedium) }
                        Text(stringResource(if (kind == 4) R.string.lib_clear else R.string.lib_remove),
                            style = type.bodyMedium, color = colors.error)
                    }
                    else -> Column(body.verticalScroll(rememberScrollState()).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (stale && kind in 2..3 && review.options.count { !it.destructive } == 1) {
                            Text(stringResource(R.string.custom_provider_name_error), color = colors.error, style = type.bodyMedium)
                        } else if (stale) {
                            Text(stringResource(R.string.lib_stale), color = colors.error, style = type.bodyMedium)
                        }
                        Text(stringResource(when {
                            single == null -> R.string.lib_keep
                            review.row.phase == 3 -> R.string.lib_missing_here
                            else -> R.string.lib_keep_one
                        }), style = type.bodyLarge)
                        versions.forEach { option ->
                            VersionCard(versions, option, peer, if (commonName != null) category else null,
                                choice == option, !busy,
                                onSelect = { if (pick != option) { pick = option; rename = ""; editing = false } },
                                onPreview = { preview = option })
                        }
                        if (kind == 1 || kind == 4) {
                            Text(stringResource(R.string.lib_impact), style = type.bodySmall, color = colors.onSurfaceVariant)
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (!editing && choice?.name != null) {
                                TextButton(onClick = { editing = true }, enabled = !busy, modifier = Modifier.testTag("RenameLibrary")) {
                                    Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.rename))
                                }
                            }
                            review.options.filter { it.destructive }.forEach { option ->
                                TextButton(
                                    onClick = { removal = option }, enabled = !busy,
                                    colors = ButtonDefaults.textButtonColors(contentColor = colors.error),
                                    modifier = Modifier.testTag("RemoveLibrary"),
                                ) {
                                    Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(if (option.clear) R.string.developer_options_capture_clear_confirm else R.string.delete))
                                }
                            }
                        }
                        if (editing && choice?.name != null) {
                            OutlinedTextField(rename, { rename = it }, Modifier.fillMaxWidth().testTag("LibraryRename"),
                                enabled = !busy, singleLine = true, isError = !valid, shape = RoundedCornerShape(16.dp),
                                label = { Text(stringResource(if (kind == 1) R.string.lib_new_title else R.string.lib_new_file)) },
                                trailingIcon = {
                                    IconButton({ rename = ""; editing = false }, enabled = !busy) {
                                        Icon(Icons.Rounded.Close, stringResource(R.string.cancel))
                                    }
                                },
                                placeholder = { Text(choice.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) })
                            if (!valid && rename.isNotEmpty()) Text(stringResource(R.string.custom_provider_name_error),
                                style = type.bodySmall, color = colors.error)
                        }
                    }
                }
                FlowRow(Modifier.fillMaxWidth().padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    TextButton(::back, enabled = !busy) {
                        Text(stringResource(if (detail != null || removal != null) R.string.back else R.string.cancel))
                    }
                    if (detail == null) {
                        Button(
                            onClick = { choice?.let { onSave(it, if (removing) "" else rename) } },
                            enabled = !busy && choice != null && (removing || !choice.destructive && valid),
                            colors = ButtonDefaults.buttonColors(containerColor = if (removing) colors.error else colors.primary,
                                contentColor = if (removing) colors.onError else colors.onPrimary),
                            modifier = Modifier.testTag("ApplyLibrary"),
                        ) {
                            Text(stringResource(when {
                                !removing -> if (single != null) R.string.lib_keep_action else R.string.lib_use_action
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
    LibrarySource.LOCAL -> stringResource(R.string.lib_device)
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
    versions: List<LibraryOption>, option: LibraryOption, peer: String, category: String?,
    checked: Boolean, enabled: Boolean, onSelect: () -> Unit, onPreview: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val selectable = versions.size > 1
    val selectedCard = selectable && checked
    val fields: List<Pair<LibraryField, Int?>> = remember(versions, option) {
        val changes = option.fields.mapNotNull { (field, value) ->
            versions.mapNotNull { it.fields[field] }.filter { it != value }
                .minOfOrNull { value.commonPrefixWith(it).length }?.let { field to it }
        }
        // Display one useful excerpt for a single copy. Full templates stay in Preview.
        if (changes.isNotEmpty()) changes else {
            val first = option.fields.entries.firstOrNull { it.key != LibraryField.NAME && it.value.isNotBlank() }
            listOfNotNull(first?.let { it.key to null })
        }
    }
    Surface(
        Modifier.fillMaxWidth().then(if (selectable)
            Modifier.semantics { selected = checked }.optionClickable(enabled, Role.RadioButton, onSelect) else Modifier),
        shape = RoundedCornerShape(20.dp), color = colors.surface,
        border = if (selectedCard) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).padding(bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selectable) {
                    RadioButton(checked, onClick = null, enabled = enabled)
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(sourceLabel(option, peer), style = type.titleSmall)
                    if (!selectable && category != null)
                        Text(category, style = type.bodySmall, color = colors.onSurfaceVariant)
                }
                TextButton(onPreview, enabled = enabled) { Text(stringResource(R.string.template_preview)) }
            }
            fields.forEach { (field, offset) ->
                val value = option.fields.getValue(field)
                Text(stringResource(fieldLabel(field)), style = type.labelMedium,
                    color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 3.dp))
                Text(if (value.isEmpty()) stringResource(R.string.template_preview_empty) else excerpt(value, offset),
                    style = type.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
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

package com.newoether.agora.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import com.newoether.agora.data.McpServerConfig
import com.newoether.agora.data.McpTransportType
import com.newoether.agora.mcp.McpConnectionStatus
import com.newoether.agora.mcp.McpServerSnapshot
import com.newoether.agora.util.noOpBringIntoView
import com.newoether.agora.viewmodel.ChatViewModel
import java.util.UUID
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.SecretVisibilityToggle
import com.newoether.agora.ui.components.rememberSecretVisible
import com.newoether.agora.ui.components.rememberUnsavedChangesBack
import com.newoether.agora.ui.components.secretVisualTransformation

private class McpEditorRoute(
    val initial: McpServerConfig,
    val isNew: Boolean,
)

internal data class McpHeaderDraft(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val value: String = "",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsMcpPage(
    viewModel: ChatViewModel,
    onBack: () -> Unit,
) {
    val mcp = viewModel.settings.mcp
    val mcpToolsEnabled by mcp.enabled.state.collectAsState()
    val servers by mcp.servers.collectAsState()
    val snapshots by viewModel.mcpServerSnapshots.collectAsState()
    val showDocFab by viewModel.settings.application.showDocumentationFab.state.collectAsState()
    var editorRoute by remember { mutableStateOf<McpEditorRoute?>(null) }
    var deleting by remember { mutableStateOf<McpServerConfig?>(null) }
    val scope = rememberCoroutineScope()
    val failure = stringResource(R.string.img_save_failed)
    fun observe(edit: Deferred<Boolean>) {
        scope.launch { if (!edit.await()) viewModel.emitSnackbar(failure) }
    }

    LaunchedEffect(mcpToolsEnabled) {
        if (mcpToolsEnabled) {
            viewModel.refreshMcpServersOnPageEntry()
        }
    }

    BackHandler(enabled = editorRoute != null) {
        editorRoute = null
    }

    GuardedAnimatedContent(
        targetState = editorRoute,
        forward = editorRoute != null,
        contentKey = { route -> route?.initial?.id },
    ) { route ->
        if (route != null) {
            SettingsSecondaryPane {
                val target = route.initial
                var saving by remember(route) { mutableStateOf(false) }
                McpServerEditor(
                    initial = target,
                    snapshot = snapshots[target.id],
                    isNew = route.isNew,
                    saving = saving,
                    onBack = { if (editorRoute === route) editorRoute = null },
                    onSave = { saved ->
                        if (editorRoute === route && !saving) {
                            saving = true
                            val edit = mcp.save(target.takeUnless { route.isNew }, saved)
                            scope.launch {
                                val savedNow = edit.await()
                                if (editorRoute !== route) return@launch
                                saving = false
                                if (savedNow) editorRoute = null else viewModel.emitSnackbar(failure)
                            }
                        }
                    },
                    onRefresh = { viewModel.refreshMcpServer(target.id) },
                    showDocFab = showDocFab,
                )
            }
        } else {
            val scrollState = rememberSettingsScrollState()
            CollapsingSettingsScaffold(
                title = stringResource(R.string.mcp_title),
                onBack = onBack,
                scrollState = scrollState,
            ) {
                SettingsGroupColumn {
                    SettingsGroup(
                        title = stringResource(R.string.mcp_title),
                        items = listOf {
                            SettingsItem(
                                headlineContent = { Text(stringResource(R.string.mcp_enable)) },
                                supportingContent = { Text(stringResource(R.string.mcp_enable_desc)) },
                                leadingContent = {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_mcp),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                trailingContent = {
                                    Switch(checked = mcpToolsEnabled, onCheckedChange = null)
                                },
                                modifier = Modifier.toggleable(
                                    value = mcpToolsEnabled,
                                    role = Role.Switch,
                                    onValueChange = mcp.enabled::set,
                                ),
                            )
                        },
                    )
                    if (mcpToolsEnabled) {
                        SettingsGroup(
                            title = stringResource(R.string.mcp_servers),
                        items = buildList {
                            if (servers.isEmpty()) {
                                add {
                                    SettingsItem(
                                        headlineContent = {
                                            Text(
                                                stringResource(R.string.mcp_no_servers),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        },
                                        supportingContent = {
                                            Text(stringResource(R.string.mcp_no_servers_desc))
                                        },
                                        leadingContent = {
                                            Icon(
                                                painter = painterResource(R.drawable.ic_mcp),
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        },
                                    )
                                }
                            } else {
                                servers.forEach { server ->
                                    add {
                                        val snapshot = snapshots[server.id]
                                        var menuExpanded by remember(server.id) {
                                            mutableStateOf(false)
                                        }
                                        SettingsItem(
                                            headlineContent = {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = server.name.ifBlank { server.url },
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.weight(1f, fill = false),
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                    McpStatusDot(
                                                        status = if (server.enabled) {
                                                            snapshot?.status ?: McpConnectionStatus.IDLE
                                                        } else {
                                                            McpConnectionStatus.IDLE
                                                        },
                                                    )
                                                }
                                            },
                                            supportingContent = {
                                                Text(
                                                    stringResource(
                                                        R.string.mcp_tools_enabled,
                                                        snapshot?.tools?.count { it.enabled } ?: 0,
                                                    ),
                                                )
                                            },
                                            leadingContent = {
                                                Icon(
                                                    painter = painterResource(R.drawable.ic_mcp),
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            },
                                            trailingContent = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Switch(
                                                        checked = server.enabled,
                                                        onCheckedChange = {
                                                            observe(mcp.setEnabled(server, it))
                                                        },
                                                        modifier = Modifier.padding(end = 2.dp),
                                                    )
                                                    Box {
                                                        IconButton(
                                                            onClick = { menuExpanded = true },
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.MoreVert,
                                                                stringResource(R.string.options),
                                                            )
                                                        }
                                                        AgoraDropdownMenu(
                                                            expanded = menuExpanded,
                                                            onDismissRequest = {
                                                                menuExpanded = false
                                                            },
                                                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                                            tonalElevation = 16.dp,
                                                        ) {
                                                            AgoraDropdownMenuItem(
                                                                text = {
                                                                    Text(stringResource(R.string.mcp_refresh))
                                                                },
                                                                leadingIcon = {
                                                                    Icon(
                                                                        Icons.Rounded.Refresh,
                                                                        null,
                                                                    )
                                                                },
                                                                onClick = {
                                                                    menuExpanded = false
                                                                    viewModel.refreshMcpServer(server.id)
                                                                },
                                                            )
                                                            AgoraDropdownMenuItem(
                                                                text = {
                                                                    Text(
                                                                        stringResource(R.string.delete),
                                                                        color = MaterialTheme.colorScheme.error,
                                                                    )
                                                                },
                                                                leadingIcon = {
                                                                    Icon(
                                                                        Icons.Rounded.Delete,
                                                                        null,
                                                                        tint = MaterialTheme.colorScheme.error,
                                                                    )
                                                                },
                                                                onClick = {
                                                                    menuExpanded = false
                                                                    deleting = server
                                                                },
                                                            )
                                                        }
                                                    }
                                                }
                                            },
                                            modifier = Modifier.clickable {
                                                editorRoute = McpEditorRoute(
                                                    initial = server,
                                                    isNew = false,
                                                )
                                            },
                                            endPadding = 6.dp,
                                        )
                                    }
                                }
                            }
                            add {
                                SettingsAddItem(
                                    label = stringResource(R.string.mcp_add_server),
                                    onClick = {
                                        editorRoute = McpEditorRoute(
                                            initial = McpServerConfig(),
                                            isNew = true,
                                        )
                                    },
                                )
                            }
                        },
                        )
                    }
                }
            }
        }
    }

    deleting?.let { server ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = {
                Text(
                    text = stringResource(R.string.mcp_delete_title),
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Text(
                    stringResource(
                        R.string.mcp_delete_message,
                        server.name.ifBlank { server.url },
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        observe(mcp.remove(server))
                        deleting = null
                    },
                ) {
                    Text(
                        stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun McpServerEditor(
    initial: McpServerConfig,
    snapshot: McpServerSnapshot?,
    isNew: Boolean,
    saving: Boolean,
    onBack: () -> Unit,
    onSave: (McpServerConfig) -> Unit,
    onRefresh: () -> Unit,
    showDocFab: Boolean,
) {
    var draft by remember(initial.id) { mutableStateOf(initial) }
    var headerRows by remember(initial.id) {
        mutableStateOf(
            initial.headers.map { (name, value) ->
                McpHeaderDraft(name = name, value = value)
            },
        )
    }
    val parsedHeaders = remember(headerRows) { buildMcpHeaders(headerRows) }
    val validUrl = remember(draft.url) { isValidMcpUrl(draft.url) }
    val canSave = !saving && draft.name.isNotBlank() && validUrl
    val hasUnsavedChanges = draft != initial || parsedHeaders != initial.headers
    val guardedBack = rememberUnsavedChangesBack(
        hasUnsavedChanges = hasUnsavedChanges,
        onBack = onBack,
    )
    // The guard registers its BackHandler after the page-level one, so it takes system back
    // while the editor is shown.
    val scrollState = rememberSettingsScrollState()
    fun save() {
        if (!canSave) return
        onSave(
            draft.copy(
                name = draft.name.trim(),
                url = draft.url.trim(),
                headers = parsedHeaders,
            ),
        )
    }

    CollapsingSettingsScaffold(
        title = stringResource(if (isNew) R.string.mcp_add_server else R.string.mcp_edit_server),
        onBack = guardedBack,
        scrollState = scrollState,
        floatingActionButton = { if (showDocFab) DocumentationFab("mcp.md") },
        actions = {
            IconButton(
                onClick = ::save,
                enabled = canSave,
            ) {
                Icon(Icons.Rounded.Save, stringResource(R.string.save))
            }
        },
    ) {
        SettingsGroupColumn {
            SettingsGroup(
                title = stringResource(R.string.mcp_connection),
                items = listOf(
                    {
                        SettingsIconContent(icon = Icons.Rounded.SwapHoriz) {
                            Text(
                                stringResource(R.string.mcp_transport),
                                style = MaterialTheme.typography.bodyLarge.copy(
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Spacer(Modifier.height(10.dp))
                            val transports = McpTransportType.entries
                            PillTabSwitcher(
                                tabs = listOf(
                                    stringResource(R.string.mcp_transport_streamable_http),
                                    stringResource(R.string.mcp_transport_sse),
                                ),
                                selectedIndex = transports.indexOf(draft.transport).coerceAtLeast(0),
                                onSelect = { index ->
                                    transports.getOrNull(index)?.let { selected ->
                                        if (!saving) draft = draft.copy(transport = selected)
                                    }
                                },
                            )
                        }
                    },
                    {
                        SettingsIconContent(icon = Icons.AutoMirrored.Rounded.Label) {
                            McpLabeledField(
                                label = stringResource(R.string.mcp_name),
                                value = draft.name,
                                onValueChange = { if (!saving) draft = draft.copy(name = it) },
                            )
                        }
                    },
                    {
                        SettingsIconContent(icon = Icons.Rounded.Link) {
                            McpLabeledField(
                                label = stringResource(R.string.mcp_url),
                                value = draft.url,
                                onValueChange = { if (!saving) draft = draft.copy(url = it) },
                                isError = draft.url.isNotBlank() && !validUrl,
                                supportingText = if (draft.url.isNotBlank() && !validUrl) {
                                    stringResource(R.string.mcp_url_error)
                                } else {
                                    null
                                },
                                keyboardType = KeyboardType.Uri,
                            )
                        }
                    },
                ),
            )
            McpHeadersGroup(headerRows) { if (!saving) headerRows = it }
            if (!isNew) {
                SettingsGroup(
                    title = stringResource(R.string.mcp_status),
                    items = listOf {
                        SettingsItem(
                            headlineContent = {
                                McpStatusText(
                                    snapshot = snapshot,
                                    includeError = true,
                                )
                            },
                            leadingContent = {
                                McpStatusIcon(snapshot?.status ?: McpConnectionStatus.IDLE)
                            },
                            trailingContent = {
                                IconButton(onClick = onRefresh) {
                                    Icon(Icons.Rounded.Refresh, stringResource(R.string.mcp_refresh))
                                }
                            },
                        )
                    },
                )
            }
            if (snapshot?.tools?.isNotEmpty() == true) {
                SettingsGroup(
                    title = stringResource(R.string.mcp_tools_count, snapshot.tools.size),
                    items = snapshot.tools.sortedBy { it.remote.name }.map { tool ->
                        {
                            val enabled = tool.remote.name !in draft.disabledTools
                            fun setEnabled(checked: Boolean) {
                                if (!saving) draft = draft.copy(
                                    disabledTools = if (checked) {
                                        draft.disabledTools - tool.remote.name
                                    } else {
                                        draft.disabledTools + tool.remote.name
                                    },
                                )
                            }
                            SettingsItem(
                                headlineContent = { Text(tool.remote.name) },
                                leadingContent = {
                                    Icon(
                                        Icons.Rounded.Build,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                },
                                trailingContent = {
                                    Switch(
                                        checked = enabled,
                                        onCheckedChange = ::setEnabled,
                                    )
                                },
                                modifier = Modifier.clickable {
                                    setEnabled(!enabled)
                                },
                            )
                        }
                    },
                )
            }
        }
        if (showDocFab) { Spacer(modifier = Modifier.height(80.dp)) }
    }
}

@Composable
internal fun McpHeadersGroup(
    rows: List<McpHeaderDraft>,
    onChange: (List<McpHeaderDraft>) -> Unit,
) {
    val spatial = LocalAgoraMotionPolicy.current.allowSpatialTransitions
    val enter = if (spatial) {
        fadeIn(tween(250)) + expandVertically(tween(250), expandFrom = Alignment.Top)
    } else fadeIn(tween(250))
    val exit = if (spatial) {
        fadeOut(tween(250)) + shrinkVertically(tween(250), shrinkTowards = Alignment.Top)
    } else ExitTransition.None
    val transition = updateTransition(rows, label = "custom-headers")
    Column {
        SettingsGroupLabel(stringResource(R.string.mcp_headers))
        transition.AnimatedVisibility(
            visible = { it.isEmpty() },
            enter = enter,
            exit = exit,
        ) {
            SettingsGroupRow(0, 2) {
                SettingsItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.mcp_no_headers),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    supportingContent = {
                        Text(stringResource(R.string.mcp_headers_desc))
                    },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Code,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
            }
        }
        // Keep outgoing rows at their old position only for the exit. The editor already
        // owns the new list, so Save during removal cannot restore a deleted header.
        val current = rows.associateBy { it.id }
        val ordered = (transition.currentState + rows).distinctBy { it.id }
        ordered.forEachIndexed { index, previous ->
            key(previous.id) {
                val header = current[previous.id] ?: previous
                transition.AnimatedVisibility(
                    visible = { list -> list.any { it.id == header.id } },
                    enter = enter,
                    exit = exit,
                ) {
                    SettingsGroupRow(index, ordered.size + 1) {
                        McpHeaderItem(
                            header = header,
                            onHeaderChange = { updated ->
                                onChange(rows.map { if (it.id == updated.id) updated else it })
                            },
                            onDelete = { onChange(rows.filterNot { it.id == header.id }) },
                        )
                    }
                }
            }
        }
        SettingsGroupRow(1, 2) {
            SettingsAddItem(
                label = stringResource(R.string.mcp_add_header),
                onClick = { onChange(rows + McpHeaderDraft()) },
            )
        }
    }
}

@Composable
private fun McpHeaderItem(
    header: McpHeaderDraft,
    onHeaderChange: (McpHeaderDraft) -> Unit,
    onDelete: () -> Unit,
) {
    SettingsItem(
        headlineContent = {
            Column(modifier = Modifier.fillMaxWidth()) {
                McpHeaderField(
                    label = stringResource(R.string.mcp_header_name),
                    value = header.name,
                    onValueChange = { onHeaderChange(header.copy(name = it)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                McpHeaderField(
                    label = stringResource(R.string.mcp_header_value),
                    value = header.value,
                    onValueChange = { onHeaderChange(header.copy(value = it)) },
                    password = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        trailingContent = {
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Rounded.Delete,
                    stringResource(R.string.mcp_delete_header),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        },
    )
}

@Composable
private fun McpHeaderField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    var secretVisible by rememberSecretVisible()
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.noOpBringIntoView(),
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        visualTransformation = if (password) secretVisualTransformation(secretVisible) else VisualTransformation.None,
        trailingIcon = if (password) {
            { SecretVisibilityToggle(secretVisible) { secretVisible = !secretVisible } }
        } else {
            trailingContent
        },
        shape = RoundedCornerShape(16.dp),
        textStyle = MaterialTheme.typography.bodyMedium.copy(
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    )
}

@Composable
internal fun McpLabeledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    supportingText: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    password: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
    placeholder: String? = null,
) {
    var secretVisible by rememberSecretVisible()
    Column(modifier) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
            color = MaterialTheme.colorScheme.onSurface,
        )
        Box(modifier = Modifier.noOpBringIntoView().padding(top = 8.dp)) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = isError,
                supportingText = supportingText?.let { text -> { Text(text) } },
                placeholder = placeholder?.let { text -> {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } },
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                visualTransformation = if (password) secretVisualTransformation(secretVisible) else VisualTransformation.None,
                trailingIcon = if (password) {
                    { SecretVisibilityToggle(secretVisible) { secretVisible = !secretVisible } }
                } else {
                    trailingContent
                },
                shape = RoundedCornerShape(16.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            )
        }
    }
}

private fun buildMcpHeaders(headers: List<McpHeaderDraft>): Map<String, String> {
    return buildMap {
        headers
            .filterNot { it.name.isBlank() && it.value.isBlank() }
            .forEach { header ->
                put(header.name.trim(), header.value.trim())
            }
    }
}

private fun isValidMcpUrl(value: String): Boolean {
    val uri = runCatching { java.net.URI(value.trim()) }.getOrNull() ?: return false
    return (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) &&
        uri.host != null &&
        uri.userInfo == null &&
        uri.fragment == null
}

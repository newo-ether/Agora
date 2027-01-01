package com.newoether.agora.ui.settings

import com.newoether.agora.ui.providerLabel
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Api
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.auth.OAuthAccountState
import com.newoether.agora.data.ApiKeyEntry
import com.newoether.agora.data.BUILT_IN_REMOTE_PROVIDERS
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.CustomProviderNamePolicy
import com.newoether.agora.data.ProviderEditorCommitResult
import com.newoether.agora.data.repository.LocalModelSettings
import com.newoether.agora.data.repository.ProviderSettings
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.components.AgoraDropdownMenu
import com.newoether.agora.ui.components.AgoraDropdownMenuItem
import com.newoether.agora.ui.components.clearFocusOnTap
import com.newoether.agora.ui.components.displayName
import com.newoether.agora.ui.components.providerIcon
import com.newoether.agora.ui.icons.LocalModelIcon
import com.newoether.agora.util.Constants
import com.newoether.agora.viewmodel.CustomModelConfigurationController
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** 0 = no add flow, 1 = Provider picker, 2 = custom Provider form. */
private const val ADD_NONE = 0
private const val ADD_PICKER = 1
private const val ADD_CUSTOM = 2

@Composable
internal fun SettingsProviderPage(
    providers: ProviderSettings,
    localModels: LocalModelSettings,
    customModelConfiguration: CustomModelConfigurationController,
    accountState: (String) -> StateFlow<OAuthAccountState>?,
    documentation: StateFlow<Boolean>,
    onBack: () -> Unit,
    remoteEditor: @Composable (name: String?, close: () -> Unit, saved: () -> Unit) -> Unit,
) {
    val providerList by providers.providerList.collectAsState()

    var selectedProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var addStage by rememberSaveable { mutableIntStateOf(ADD_NONE) }
    // A built-in picked from the Add page stays unlisted until its detail page is saved.
    var pendingAdd by rememberSaveable { mutableStateOf(false) }
    val scrollState = rememberSettingsScrollState()

    val leaveDetail: () -> Unit = {
        selectedProvider = null
        // Leaving an unsaved new Provider returns to the Add page, not the list.
        if (pendingAdd) {
            pendingAdd = false
            addStage = ADD_PICKER
        }
    }

    // The picker, the custom form and the remote editor register their own back handlers later,
    // so they take precedence; this one covers the root list and the Local page.
    BackHandler(enabled = addStage == ADD_NONE) {
        if (selectedProvider != null) leaveDetail() else onBack()
    }

    // A Provider picked from the Add page opens one level deeper than the picker: the picker's
    // stage is cleared while its detail page is open, so without this the back transition from that
    // detail to the picker would keep the same depth and animate forward.
    val depth = when {
        addStage != ADD_NONE -> addStage
        selectedProvider != null && pendingAdd -> 2
        selectedProvider != null -> 1
        else -> 0
    }
    var previousDepth by remember { mutableIntStateOf(depth) }
    val forward = depth >= previousDepth
    SideEffect { previousDepth = depth }

    Box(modifier = Modifier.fillMaxSize()) {
        GuardedAnimatedContent(
            targetState = Triple(selectedProvider, addStage, depth),
            forward = forward,
        ) { (provider, stage, _) ->
            when {
                stage == ADD_CUSTOM -> SettingsSecondaryPane {
                    // The add route is the same full editor; Save creates the Provider instead of
                    // committing changes, so no field exists on only one of the two routes.
                    remoteEditor(null, { addStage = ADD_PICKER }, { addStage = ADD_NONE })
                }
                stage == ADD_PICKER -> SettingsSecondaryPane {
                    val connections by providers.connections.collectAsState()
                    val credentials = connections.credentials
                    val providerBaseUrls = connections.urls
                    ProviderAddPage(
                        listed = providerList,
                        accountState = accountState,
                        apiKeys = credentials.keys,
                        baseUrls = providerBaseUrls,
                        onBack = { addStage = ADD_NONE },
                        onAddCustom = { addStage = ADD_CUSTOM },
                        onPickBuiltIn = { name ->
                            pendingAdd = true
                            selectedProvider = name
                            addStage = ADD_NONE
                        },
                    )
                }
                provider != null -> SettingsSecondaryPane {
                    if (provider == Constants.PROVIDER_LOCAL) {
                        SettingsProviderDetailPage(localModels, documentation, leaveDetail)
                    } else {
                        remoteEditor(provider, leaveDetail) {
                            selectedProvider = null
                            pendingAdd = false
                            addStage = ADD_NONE
                        }
                    }
                }
                else -> ProviderListPage(
                    providers = providers,
                    localModels = localModels,
                    customModelConfiguration = customModelConfiguration,
                    providerList = providerList,
                    accountState = accountState,
                    scrollState = scrollState,
                    onBack = onBack,
                    onOpen = { selectedProvider = it },
                    onAdd = { addStage = ADD_PICKER },
                )
            }
        }
    }
}

internal data class ProviderStatus(val configured: Boolean, val summary: String)

/**
 * Configuration summary shared by the Provider list and the add picker. Custom Providers and
 * Ollama are configured by their Base URL; other built-ins by their API keys.
 */
@Composable
internal fun providerStatus(
    name: String,
    isUrlConfigured: Boolean,
    apiKeys: List<ApiKeyEntry>,
    baseUrls: Map<String, String>,
    accountState: (String) -> StateFlow<OAuthAccountState>?,
): ProviderStatus {
    val notConfigured = stringResource(R.string.not_configured)
    // Account Providers have no keys: signed in is configured, and the account names the summary.
    val account = remember(name) { accountState(name) }
    if (account != null) {
        val state by account.collectAsState()
        return if (state.signedIn) {
            ProviderStatus(true, state.account ?: stringResource(R.string.provider_account_signed_in))
        } else {
            ProviderStatus(false, stringResource(R.string.provider_account_signed_out))
        }
    }
    if (isUrlConfigured || name == Constants.PROVIDER_OLLAMA) {
        val url = baseUrls[name]?.takeIf(String::isNotBlank)
        return ProviderStatus(url != null, url ?: notConfigured)
    }
    val keyCount = apiKeys.count { it.provider == name }
    return if (keyCount > 0) {
        ProviderStatus(true, stringResource(R.string.provider_keys_summary, keyCount))
    } else {
        ProviderStatus(false, notConfigured)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProviderListPage(
    providers: ProviderSettings,
    localModels: LocalModelSettings,
    customModelConfiguration: CustomModelConfigurationController,
    providerList: List<String>,
    accountState: (String) -> StateFlow<OAuthAccountState>?,
    scrollState: androidx.compose.foundation.ScrollState,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onAdd: () -> Unit,
) {
    val emitSnackbar = LocalSnackbarMessage.current
    val connections by providers.connections.collectAsState()
    val credentials = connections.credentials
    val providerBaseUrls = connections.urls
    val customProviders = connections.custom
    val localChatModels by localModels.models.collectAsState()
    val trustCertificates by providers.trustUserCertificates.collectAsState(false)

    val scope = rememberCoroutineScope()
    val saveFailed = stringResource(R.string.provider_save_failed)
    fun report(save: Deferred<ProviderEditorCommitResult>) {
        scope.launch { if (save.await() != ProviderEditorCommitResult.SAVED) emitSnackbar(saveFailed) }
    }
    var renameTarget by remember { mutableStateOf<CustomProviderConfig?>(null) }
    var deleteTarget by remember { mutableStateOf<CustomProviderConfig?>(null) }
    var removeTarget by remember { mutableStateOf<String?>(null) }

    CollapsingSettingsScaffold(
        title = stringResource(R.string.settings_provider),
        onBack = onBack,
        scrollState = scrollState,
    ) {
        SettingsGroupColumn {
            val addItem: @Composable () -> Unit = {
                SettingsAddItem(label = stringResource(R.string.custom_provider_add_title), onClick = onAdd)
            }
            if (providerList.isEmpty()) {
                SettingsGroup(
                    title = stringResource(R.string.settings_provider),
                    items = listOf(
                        {
                            SettingsItem(
                                headlineContent = {
                                    Text(stringResource(R.string.provider_list_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                },
                                leadingContent = {
                                    Icon(Icons.Rounded.Api, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), modifier = Modifier.size(24.dp))
                                },
                                modifier = Modifier.heightIn(min = 64.dp),
                            )
                        },
                        addItem,
                    ),
                )
            } else {
                ReorderableSettingsGroup(
                    title = stringResource(R.string.settings_provider),
                    items = providerList,
                    keyOf = { it },
                    onMove = { providers.reorder(it) },
                    footer = listOf(addItem),
                ) { name, dragHandle ->
                    val custom = customProviders.firstOrNull { it.name == name }
                    val isBuiltIn = name in BUILT_IN_REMOTE_PROVIDERS
                    val status = providerStatus(name, isUrlConfigured = custom != null, credentials.keys, providerBaseUrls, accountState)
                    val configured = status.configured
                    var menuExpanded by remember { mutableStateOf(false) }
                    Box {
                        SettingsItem(
                            headlineContent = { Text(if (isBuiltIn && custom == null) providerLabel(name) else name) },
                            supportingContent = { Text(status.summary) },
                            leadingContent = {
                                val tint = if (configured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                val iconRes = if (isBuiltIn) providerIcon(name) else 0
                                if (iconRes != 0) Icon(painterResource(iconRes), null, tint = tint, modifier = Modifier.size(24.dp))
                                else Icon(Icons.Rounded.Api, null, tint = tint, modifier = Modifier.size(24.dp))
                            },
                            trailingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (custom != null) {
                                        Surface(shape = RoundedCornerShape(4.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                            Text(custom.protocol.displayName(), modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                    }
                                    Icon(
                                        Icons.Rounded.DragHandle,
                                        contentDescription = stringResource(R.string.provider_reorder),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = dragHandle.size(24.dp),
                                    )
                                }
                            },
                            modifier = Modifier.combinedClickable(
                                onClick = { onOpen(name) },
                                onLongClick = { menuExpanded = true },
                            ),
                        )
                        AgoraDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            tonalElevation = 16.dp,
                        ) {
                            if (custom != null) {
                                AgoraDropdownMenuItem(
                                    text = { Text(stringResource(R.string.rename)) },
                                    leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                                    onClick = { menuExpanded = false; renameTarget = custom },
                                )
                                AgoraDropdownMenuItem(
                                    text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { menuExpanded = false; deleteTarget = custom },
                                )
                            } else {
                                AgoraDropdownMenuItem(
                                    text = { Text(stringResource(R.string.provider_remove), color = MaterialTheme.colorScheme.error) },
                                    leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                    onClick = { menuExpanded = false; removeTarget = name },
                                )
                            }
                        }
                    }
                }
            }

            val localConfigured = localChatModels.isNotEmpty()
            SettingsGroup(title = stringResource(R.string.local_models_title), items = listOf {
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.local_title)) },
                    supportingContent = { Text(if (localConfigured) stringResource(R.string.provider_local_models_summary, localChatModels.size) else stringResource(R.string.not_configured)) },
                    leadingContent = { Icon(LocalModelIcon, null, tint = if (localConfigured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)) },
                    modifier = Modifier.clickable { onOpen(Constants.PROVIDER_LOCAL) },
                )
            })
            SettingsGroup(title = stringResource(R.string.advanced_settings), items = listOf {
                ProviderUserCaRow(trustCertificates) { providers.setTrustUserCertificates(it) }
            })
        }
    }

    renameTarget?.let { target ->
        RenameProviderDialog(target, customProviders, { renameTarget = null }) { trimmed ->
            report(customModelConfiguration.renameProvider(target, trimmed))
        }
    }

    deleteTarget?.let { target ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.custom_provider_delete_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.custom_provider_delete_text, target.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        report(customModelConfiguration.deleteProvider(target))
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.provider_delete)) }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    removeTarget?.let { target ->
        RemoveBuiltInProviderDialog(
            providerName = target,
            onDismiss = { removeTarget = null },
            onConfirm = { providers.removeBuiltIn(target); removeTarget = null },
        )
    }
}

@Composable
internal fun ProviderUserCaRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsItem(
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        headlineContent = { Text(stringResource(R.string.provider_user_ca)) },
        supportingContent = { Text(stringResource(R.string.provider_user_ca_desc)) },
        leadingContent = { Icon(Icons.Rounded.VerifiedUser, null, tint = MaterialTheme.colorScheme.primary) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

@Composable
private fun RenameProviderDialog(
    target: CustomProviderConfig,
    customProviders: List<CustomProviderConfig>,
    onDismiss: () -> Unit,
    onRename: (String) -> Unit,
) {
    var value by remember(target) { mutableStateOf(target.name) }
    var error by remember(target) { mutableStateOf(false) }
    AlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        onDismissRequest = { onDismiss() },
        title = { Text(stringResource(R.string.custom_provider_rename_title), fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it; error = false },
                label = { Text(stringResource(R.string.custom_provider_name_label)) },
                isError = error,
                supportingText = if (error) {{ Text(stringResource(R.string.custom_provider_name_error)) }} else null,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val trimmed = value.trim()
                error = CustomProviderNamePolicy.hasConflict(
                    name = trimmed,
                    existingNames = customProviders.map { it.name },
                    currentName = target.name,
                )
                if (!error) {
                    if (trimmed != target.name) onRename(trimmed)
                    onDismiss()
                }
            }) { Text(stringResource(R.string.custom_provider_rename)) }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text(stringResource(R.string.cancel)) } },
    )
}

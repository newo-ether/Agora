package com.newoether.agora.ui.settings

import com.newoether.agora.SHARED_STORAGE_SUPPORTED
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.sandbox.openSandboxRoot
import com.newoether.agora.sandbox.SandboxManager
import com.newoether.agora.sandbox.SandboxMirror
import com.newoether.agora.sandbox.SandboxSharedStorageAccess
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.newoether.agora.sandbox.SandboxDistribution
import com.newoether.agora.sandbox.RootfsInstallPhase

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSandboxPage(
    sandboxManager: SandboxManager,
    onBack: () -> Unit,
    showDocFab: Boolean = false,
    sharedStorageEnabled: Boolean = false,
    onSharedStorageEnabledChange: (Boolean) -> Unit = {},
    mirror: SandboxMirror = SandboxMirror.DEFAULT,
    onMirrorChange: (SandboxMirror) -> Unit = {},
    onSnackbar: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val listState = rememberSettingsLazyListState()
    val storage = rememberSandboxStorageAccess()

    // Each distribution owns a fresh dashboard snapshot; the manager owns persisted selection.
    val distribution by sandboxManager.distribution.collectAsState()
    var available by remember(distribution) { mutableStateOf(sandboxManager.isAvailableSync()) }
    var backendPackagesLoading by remember(distribution) {
        mutableStateOf(sandboxManager.packageList.value.isEmpty())
    }
    var selectingDistribution by remember { mutableStateOf(false) }
    var installRequests by remember(distribution) { mutableIntStateOf(0) }
    val selectionFailedMessage = stringResource(R.string.sandbox_distribution_switch_failed)
    val showSnackbar by rememberUpdatedState(onSnackbar)
    var installPkg by rememberSaveable(distribution.id) { mutableStateOf(sandboxManager.pendingPkgName) }
    var lastInstallResult by remember(distribution) { mutableStateOf<Boolean?>(null) }
    var deleteConfirm by remember(distribution) { mutableStateOf<String?>(null) }
    var resetConfirm by remember(distribution) { mutableStateOf(false) }
    LaunchedEffect(installPkg) { sandboxManager.pendingPkgName = installPkg }

    val terminalOutput by sandboxManager.terminalOutput.collectAsState()
    val isBusy by sandboxManager.isBusy.collectAsState()
    // Rootfs installation belongs to the manager and survives navigation.
    val installingRootfs by sandboxManager.isInstallingRootfs.collectAsState()
    val downloadProgress by sandboxManager.downloadProgress.collectAsState()
    val rootfsPhase by sandboxManager.rootfsPhase.collectAsState()
    val canManage = !isBusy && !installingRootfs && !selectingDistribution
    // Reset must stay available while a mutation runs: it cancels the running operation and
    // deletes the rootfs, which is the only recovery from a stuck install or package command.
    val canReset = !selectingDistribution

    fun chooseMirror(selected: SandboxMirror) {
        if (!canManage || selected == mirror) return
        onMirrorChange(selected)
        // Persist first, then rewrite the installed guest so its next package operation uses it.
        if (available) {
            scope.launch { sandboxManager.applyMirror(selected) }
        }
    }

    fun clearPackageState() {
        installPkg = ""
        deleteConfirm = null
        lastInstallResult = null
    }

    fun installPackage(name: String) {
        if (!canManage) return
        installPkg = name; lastInstallResult = null; sandboxManager.installPackage(name)
    }

    fun upgradePackages() {
        if (!canManage) return
        lastInstallResult = null
        sandboxManager.upgradePackages()
    }

    // Recheck on page entry, selection or an Install tap, even if the running state is too brief to draw.
    // The backend emits install failures independently; this check only updates the dashboard.
    LaunchedEffect(distribution, installRequests, isBusy) {
        // A package operation owns the mutation boundary; refreshing now would only queue behind it
        // and leave the page spinning forever. The cached snapshot stays on screen instead.
        if (isBusy) return@LaunchedEffect
        try {
            sandboxManager.isInstallingRootfs.first { !it }
            available = sandboxManager.isAvailable()
            if (available) sandboxManager.refreshPackageList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugLog.w("SettingsSandboxPage", "Failed to refresh sandbox environment", e)
        } finally {
            backendPackagesLoading = false
        }
    }

    val packageSnapshot by sandboxManager.packageList.collectAsState()
    val backendPackages = if (backendPackagesLoading) emptyList() else packageSnapshot
    val pkgCount = backendPackages.size
    var diskUsageMB by remember(distribution) { mutableLongStateOf(0L) }
    LaunchedEffect(distribution, backendPackages.size, available, isBusy) {
        if (!isBusy) {
            try { diskUsageMB = sandboxManager.getDiskUsageMB() } catch (_: Exception) {}
        }
    }


    fun selectDistribution(selected: SandboxDistribution) {
        selectingDistribution = true
        scope.launch {
            try {
                if (sandboxManager.selectDistribution(selected)) {
                    clearPackageState()
                    resetConfirm = false
                } else {
                    showSnackbar(sandboxManager.lastError?.takeIf(String::isNotBlank) ?: selectionFailedMessage)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showSnackbar(e.message?.takeIf(String::isNotBlank) ?: selectionFailedMessage)
            } finally {
                selectingDistribution = false
            }
        }
    }

    CollapsingSettingsLazyScaffold(
        title = stringResource(R.string.sandbox_mgmt_title),
        onBack = onBack,
        listState = listState,
        floatingActionButton = { if (showDocFab) DocumentationFab("sandbox.md") }
    ) {
        item {
            SandboxEnvironment(
                distribution, available, diskUsageMB, pkgCount, canManage,
                SandboxInstallation(installingRootfs, rootfsPhase, downloadProgress), mirror,
                ::chooseMirror, ::upgradePackages, ::selectDistribution,
                onInstall = {
                    clearPackageState()
                    sandboxManager.installRootfs()
                    installRequests++
                },
            )
        }
        if (available) {
            item {
                SandboxFilesGroup(
                    sharedStorageEnabled, storage.granted,
                    onSharedStorageEnabledChange, storage.request,
                )
            }
            item {
                SandboxInstallGroup(
                    installPkg, lastInstallResult, canManage, isBusy, terminalOutput,
                    distribution.quickPackages,
                    onNameChange = {
                        installPkg = it
                        lastInstallResult = null
                    },
                    installPackage = ::installPackage,
                )
            }
            installedPackages(backendPackages, backendPackagesLoading, canManage) { deleteConfirm = it }
            item { SandboxResetGroup(canReset) { resetConfirm = true } }
            // Doc FAB clearance
            if (showDocFab) {
                item(key = "doc_spacer") { Spacer(modifier = Modifier.height(80.dp)) }
            }
        }
    }

    SandboxConfirmations(
        deleteConfirm, resetConfirm, canManage, canReset,
        dismissDelete = { deleteConfirm = null },
        dismissReset = { resetConfirm = false },
        onDelete = sandboxManager::removePackage,
        onReset = {
            scope.launch {
                if (sandboxManager.reset()) {
                    available = false
                    clearPackageState()
                }
            }
        },
    )
}

private data class SandboxInstallation(
    val installing: Boolean,
    val phase: RootfsInstallPhase?,
    val progress: Float?,
)

@Composable
private fun SandboxEnvironment(
    distribution: SandboxDistribution,
    available: Boolean,
    diskUsageMB: Long,
    pkgCount: Int,
    canManage: Boolean,
    installation: SandboxInstallation,
    mirror: SandboxMirror,
    chooseMirror: (SandboxMirror) -> Unit,
    upgradePackages: () -> Unit,
    selectDistribution: (SandboxDistribution) -> Unit,
    onInstall: () -> Unit,
) {
    SettingsGroup(
        title = stringResource(R.string.sandbox_env),
        items = if (available) listOf({
            SettingsItem(
                headlineContent = { Text("${distribution.displayName} ${distribution.versionLabel}") },
                supportingContent = {
                    Column {
                        Text(
                            if (diskUsageMB < 1024) stringResource(R.string.sandbox_disk_usage_mb, diskUsageMB)
                            else stringResource(R.string.sandbox_disk_usage_gb, diskUsageMB / 1024f),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(R.string.sandbox_dashboard_summary, pkgCount),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
                leadingContent = { SandboxDistributionIcon(distribution) },
                trailingContent = {
                    SandboxActionButton(
                        onClick = { upgradePackages() },
                        enabled = canManage,
                    ) {
                        Text(stringResource(R.string.sandbox_upgrade))
                    }
                },
            )
        }, {
            SettingsSandboxMirrorItem(mirror, canManage, chooseMirror)
        }) else listOf({
            SettingsSandboxDistributionItem(distribution, enabled = canManage) { selected ->
                selectDistribution(selected)
            }
        }, {
            SettingsSandboxInstallItem(
                distribution = distribution,
                enabled = canManage,
                installing = installation.installing,
                phase = installation.phase,
                downloadProgress = installation.progress,
                onInstall = onInstall,
            )
        }, {
            SettingsSandboxMirrorItem(mirror, canManage, chooseMirror)
        }),
    )
}

@Composable
private fun SandboxFilesGroup(
    sharedStorageEnabled: Boolean,
    sharedStorageAccessGranted: Boolean,
    onSharedStorageEnabledChange: (Boolean) -> Unit,
    requestSharedStorageAccess: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    SettingsGroup(
        title = stringResource(R.string.sandbox_browse_files),
        items = buildList {
            add {
                SettingsItem(
                    headlineContent = {
                        Text(
                            stringResource(R.string.sandbox_browse_files),
                            fontWeight = FontWeight.Medium,
                        )
                    },
                    supportingContent = {
                        Text(
                            stringResource(R.string.sandbox_browse_files_desc),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.Folder,
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    modifier = Modifier.clickable {
                        try {
                            ctx.openSandboxRoot()
                        } catch (e: Exception) {
                            DebugLog.w(
                                "SettingsSandboxPage",
                                "Failed to open sandbox root",
                                e,
                            )
                        }
                    },
                )
            }
            if (!SHARED_STORAGE_SUPPORTED) return@buildList
            add {
                SettingsItem(
                    headlineContent = {
                        Text(stringResource(R.string.sandbox_shared_storage))
                    },
                    supportingContent = {
                        Text(
                            when {
                                sharedStorageEnabled &&
                                    sharedStorageAccessGranted ->
                                    stringResource(
                                        R.string.sandbox_shared_storage_mounted,
                                    )
                                sharedStorageEnabled ->
                                    stringResource(
                                        R.string.sandbox_shared_storage_permission_required,
                                    )
                                else -> stringResource(
                                    R.string.sandbox_shared_storage_desc,
                                )
                            },
                        )
                    },
                    leadingContent = {
                        Icon(
                            Icons.Rounded.SdStorage,
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = sharedStorageEnabled,
                            onCheckedChange = onSharedStorageEnabledChange,
                        )
                    },
                    modifier = Modifier.clickable {
                        onSharedStorageEnabledChange(!sharedStorageEnabled)
                    },
                )
            }
            // Show the scope of access before opening the Android grant screen.
            if (
                sharedStorageEnabled &&
                !sharedStorageAccessGranted
            ) {
                add {
                    SettingsItem(
                        headlineContent = {
                            Text(
                                stringResource(
                                    R.string.sandbox_shared_storage_grant,
                                ),
                            )
                        },
                        supportingContent = {
                            Text(
                                stringResource(
                                    R.string.sandbox_shared_storage_warning,
                                ),
                            )
                        },
                        leadingContent = {
                            Icon(Icons.Rounded.AdminPanelSettings, null)
                        },
                        modifier = Modifier.clickable {
                            requestSharedStorageAccess()
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun SandboxResetGroup(
    canReset: Boolean,
    onReset: () -> Unit,
) {
    Spacer(Modifier.height(24.dp))
    SettingsGroup(bottomPadding = 0.dp, title = stringResource(R.string.sandbox_danger_zone), items = listOf({
        SettingsItem(
            headlineContent = {
                Text(
                    stringResource(R.string.sandbox_reset),
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
            },
            supportingContent = {
                Text(
                    stringResource(R.string.sandbox_reset_desc),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            leadingContent = {
                Icon(
                    Icons.Rounded.DeleteForever,
                    null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            modifier = Modifier.clickable(enabled = canReset) { onReset() }
        )
    }))
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SandboxConfirmations(
    deleteConfirm: String?,
    resetConfirm: Boolean,
    canManage: Boolean,
    canReset: Boolean,
    dismissDelete: () -> Unit,
    dismissReset: () -> Unit,
    onDelete: (String) -> Unit,
    onReset: () -> Unit,
) {
    // ── Delete confirm dialog ──
    deleteConfirm?.let { pkgName ->
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { dismissDelete() },
            title = { Text(stringResource(R.string.sandbox_remove_pkg_title, pkgName), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.sandbox_remove_pkg_desc, pkgName)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!canManage) return@TextButton
                        dismissDelete()
                        onDelete(pkgName)
                    },
                    enabled = canManage,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { dismissDelete() }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }

    // ── Reset confirm dialog ──
    if (resetConfirm) {
        AlertDialog(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            onDismissRequest = { dismissReset() },
            title = { Text(stringResource(R.string.sandbox_reset_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.sandbox_reset_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (!canReset) return@TextButton
                        dismissReset()
                        onReset()
                    },
                    enabled = canReset,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { dismissReset() }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
}

private class SandboxStorageAccess(val granted: Boolean, val request: () -> Unit)

@Composable
private fun rememberSandboxStorageAccess(): SandboxStorageAccess {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var sharedStorageAccessGranted by remember {
        mutableStateOf(SandboxSharedStorageAccess.isGranted(ctx))
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        sharedStorageAccessGranted = SandboxSharedStorageAccess.isGranted(ctx)
    }
    val sharedStorageSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        sharedStorageAccessGranted = SandboxSharedStorageAccess.isGranted(ctx)
    }
    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        sharedStorageAccessGranted = SandboxSharedStorageAccess.isGranted(ctx)
    }
    fun requestSharedStorageAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            SandboxSharedStorageAccess.settingsIntent(ctx)
                ?.let(sharedStorageSettingsLauncher::launch)
        } else {
            legacyStoragePermissionLauncher.launch(
                SandboxSharedStorageAccess.legacyPermissions,
            )
        }
    }
    return SandboxStorageAccess(sharedStorageAccessGranted, ::requestSharedStorageAccess)
}

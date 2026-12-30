package com.newoether.agora.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator as CircularProgressIndicator
import com.newoether.agora.ui.motion.LocalAgoraMotionPolicy
import androidx.compose.runtime.*
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.newoether.agora.R
import com.newoether.agora.sandbox.SandboxManager.PackageInfo
import androidx.compose.foundation.lazy.LazyListScope

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SandboxInstallGroup(
    installPkg: String,
    lastInstallResult: Boolean?,
    canManage: Boolean,
    isBusy: Boolean,
    terminalOutput: String,
    quickPkgs: List<String>,
    onNameChange: (String) -> Unit,
    installPackage: (String) -> Unit,
) {
    val motionPolicy = LocalAgoraMotionPolicy.current
    val showTerminal = terminalOutput.isNotBlank()
    SettingsGroup(title = stringResource(R.string.sandbox_install_packages), items = listOf({
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            // Input row
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = installPkg,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.sandbox_package_name)) },
                    placeholder = { Text(stringResource(R.string.sandbox_package_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                val installDone = installPkg.isNotBlank() && lastInstallResult != null && !isBusy
                val btnBgColor by animateColorAsState(
                    targetValue = when {
                        !canManage || installPkg.isBlank() -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        lastInstallResult == true -> MaterialTheme.colorScheme.secondaryContainer
                        lastInstallResult == false -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.primary
                    },
                    animationSpec = tween(400)
                )
                val btnContentColor by animateColorAsState(
                    targetValue = when {
                        !canManage || installPkg.isBlank() -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        lastInstallResult == true -> MaterialTheme.colorScheme.onSecondaryContainer
                        lastInstallResult == false -> MaterialTheme.colorScheme.onErrorContainer
                        else -> MaterialTheme.colorScheme.onPrimary
                    },
                    animationSpec = tween(400)
                )
                Button(
                    onClick = { installPackage(installPkg.trim()) },
                    enabled = canManage && installPkg.isNotBlank() && lastInstallResult == null,
                    shape = RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp, topEnd = 28.dp, bottomEnd = 28.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = btnBgColor,
                        contentColor = btnContentColor,
                        disabledContainerColor = btnBgColor,
                        disabledContentColor = btnContentColor
                    ),
                    modifier = Modifier.height(56.dp).widthIn(min = 110.dp).offset(y = 4.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.primary)
                    } else if (installDone) {
                        Text(if (lastInstallResult == true) stringResource(R.string.sandbox_installed_label) else stringResource(R.string.sandbox_failed_label))
                    } else {
                        Text(stringResource(R.string.sandbox_install))
                    }
                }
            }

            // Terminal output (fixed-height, terminal theme, auto-scroll)
            AnimatedVisibility(
                visible = showTerminal && terminalOutput.isNotBlank(),
                enter = if (motionPolicy.allowSpatialTransitions) {
                    expandVertically() + fadeIn()
                } else {
                    fadeIn()
                },
                exit = if (motionPolicy.allowSpatialTransitions) {
                    shrinkVertically() + fadeOut()
                } else {
                    fadeOut()
                },
            ) {
                val termScroll = rememberScrollState()
                LaunchedEffect(
                    terminalOutput,
                    motionPolicy.allowProgrammaticScrollMotion,
                ) {
                    if (motionPolicy.allowProgrammaticScrollMotion) {
                        termScroll.animateScrollTo(termScroll.maxValue)
                    } else {
                        termScroll.scrollTo(termScroll.maxValue)
                    }
                }
                val terminalFg = MaterialTheme.colorScheme.onSurface
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 4.dp,
                    modifier = Modifier.padding(top = 16.dp).fillMaxWidth().height(260.dp)
                ) {
                    SelectionContainer {
                        Text(
                            terminalOutput,
                            modifier = Modifier.padding(12.dp).fillMaxWidth()
                                .verticalScroll(termScroll)
                                .nestedScroll(object : NestedScrollConnection {
                                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset = available
                                    override suspend fun onPreFling(available: Velocity): Velocity = available
                                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = available
                                }),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily(Font(R.font.jetbrains_mono_regular)),
                                lineHeight = 18.sp
                            ),
                            color = terminalFg
                        )
                    }
                }
            }

            // Quick install chips
            Spacer(Modifier.height(16.dp))
            Text(
                stringResource(R.string.sandbox_quick_install) + ":",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(4.dp))
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                quickPkgs.forEach { pkg ->
                    FilterChip(
                        selected = false,
                        onClick = { installPackage(pkg) },
                        enabled = canManage,
                        label = { Text(pkg, style = MaterialTheme.typography.labelSmall) }
                    )
                }
            }
        }
    }))
}

internal fun LazyListScope.installedPackages(
    backendPackages: List<PackageInfo>,
    backendPackagesLoading: Boolean,
    canManage: Boolean,
    onDelete: (String) -> Unit,
) {
    val pkgCount = backendPackages.size
    // Section header
    item(key = "installed_header") {
        Text(
            text = stringResource(R.string.sandbox_installed_fmt, pkgCount),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
        )
    }
    // Each package as its own LazyColumn item — avoids composing all
    // packages in a single frame when the list is large.
    when {
        backendPackagesLoading -> item(key = "loading") {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(20.dp))
            }
        }
        backendPackages.isEmpty() -> item(key = "empty") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                SettingsItem(
                    headlineContent = {
                        Text(stringResource(R.string.sandbox_no_packages), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    leadingContent = {
                        Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f))
                    }
                )
            }
        }
        else -> items(backendPackages.size, key = { backendPackages[it].name }) { idx ->
            val pkg = backendPackages[idx]
            val isFirst = idx == 0
            val isLast = idx == backendPackages.lastIndex
            val shape = when {
                backendPackages.size == 1 -> RoundedCornerShape(24.dp)
                isFirst -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 5.dp, bottomEnd = 5.dp)
                isLast -> RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
                else -> RoundedCornerShape(5.dp)
            }
            Surface(
                shape = shape,
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 1.dp,
                modifier = Modifier.fillMaxWidth().then(if (idx > 0) Modifier.padding(top = 2.dp) else Modifier)
            ) {
                SettingsItem(
                    headlineContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(pkg.name, fontWeight = FontWeight.Medium)
                            if (pkg.version.isNotBlank()) {
                                Spacer(Modifier.width(6.dp))
                                Surface(shape = RoundedCornerShape(3.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                                    Text("v${pkg.version}", Modifier.padding(horizontal = 4.dp, vertical = 1.dp), maxLines = 1,
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                        }
                    },
                    supportingContent = {
                        if (pkg.description.isNotBlank()) Text(pkg.description.take(80), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    leadingContent = { Icon(Icons.Rounded.Inventory2, null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = {
                        IconButton(onClick = { onDelete(pkg.name) }, enabled = canManage, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Rounded.Close, stringResource(R.string.sandbox_remove_content_desc), modifier = Modifier.size(16.dp))
                        }
                    }
                )
            }
        }
    }
}

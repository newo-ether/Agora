package com.newoether.agora.ui.settings

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.newoether.agora.R
import com.newoether.agora.data.SSH_AUTH_PASSWORD
import com.newoether.agora.data.SSH_AUTH_PRIVATE_KEY
import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.data.isShellDeviceNameAvailable
import com.newoether.agora.data.repository.ShellDeviceSettings
import com.newoether.agora.ui.common.LocalSnackbarMessage
import com.newoether.agora.ui.components.rememberUnsavedChangesBack
import com.newoether.agora.ui.motion.MotionAwareCircularProgressIndicator
import com.newoether.agora.util.SshClient
import com.newoether.agora.util.validateSshPrivateKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One explicit-save draft. Its opening snapshot never follows persisted device emissions. */
@Composable
internal fun SettingsShellDeviceEditor(
    initial: ShellDeviceConfig,
    isNew: Boolean,
    shell: ShellDeviceSettings,
    verifyHostKey: suspend (ShellDeviceConfig) -> Result<Pair<String, String>>,
    existingDevices: List<ShellDeviceConfig>,
    showDocFab: Boolean,
    isCurrent: () -> Boolean,
    onBack: () -> Unit,
) {
    val emitSnackbar = LocalSnackbarMessage.current
    val openingSnapshot = remember {
        if (isNew && initial.sshUser == "root") initial.copy(sshUser = "") else initial
    }
    val draftState = remember { mutableStateOf(openingSnapshot) }
    var draft by draftState
    var portInput by remember { mutableStateOf(openingSnapshot.sshPort.toString()) }
    var guideVisible by remember { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveAttempt by remember { mutableIntStateOf(0) }
    var saveRejected by remember { mutableStateOf(false) }
    var importingKey by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<Int?>(null) }
    val verification = remember { HostKeyVerification() }
    var validationJob by remember { mutableStateOf<Job?>(null) }
    val latestIsCurrent by rememberUpdatedState(isCurrent)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val saveFailureMessage by rememberUpdatedState(stringResource(R.string.img_save_failed))
    val pageActive = LocalSettingsScrollRetentionActive.current

    fun close() {
        closed = true
        validationJob?.cancel()
        verification.cancel()
    }
    fun ownsEditor() = !closed && latestIsCurrent() && !guideVisible
    fun leave() {
        if (!ownsEditor()) return
        close()
        onBack()
    }
    // Crossfade may reactivate the same composition before disposal. This entry never reopens.
    SideEffect {
        if (!pageActive || !latestIsCurrent()) close()
    }
    DisposableEffect(Unit) {
        onDispose { close() }
    }
    val guardedBack = rememberUnsavedChangesBack(
        hasUnsavedChanges = draft != openingSnapshot || portInput != openingSnapshot.sshPort.toString() || importingKey,
        onBack = ::leave,
        enabled = pageActive && ownsEditor(),
    )

    fun update(next: ShellDeviceConfig) {
        if (!ownsEditor() || saving) return
        if (next == draft) return
        if (next.type != draft.type) importingKey = false
        draft = next
        saveRejected = false
        authError = null
        verification.invalidate()
    }
    fun normalizedDraft() = normalizedShellDraft(draft, portInput)
    val nameAvailable = isShellDeviceNameAvailable(draft, existingDevices)
    val nameError = saveRejected || (draft.name.isNotBlank() && !nameAvailable)
    val validRoute = draft.type == "ssh" || !draft.serverUrl.trim().startsWith("tc") ||
        (com.newoether.agora.util.Tailcat.valid(draft.serverUrl.trim()) && draft.apiKey.isNotBlank())
    val canSave = validRoute && ownsEditor() && nameAvailable && !saving && !importingKey && !verification.verifying &&
        (draft.type != "ssh" || draft.sshAuthMode != SSH_AUTH_PRIVATE_KEY || draft.sshPrivateKey.isNotBlank())

    fun saveDraft() {
        val nameIsAvailable = isShellDeviceNameAvailable(draft, existingDevices)
        if (!validRoute || !ownsEditor() || !nameIsAvailable || saving || importingKey || verification.verifying ||
            (draft.type == "ssh" && draft.sshAuthMode == SSH_AUTH_PRIVATE_KEY && draft.sshPrivateKey.isBlank())) return
        saving = true
        authError = null
        val request = normalizedDraft()
        val attempt = ++saveAttempt
        validationJob = scope.launch {
            try {
                if (request.type == "ssh" && request.sshAuthMode == SSH_AUTH_PRIVATE_KEY) {
                    withContext(Dispatchers.IO) {
                        validateSshPrivateKey(request.sshPrivateKey, request.sshKeyPassphrase)
                    }
                }
                if (!ownsEditor() || saveAttempt != attempt) return@launch
                val onResult: (Boolean) -> Unit = { saved ->
                    // Repository completion may outlive both the page and a later edit of this ID.
                    scope.launch {
                        if (ownsEditor() && saveAttempt == attempt && saving) {
                            if (saved) leave()
                            else {
                                saving = false
                                saveRejected = true
                            }
                        }
                    }
                }
                val onError: (Exception) -> Unit = {
                    scope.launch {
                        if (ownsEditor() && saveAttempt == attempt && saving) {
                            saving = false
                            emitSnackbar(saveFailureMessage)
                        }
                    }
                }
                if (isNew) shell.add(request, onResult, onError)
                else shell.update(openingSnapshot, request, onResult, onError)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (ownsEditor() && saveAttempt == attempt) {
                    saving = false
                    authError = sshPrivateKeyErrorResource(error)
                }
            }
        }
    }

    GuardedAnimatedContent(targetState = guideVisible, forward = guideVisible,
        contentKey = { if (it) "conch-guide" else "editor" }) { guide ->
        if (guide) {
            SettingsSecondaryPane {
                SettingsConchGuidePage(onBack = { if (!closed && latestIsCurrent()) guideVisible = false })
            }
        } else {
            val paneActive by rememberUpdatedState(LocalSettingsScrollRetentionActive.current)
            var paneClosed by remember { mutableStateOf(false) }
            SideEffect { if (!paneActive) paneClosed = true }
            val entryOwnsEditor = ::ownsEditor
            val ownsEditor = { !paneClosed && paneActive && entryOwnsEditor() }
            val latestSaveDraft by rememberUpdatedState({ saveDraft() })
            val save = { if (ownsEditor()) latestSaveDraft() }
            val updateDraft = ::update
            val update: (ShellDeviceConfig) -> Unit = { if (ownsEditor()) updateDraft(it) }
            val editorBack = guardedBack
            val guardedBack = { if (ownsEditor()) editorBack() }
            CollapsingSettingsScaffold(
                title = if (isNew) stringResource(R.string.shell_add_device) else initial.name,
                onBack = guardedBack,
                actions = {
                    ShellSaveAction(saving, canSave && ownsEditor(), save)
                },
                floatingActionButton = { if (showDocFab) DocumentationFab("shell.md") },
            ) {
                SettingsGroupColumn {
                    if (isNew) SettingsInstallationHelp(
                        conch = true,
                        enabled = ownsEditor() && !saving && !verification.verifying && !importingKey,
                        onClick = {
                            if (ownsEditor() && !saving && !verification.verifying && !importingKey) guideVisible = true
                        },
                    )
                    ShellConnectionGroup(draftState, portInput, nameError, update, { ownsEditor() && !saving }) {
                        if (ownsEditor() && !saving) {
                            portInput = it.filter(Char::isDigit)
                            verification.invalidate()
                        }
                    }
                    if (draft.type == "ssh") {
                        SettingsSshAuthenticationEditor(
                            device = draft,
                            onChange = update,
                            onImportingChange = { if (ownsEditor() && !saving) importingKey = it },
                            saveError = authError,
                            isCurrent = { ownsEditor() && pageActive },
                            enabled = !saving,
                        )
                        verification.HostKeyGroup(draftState, ownsEditor() && !saving, importingKey, update) {
                            if (ownsEditor() && !saving && !verification.verifying) {
                                verification.start(scope, ownsEditor, ::normalizedDraft) {
                                    verifyHostKey(it)
                                }
                            }
                        }
                    } else {
                        ConchKeyGroup(draftState, update)
                    }
                }
                if (showDocFab) Spacer(Modifier.height(80.dp))
            }
        }
    }

    verification.ConfirmHostKey(::ownsEditor, ::normalizedDraft, draftState, ::update)
}

internal fun normalizedShellDraft(draft: ShellDeviceConfig, portInput: String): ShellDeviceConfig {
    val ssh = draft.type == "ssh"
    val privateKey = ssh && draft.sshAuthMode == SSH_AUTH_PRIVATE_KEY
    return draft.copy(
        name = draft.name.trim(),
        description = draft.description.trim(),
        serverUrl = if (ssh) "" else draft.serverUrl.trim(),
        apiKey = if (ssh) "" else draft.apiKey.trim(),
        conchPublicKey = if (ssh) "" else draft.conchPublicKey,
        sshHost = if (ssh) draft.sshHost.trim() else "",
        sshPort = portInput.toIntOrNull() ?: 22,
        sshUser = if (ssh) draft.sshUser.trim().ifBlank { "root" } else "root",
        sshAuthMode = if (ssh) draft.sshAuthMode else SSH_AUTH_PASSWORD,
        sshPassword = if (ssh && !privateKey) draft.sshPassword else "",
        sshPrivateKey = if (privateKey) draft.sshPrivateKey else "",
        sshPrivateKeyName = if (privateKey) draft.sshPrivateKeyName else "",
        sshKeyPassphrase = if (privateKey) draft.sshKeyPassphrase else "",
        sshHostKey = if (ssh) draft.sshHostKey else "",
    )
}

private class HostKeyVerification {
    var verifying by mutableStateOf(false)
    var verifyError by mutableStateOf<String?>(null)
    var verifiedDraft by mutableStateOf<ShellDeviceConfig?>(null)
    var pendingVerify by mutableStateOf<Pair<String, String>?>(null)
    private var verifyJob: Job? = null

    fun cancel() { verifyJob?.cancel() }

    fun invalidate() {
        pendingVerify = null
        verifiedDraft = null
    }

    fun start(
        scope: CoroutineScope,
        ownsEditor: () -> Boolean,
        normalizedDraft: () -> ShellDeviceConfig,
        verify: suspend (ShellDeviceConfig) -> Result<Pair<String, String>>,
    ) {
        verifying = true
        verifyError = null
        val request = normalizedDraft()
        verifyJob = scope.launch {
            try {
                val result = verify(request)
                if (ownsEditor() && request == normalizedDraft()) {
                    result.fold(
                        onSuccess = { verifiedDraft = request; pendingVerify = it },
                        onFailure = { verifyError = it.message },
                    )
                }
            } finally {
                if (ownsEditor()) verifying = false
            }
        }
    }
}

@Composable
private fun HostKeyVerification.ConfirmHostKey(
    ownsEditor: () -> Boolean,
    normalizedDraft: () -> ShellDeviceConfig,
    draftState: State<ShellDeviceConfig>,
    update: (ShellDeviceConfig) -> Unit,
) {
    val draft by draftState
    pendingVerify?.let { (key, fingerprint) ->
        if (ownsEditor()) {
            AlertDialog(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                onDismissRequest = { pendingVerify = null },
                icon = { Icon(Icons.Rounded.Shield, null, tint = MaterialTheme.colorScheme.primary) },
                title = { Text(stringResource(R.string.shell_ssh_verify_title), fontWeight = FontWeight.Bold) },
                text = {
                    Column {
                        Text(stringResource(R.string.shell_ssh_verify_message))
                        Spacer(Modifier.height(12.dp))
                        Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                            Text(fingerprint, Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (ownsEditor() && verifiedDraft == normalizedDraft() && draft.type == "ssh") {
                            update(draft.copy(sshHostKey = key))
                        }
                        pendingVerify = null
                        verifiedDraft = null
                    }) { Text(stringResource(R.string.shell_ssh_trust)) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingVerify = null }) { Text(stringResource(R.string.cancel)) }
                },
            )
        }
    }
}

@Composable
private fun ShellSaveAction(
    saving: Boolean,
    enabled: Boolean,
    save: () -> Unit,
) {
    Box(Modifier.size(48.dp).testTag("shell-save-slot"), contentAlignment = Alignment.Center) {
        Crossfade(
            targetState = saving,
            modifier = Modifier.fillMaxSize(),
            animationSpec = tween(250),
            label = "shell-device-save",
        ) { busy ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (busy) {
                    MotionAwareCircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = save, enabled = enabled) {
                        Icon(Icons.Rounded.Save, stringResource(R.string.save))
                    }
                }
            }
        }
    }
}

@Composable
private fun ShellConnectionGroup(
    draftState: State<ShellDeviceConfig>,
    portInput: String,
    nameError: Boolean,
    update: (ShellDeviceConfig) -> Unit,
    canEdit: () -> Boolean,
    onPort: (String) -> Unit,
) {
    val draft by draftState
    SettingsGroup(
        title = stringResource(R.string.mcp_connection),
        items = buildList {
            add {
                SettingsIconContent(Icons.Rounded.SwapHoriz) {
                    Text(
                        stringResource(R.string.shell_device_type),
                        modifier = Modifier.settingsHeading(),
                        style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(10.dp))
                    PillTabSwitcher(
                        tabs = listOf("Conch", "SSH"),
                        selectedIndex = if (draft.type == "ssh") 1 else 0,
                        onSelect = { index ->
                            val type = if (index == 1) "ssh" else "conch"
                            if (canEdit() && draft.type != type) {
                                update(ShellDeviceConfig(
                                    id = draft.id, name = draft.name,
                                    description = draft.description, type = type, sshUser = "", enabled = draft.enabled,
                                ))
                                onPort("22")
                            }
                        },
                    )
                }
            }
            add {
                SettingsIconContent(
                    Icons.AutoMirrored.Rounded.Label,
                    modifier = Modifier.testTag("shell-device-identity"),
                ) {
                    McpLabeledField(
                        label = stringResource(R.string.shell_device_name),
                        modifier = Modifier.testTag("shell-field-name"),
                        value = draft.name,
                        onValueChange = { update(draft.copy(name = it)) },
                        isError = nameError,
                        supportingText = if (nameError) stringResource(R.string.custom_provider_name_error) else null,
                        placeholder = stringResource(R.string.shell_device_name_hint),
                    )
                    Spacer(Modifier.height(12.dp))
                    McpLabeledField(
                        label = stringResource(R.string.shell_device_desc),
                        modifier = Modifier.testTag("shell-field-description"),
                        value = draft.description,
                        onValueChange = { update(draft.copy(description = it)) },
                        placeholder = stringResource(R.string.shell_device_desc_hint),
                    )
                }
            }
            if (draft.type == "ssh") {
                add {
                    SettingsIconContent(Icons.Rounded.Dns) {
                        SshEndpointFields(draft.sshHost, portInput, { update(draft.copy(sshHost = it)) }, onPort)
                    }
                }
            } else {
                add {
                    SettingsIconContent(Icons.Rounded.Link) {
                        TailcatField(
                            label = stringResource(R.string.shell_device_url),
                            modifier = Modifier.testTag("shell-field-url"),
                            value = draft.serverUrl,
                            onValueChange = { update(draft.copy(serverUrl = it)) },
                            placeholder = stringResource(R.string.shell_device_url_hint),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun SshEndpointFields(
    host: String,
    portInput: String,
    onHost: (String) -> Unit,
    onPort: (String) -> Unit,
) {
    val hostField: @Composable (Modifier) -> Unit = { layout ->
        McpLabeledField(
            label = stringResource(R.string.shell_device_host),
            modifier = layout.testTag("shell-field-host"),
            value = host,
            onValueChange = onHost,
            placeholder = stringResource(R.string.shell_device_host_hint),
        )
    }
    val portField: @Composable (Modifier) -> Unit = { layout ->
        McpLabeledField(
            label = stringResource(R.string.shell_device_port),
            modifier = layout.testTag("shell-field-port"),
            value = portInput,
            onValueChange = onPort,
            keyboardType = KeyboardType.Number,
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("shell-ssh-endpoint")) {
        val fontScale = LocalDensity.current.fontScale
        val inline = maxWidth >= 264.dp * fontScale
        if (inline) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                hostField(Modifier.weight(1f))
                portField(Modifier.width(96.dp))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                hostField(Modifier.fillMaxWidth())
                portField(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun HostKeyVerification.HostKeyGroup(
    draftState: State<ShellDeviceConfig>,
    canEdit: Boolean,
    importingKey: Boolean,
    update: (ShellDeviceConfig) -> Unit,
    onVerify: () -> Unit,
) {
    val draft by draftState
    SettingsGroup(
        title = stringResource(R.string.shell_ssh_host_key),
        items = listOf {
            Column {
                val pinned = draft.sshHostKey.isNotBlank()
                val fingerprint = remember(draft.sshHostKey) {
                    if (pinned) SshClient.fingerprintSha256(draft.sshHostKey) else ""
                }
                SettingsItem(
                    headlineContent = { Text(stringResource(R.string.shell_ssh_host_key)) },
                    supportingContent = {
                        Text(
                            stringResource(if (pinned) R.string.shell_ssh_host_key_pinned else R.string.shell_ssh_host_key_not_pinned),
                            color = if (pinned) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                        )
                        if (pinned) Text(fingerprint)
                    },
                    leadingContent = {
                        Icon(
                            if (pinned) Icons.Rounded.VerifiedUser else Icons.Rounded.GppMaybe,
                            null,
                            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        )
                    },
                    trailingContent = if (pinned) ({
                        IconButton(
                            onClick = { update(draft.copy(sshHostKey = "")) },
                            enabled = canEdit,
                        ) {
                            Icon(Icons.Rounded.Delete, stringResource(R.string.shell_ssh_unpin), tint = MaterialTheme.colorScheme.error)
                        }
                    }) else null,
                )
                verifyError?.let {
                    Text(it, modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error)
                }
                OutlinedButton(
                    onClick = onVerify,
                    enabled = canEdit && !verifying && !importingKey && draft.sshHost.isNotBlank() &&
                        (draft.sshAuthMode != SSH_AUTH_PRIVATE_KEY || draft.sshPrivateKey.isNotBlank()),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Crossfade(
                        targetState = verifying,
                        modifier = Modifier.size(24.dp),
                        animationSpec = tween(250),
                        label = "shell-host-key-verify",
                    ) { busy ->
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (busy) MotionAwareCircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Rounded.Shield, null, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.shell_ssh_verify_host_key))
                }
            }
        },
    )
}

@Composable
private fun ConchKeyGroup(
    draftState: State<ShellDeviceConfig>,
    update: (ShellDeviceConfig) -> Unit,
) {
    val draft by draftState
    SettingsGroup(title = stringResource(R.string.shell_authentication), items = listOf {
        SettingsIconContent(Icons.Rounded.Key) {
            McpLabeledField(
                label = stringResource(R.string.shell_device_key),
                modifier = Modifier.testTag("shell-field-key"),
                value = draft.apiKey,
                onValueChange = { update(draft.copy(apiKey = it)) },
                placeholder = stringResource(R.string.shell_device_key_hint),
                password = true,
            )
        }
    })
}

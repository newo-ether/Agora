package com.newoether.agora.viewmodel

import com.newoether.agora.data.ShellDeviceConfig

/** Preview schema data cannot open a connection or re-read settings. */
data class ShellTarget(val name: String, val type: String)

/** Admitted targets can only be revoked. Never substitute a new target or key during dispatch. */
data class ShellGrant(
    val shellEnabled: Boolean = false,
    val sandboxEnabled: Boolean = false,
    val sandboxSharedStorageEnabled: Boolean = false,
    private val shellDevices: List<ShellDeviceConfig> = emptyList(),
    private val currentShellDevices: (() -> List<ShellDeviceConfig>)? = null,
    private val previewTargets: List<ShellTarget>? = null,
) {
    override fun toString() = "ShellGrant(enabled=$shellEnabled, targets=${shellDevices.size})"

    fun forPreview() = copy(
        shellDevices = emptyList(),
        currentShellDevices = null,
        previewTargets = targets,
    )

    internal val targets: List<ShellTarget>
        get() = previewTargets ?: enabledShellDevices.map { ShellTarget(it.name, it.type) }

    val enabledShellDevices: List<ShellDeviceConfig>
        get() {
            val current = currentShellDevices?.invoke()
            return shellDevices.filter { device ->
                device.enabled && (current == null || current.singleOrNull { it.id == device.id } == device)
            }
        }
}

class ShellToolAccess(
    private val grant: ShellGrant,
    val conversationId: String? = null,
    val toolTimeoutMs: Long = GenerationDefaults.TOOL_EXECUTION_TIMEOUT_MS,
) {
    val shellEnabled get() = grant.shellEnabled
    val sandboxEnabled get() = grant.sandboxEnabled
    val enabledShellDevices get() = grant.enabledShellDevices
    val targets get() = grant.targets
}

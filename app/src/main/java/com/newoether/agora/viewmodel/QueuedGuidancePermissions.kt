package com.newoether.agora.viewmodel

import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.tool.SessionToolGroup

/** Keep the selected request configuration while honoring every input's admitted tool access. */
internal fun narrowQueuedGuidancePermissions(
    batch: List<QueuedSend>,
    chosen: GenerationAdmissionSnapshot,
): GenerationAdmissionSnapshot {
    val automaticSource = batch.any { it.source?.kind in setOf(
        com.newoether.agora.model.MessageSource.Kind.TASK, com.newoether.agora.model.MessageSource.Kind.LOOP,
    ) }
    val snapshots = batch.mapNotNull { it.generationSnapshot } + chosen
    val restrictions = snapshots.map { it.context }
    val tools = chosen.context.narrowPermissions(restrictions, automaticSource)
    val compact = chosen.automaticCompact
    val compactTools = compact.generationContext.narrowPermissions(restrictions, automaticSource)
    val allowTranscription = snapshots.all { it.transcription.imageTranscriptionEnabled }
    fun ImageTranscription.restricted() =
        if (allowTranscription || !imageTranscriptionEnabled) this else copy(imageTranscriptionEnabled = false)
    val transcription = chosen.transcription.restricted()
    val compactTranscription = compact.transcription.restricted()
    if (tools == chosen.context && compactTools == compact.generationContext &&
        transcription === chosen.transcription && compactTranscription === compact.transcription
    ) return chosen
    return chosen.copy(
        context = tools,
        transcription = transcription,
        automaticCompact = compact.copy(generationContext = compactTools, transcription = compactTranscription),
    )
}

private fun ToolAdmission.narrowPermissions(restrictions: List<ToolAdmission>, automaticSource: Boolean): ToolAdmission {
    fun allowed(permission: (ToolAdmission) -> Boolean): Boolean = permission(this) && restrictions.all(permission)

    // Configuration comes from the chosen row. Permissions can only narrow across the batch.
    // Keep chosen order and never import an earlier row's recommendation or retired identifiers.
    val candidates = subagents.subagentModelIds?.filter { model ->
        restrictions.all { model in it.subagents.subagentModelIds.orEmpty() }
    }
    val deniedGroups = restrictions.flatMap { SessionToolGroup.fromIds(it.disabledToolGroups) }
    return copy(
        disabledToolGroups = disabledToolGroups + deniedGroups.map { it.id },
        phone = phone.copy(
            phoneEnabled = allowed { it.phone.phoneEnabled && it.phone.phoneMode == phone.phoneMode },
            phoneReady = allowed { it.phone.phoneReady },
            phoneAllowAutomation = allowed { it.phone.phoneAllowAutomation },
            automationCaller = phone.automationCaller || automaticSource || restrictions.any { it.phone.automationCaller },
        ),
        subagents = subagents.copy(
            subagentToolsEnabled = allowed { it.subagents.subagentToolsEnabled },
            subagentDeleteEnabled = allowed { it.subagents.subagentDeleteEnabled },
            subagentModelIds = candidates,
            subagentRecommendedModel = subagents.subagentRecommendedModel?.takeIf { it in candidates.orEmpty() },
        ),
        plans = plans.copy(
            todoEnabled = allowed { it.plans.todoEnabled },
            goalEnabled = allowed { it.plans.goalEnabled },
            planAfterCompact = allowed { it.plans.planAfterCompact },
        ),
        memory = memory.copy(
            accessSavedMemories = allowed { it.memory.accessSavedMemories },
            accessActiveMemory = allowed { it.memory.accessActiveMemory },
        ),
        skills = skills.copy(
            skillReadAccess = allowed { it.skills.skillReadAccess },
            skillModifyAccess = allowed { it.skills.skillModifyAccess },
        ),
        history = history.copy(accessPastConversations = allowed { it.history.accessPastConversations }),
        web = web.copy(webSearchEnabled = allowed { it.web.webSearchEnabled }),
        imageEnabled = allowed { it.imageEnabled },
        ask = ask.copy(askUserEnabled = allowed { it.ask.askUserEnabled }),
        automationToolsEnabled = allowed { it.automationToolsEnabled },
        mcpToolsEnabled = allowed { it.mcpToolsEnabled },
        shell = shell.copy(
            shellEnabled = allowed { it.shell.shellEnabled },
            sandboxEnabled = allowed { it.shell.sandboxEnabled },
            sandboxSharedStorageEnabled = allowed { it.shell.sandboxSharedStorageEnabled },
            // Never borrow another input's connection or credentials.
            shellDevices = shell.enabledShellDevices.filter { selected ->
                restrictions.all { ctx -> ctx.shell.enabledShellDevices.any { selected.sameServer(it) } }
            },
        ),
    )
}

private fun ShellDeviceConfig.sameServer(other: ShellDeviceConfig): Boolean =
    id == other.id && type == other.type && when (type) {
        "ssh" -> sshHost == other.sshHost && sshPort == other.sshPort && sshUser == other.sshUser &&
            sshHostKey == other.sshHostKey
        else -> serverUrl == other.serverUrl && conchPublicKey == other.conchPublicKey
    }

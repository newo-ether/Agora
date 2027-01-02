package com.newoether.agora.viewmodel

import com.newoether.agora.data.ShellDeviceConfig
import com.newoether.agora.tool.AutomationScope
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
    val restrictions = snapshots.map { it.context } + if (batch.any { it.generationSnapshot == null }) {
        listOf(chosen.context.copy(actions = chosen.context.actions.copy(remoteRevision = null)))
    } else emptyList()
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
    val candidates = actions.subagents.subagentModelIds?.filter { model ->
        restrictions.all { model in it.actions.subagents.subagentModelIds.orEmpty() }
    }
    val deniedGroups = restrictions.flatMap { SessionToolGroup.fromIds(it.disabledToolGroups) }
    return copy(
        disabledToolGroups = disabledToolGroups + deniedGroups.map { it.id },
        actions = actions.copy(
            phone = actions.phone.copy(
                phoneEnabled = allowed { it.actions.phone.phoneEnabled && it.actions.phone.phoneMode == actions.phone.phoneMode },
                phoneReady = allowed { it.actions.phone.phoneReady },
                phoneAllowAutomation = allowed { it.actions.phone.phoneAllowAutomation },
                automationCaller = actions.phone.automationCaller || automaticSource || restrictions.any { it.actions.phone.automationCaller },
            ),
            subagents = actions.subagents.copy(
                subagentToolsEnabled = allowed { it.actions.subagents.subagentToolsEnabled },
                subagentDeleteEnabled = allowed { it.actions.subagents.subagentDeleteEnabled },
                subagentModelIds = candidates,
                subagentRecommendedModel = actions.subagents.subagentRecommendedModel?.takeIf { it in candidates.orEmpty() },
            ),
            ask = actions.ask.copy(askUserEnabled = allowed { it.actions.ask.askUserEnabled }),
            // A queued replay never owns the direct scheduler claim.
            automationScope = if (!automaticSource && allowed { it.actions.automationScope == AutomationScope.FULL })
                AutomationScope.FULL else AutomationScope.NONE,
            mcpToolsEnabled = allowed { it.actions.mcpToolsEnabled },
            remoteRevision = actions.remoteRevision?.takeIf { revision ->
                !automaticSource && restrictions.all { it.actions.remoteRevision == revision }
            },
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

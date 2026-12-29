package com.newoether.agora.data.repository

import com.newoether.agora.data.DEFAULT_ASK_USER_TIMEOUT_MINUTES
import com.newoether.agora.data.ToolsPreferences
import com.newoether.agora.sandbox.SandboxMirror
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

internal class ToolsSettings(
    store: ToolsPreferences,
    publication: SettingsFlowPublication,
) {
    val accessPastConversations = publication.editable(
        store.accessPastConversations, true, store::saveAccessPastConversations,
    )
    val accessSavedMemories = publication.editable(store.accessSavedMemories, true, store::saveAccessSavedMemories)
    val accessActiveMemory = publication.editable(store.accessActiveMemory, true, store::saveAccessActiveMemory)
    val accessSkills = publication.editable(store.accessSkills, false, store::saveAccessSkills)
    val accessSkillsModify: StateFlow<Boolean> = publication.hot(store.accessSkillsModify, false)
    val shellEnabled = publication.editable(store.shellEnabled, false, store::saveShellEnabled)
    val shellConfirmEnabled = publication.editable(store.shellConfirmEnabled, true, store::saveShellConfirmEnabled)
    val askUserEnabled = publication.editable(store.askUserEnabled, true, store::saveAskUserEnabled)
    val askUserTimeoutMinutes = publication.editable(
        store.askUserTimeoutMinutes, DEFAULT_ASK_USER_TIMEOUT_MINUTES, store::saveAskUserTimeoutMinutes,
    )
    val todoEnabled = publication.editable(store.todoEnabled, true, store::saveTodoEnabled)
    val sharedStorage = publication.editable(store.sharedStorage, false, store::saveSharedStorage)
    val mirror = publication.editable(store.sandboxMirror.map { SandboxMirror.fromId(it) }, SandboxMirror.DEFAULT) {
        store.saveSandboxMirror(it.id)
    }
    val sandboxEnabled = publication.editable(store.sandboxEnabled, false, store::saveSandboxEnabled)
}

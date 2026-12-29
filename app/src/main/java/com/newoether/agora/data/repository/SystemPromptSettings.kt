package com.newoether.agora.data.repository

import com.newoether.agora.data.PredefinedVariables
import com.newoether.agora.data.PromptCatalog
import com.newoether.agora.data.PromptTemplateItem
import com.newoether.agora.data.SettingsSystemPromptStore
import com.newoether.agora.data.SystemPromptEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope

internal enum class PromptSave { SAVED, STALE, FAILED }

internal class SystemPromptSettings(
    private val store: SettingsSystemPromptStore,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    val catalog = publication.hot(store.catalog, PromptCatalog())
    private val writes = SettingWrites(scope)

    suspend fun count() = store.snapshot().size

    fun select(entry: SystemPromptEntry) = submit { store.select(entry) }
    fun delete(entry: SystemPromptEntry) = submit { store.editEntry(entry, null) }

    fun save(
        original: SystemPromptEntry,
        creating: Boolean,
        title: String,
        systemItems: List<PromptTemplateItem>,
        userItems: List<PromptTemplateItem>,
        assistantItems: List<PromptTemplateItem>,
    ) = submit {
        val next = original.copy(
            title = title,
            content = "",
            systemItems = systemItems.toList(),
            userItems = PredefinedVariables.normalizeMessageTemplate(userItems),
            assistantItems = PredefinedVariables.normalizeMessageTemplate(assistantItems),
            userPrependItems = emptyList(),
            userPostpendItems = emptyList(),
        )
        store.editEntry(if (creating) null else original, next)
    }

    // Success is the durable edit itself. A conflated collector need never see a promptly removed row.
    private fun submit(write: suspend () -> Boolean) = writes.submit {
        try {
            if (write()) PromptSave.SAVED else PromptSave.STALE
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            PromptSave.FAILED
        }
    }
}

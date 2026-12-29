package com.newoether.agora.data

import java.util.UUID

internal data class PromptImportResult(
    val importedCount: Int = 0,
    val idMap: Map<String, String> = emptyMap(),
    val availableIds: Set<String> = emptySet(),
) {
    fun resolve(id: String?): String? =
        id?.let { original -> idMap[original] ?: original.takeIf(availableIds::contains) }
}

/** The prompt list to save and the id resolution it implies; nothing is written here. */
internal class PromptPlan(
    val base: PromptImportBase,
    val prompts: List<SystemPromptEntry>,
    val result: PromptImportResult,
)
internal fun planSystemPrompts(
    base: PromptImportBase,
    imported: List<SystemPromptEntry>,
    replace: Boolean,
): PromptPlan {
    require(imported.none { it.id.isBlank() } && imported.distinctBy { it.id }.size == imported.size) {
        "Invalid system prompt identities"
    }
    if (replace) {
        return PromptPlan(
            base = base,
            prompts = imported,
            result = PromptImportResult(
                importedCount = imported.size,
                idMap = imported.associate { it.id to it.id },
                availableIds = imported.mapTo(mutableSetOf()) { it.id },
            ),
        )
    }

    val merged = base.entries().toMutableList()
    val byId = merged.associateByTo(mutableMapOf()) { it.id }
    require(byId.size == merged.size) { "Ambiguous local system prompt identities" }
    val usedTitles = merged.mapTo(mutableSetOf()) { it.title }
    val idMap = mutableMapOf<String, String>()
    for (prompt in imported) {
        val sameId = byId[prompt.id]
        if (sameId == prompt) {
            idMap[prompt.id] = sameId.id
            continue
        }

        val targetId = if (sameId == null) prompt.id else UUID.randomUUID().toString()
        var targetTitle = prompt.title
        if (targetTitle in usedTitles) {
            val titleBase = "${prompt.title} (imported)"
            targetTitle = titleBase
            var suffix = 2
            while (targetTitle in usedTitles) {
                targetTitle = "$titleBase $suffix"
                suffix++
            }
        }
        val restored = prompt.copy(id = targetId, title = targetTitle)
        merged += restored
        byId[targetId] = restored
        usedTitles += targetTitle
        idMap[prompt.id] = targetId
    }
    return PromptPlan(
        base = base,
        prompts = merged,
        result = PromptImportResult(
            importedCount = imported.size,
            idMap = idMap,
            availableIds = merged.mapTo(mutableSetOf()) { it.id },
        ),
    )
}

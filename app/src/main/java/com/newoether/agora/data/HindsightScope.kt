package com.newoether.agora.data

/**
 * Pure scoping rules for the Hindsight memory backend, mirroring the omp backend.
 *
 * Invalid stored values fall back to the documented defaults instead of failing a request.
 */
internal object HindsightScope {
    const val PER_PROJECT_TAGGED = "per-project-tagged"
    const val PER_PROJECT = "per-project"
    const val GLOBAL = "global"
    const val DEFAULT_PROJECT_NAME = "agora"
    const val DEFAULT_RECALL_BUDGET = "mid"
    const val RETAIN_MODE_FULL_SESSION = "full-session"
    const val RETAIN_MODE_LAST_TURN = "last-turn"
    const val SCOPE_PROJECT = "project"
    const val SCOPE_GLOBAL = "global"

    val SCOPINGS = listOf(PER_PROJECT_TAGGED, PER_PROJECT, GLOBAL)
    val BUDGETS = listOf("low", "mid", "high")
    val RETAIN_MODES = listOf(RETAIN_MODE_FULL_SESSION, RETAIN_MODE_LAST_TURN)

    fun scoping(value: String): String = value.trim().lowercase().takeIf { it in SCOPINGS }
        ?: PER_PROJECT_TAGGED

    fun recallBudget(value: String): String = value.trim().lowercase().takeIf { it in BUDGETS }
        ?: DEFAULT_RECALL_BUDGET

    fun retainMode(value: String): String = value.trim().lowercase().takeIf { it in RETAIN_MODES }
        ?: RETAIN_MODE_FULL_SESSION

    /** One lowercase project identity, the way omp folds a checkout path. */
    fun projectName(value: String): String {
        val slug = value.trim().lowercase().replace(Regex("\\s+"), "-")
            .filter { it.isLetterOrDigit() || it == '-' || it == '_' }
        return slug.takeIf { it.isNotEmpty() } ?: DEFAULT_PROJECT_NAME
    }

    /** An explicit bank id always wins; otherwise the scoping mode derives the bank. */
    fun effectiveBankId(settings: HindsightMemorySettings): String {
        val explicit = settings.config.bankId.trim()
        if (explicit.isNotEmpty()) return explicit
        val project = projectName(settings.projectName)
        return if (scoping(settings.scoping) == PER_PROJECT) "$DEFAULT_PROJECT_NAME-$project" else DEFAULT_PROJECT_NAME
    }

    /** The project tag written and matched in the shared bank; null outside per-project-tagged. */
    fun projectTag(settings: HindsightMemorySettings): String? =
        if (scoping(settings.scoping) == PER_PROJECT_TAGGED) "project:${projectName(settings.projectName)}" else null

    /** `scope: "global"` is a per-project-tagged or global write, and only when the switch is on. */
    fun globalWriteAllowed(settings: HindsightMemorySettings): Boolean =
        settings.globalScopeEnabled && scoping(settings.scoping) != PER_PROJECT

    fun parseTags(value: String): List<String> = value.split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    /** Tags for one retain: project tag plus explicit tags; a global write carries no project tag. */
    fun retainTags(
        settings: HindsightMemorySettings,
        explicit: List<String> = emptyList(),
        global: Boolean = false,
    ): List<String> = buildList {
        if (!global) projectTag(settings)?.let(::add)
        explicit.forEach { tag -> if (tag.isNotBlank() && tag !in this) add(tag) }
    }

    /** Recall sees project-tagged and untagged global memories, exactly like omp. */
    fun recallTags(settings: HindsightMemorySettings): List<String> = projectTag(settings)?.let(::listOf).orEmpty()

    fun recallTagsMatch(settings: HindsightMemorySettings): String? =
        if (recallTags(settings).isEmpty()) null else "any"

    /** Per-project mental models refresh with strict project-tag matching, so they never see global facts. */
    fun mentalModelTags(settings: HindsightMemorySettings): Pair<List<String>, String>? =
        projectTag(settings)?.let { listOf(it) to "all_strict" }
}

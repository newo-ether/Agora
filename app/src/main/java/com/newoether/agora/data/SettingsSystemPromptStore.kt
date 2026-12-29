package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

/** Entries and their default are published together, including after deletion. */
internal data class PromptCatalog(val entries: List<SystemPromptEntry> = emptyList(), val activeId: String? = null)

internal class PromptImportBase(internal val encoded: String?, private val json: Json) {
    fun entries(): List<SystemPromptEntry> = json.decodeFromString(encoded ?: "[]")
}

internal class SettingsSystemPromptStore(
    private val dataStore: DataStore<Preferences>,
    private val json: Json,
) {
    val catalog = dataStore.data.map { prefs ->
        val entries = try { read(prefs) } catch (_: IllegalArgumentException) { emptyList() }
        PromptCatalog(entries, prefs[ACTIVE_SYSTEM_PROMPT_ID])
    }
    val systemPrompts = catalog.map { it.entries }
    val activeSystemPromptId = dataStore.data.map { it[ACTIVE_SYSTEM_PROMPT_ID] }

    private fun read(prefs: Preferences): List<SystemPromptEntry> =
        json.decodeFromString(prefs[SYSTEM_PROMPTS_JSON] ?: "[]")

    internal suspend fun snapshot() = read(dataStore.data.first())

    internal suspend fun publish(transform: (List<SystemPromptEntry>) -> List<SystemPromptEntry>) {
        dataStore.edit { prefs -> prefs[SYSTEM_PROMPTS_JSON] = json.encodeToString(transform(read(prefs))) }
    }

    suspend fun stageImport() = PromptImportBase(dataStore.data.first()[SYSTEM_PROMPTS_JSON], json)

    /** A staged graph already contains remapped IDs. Do not silently rebase after a concurrent edit. */
    suspend fun commitImport(base: PromptImportBase, prompts: List<SystemPromptEntry>) {
        require(prompts.none { it.id.isBlank() } && prompts.distinctBy { it.id }.size == prompts.size) {
            "Invalid system prompt identities"
        }
        dataStore.edit {
            check(it[SYSTEM_PROMPTS_JSON] == base.encoded) { "System prompts changed during import" }
            it[SYSTEM_PROMPTS_JSON] = json.encodeToString(prompts)
        }
    }

    suspend fun editEntry(expected: SystemPromptEntry?, next: SystemPromptEntry?): Boolean {
        val id = requireNotNull(expected ?: next).id
        require(next == null || next.id == id)
        var applied = false
        update { current ->
            if (expected == null) {
                if (current.any { it.id == id }) return@update current
            } else if (current.singleOrNull { it.id == id } != expected) return@update current
            applied = true
            when {
                next == null -> current.filterNot { it.id == id }
                expected == null -> current + next
                else -> current.map { if (it.id == id) next else it }
            }
        }
        return applied
    }

    suspend fun select(entry: SystemPromptEntry): Boolean {
        var applied = false
        dataStore.edit { prefs ->
            if (read(prefs).singleOrNull { it.id == entry.id } == entry) {
                prefs[ACTIVE_SYSTEM_PROMPT_ID] = entry.id
                applied = true
            }
        }
        return applied
    }

    suspend fun update(transform: (List<SystemPromptEntry>) -> List<SystemPromptEntry>) {
        dataStore.edit { prefs ->
            // Transform durable state, not a consumer's asynchronously published snapshot.
            val current = read(prefs)
            val next = transform(current).map { entry ->
                // An explicit edit accepts this revision even when its text matches an old default.
                if (current.find { it.id == entry.id } != entry &&
                    entry.builtInMigrationVersion < DefaultSystemPrompt.BUILT_IN_MIGRATION_VERSION
                ) entry.copy(builtInMigrationVersion = DefaultSystemPrompt.BUILT_IN_MIGRATION_VERSION)
                else entry
            }
            if (next == current) return@edit
            prefs[SYSTEM_PROMPTS_JSON] = json.encodeToString(next)
            val active = prefs[ACTIVE_SYSTEM_PROMPT_ID]
            val replacement = when {
                active == null -> next.firstOrNull { entry -> current.none { it.id == entry.id } }?.id
                current.any { it.id == active } && next.none { it.id == active } -> next.firstOrNull()?.id
                else -> active
            }
            if (replacement == null) prefs.remove(ACTIVE_SYSTEM_PROMPT_ID)
            else prefs[ACTIVE_SYSTEM_PROMPT_ID] = replacement
        }
    }

    suspend fun setActive(id: String?) {
        dataStore.edit {
            if (id == null) it.remove(ACTIVE_SYSTEM_PROMPT_ID) else it[ACTIVE_SYSTEM_PROMPT_ID] = id
        }
    }

    suspend fun initialize(locale: Locale, now: Long) {
        dataStore.edit { prefs ->
            val firstLaunchMissing = prefs[FIRST_LAUNCH_TIME] == null
            val looksLikeFreshInstall = firstLaunchMissing && prefs[ONBOARDING_COMPLETED] != true
            if (looksLikeFreshInstall) SettingsAttachmentStore.initializeFresh(prefs)
            if (firstLaunchMissing) prefs[FIRST_LAUNCH_TIME] = now
            val current = try { read(prefs) } catch (_: IllegalArgumentException) { return@edit }
            val migrated = migrateSystemPromptsOnStartup(current, locale)
            if (migrated != current) prefs[SYSTEM_PROMPTS_JSON] = json.encodeToString(migrated)
            if (looksLikeFreshInstall && migrated.isEmpty()) {
                val default = DefaultSystemPrompt.create(locale)
                prefs[SYSTEM_PROMPTS_JSON] = json.encodeToString(listOf(default))
                if (prefs[ACTIVE_SYSTEM_PROMPT_ID] == null) prefs[ACTIVE_SYSTEM_PROMPT_ID] = default.id
            }
        }
    }
}

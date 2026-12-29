package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

internal enum class LocalModelResult { SAVED, DUPLICATE, STALE, FAILED }

/**
 * The local record, model list, aliases and selection are one edit. Only an accepted edit
 * can retire old files, after durable storage succeeds. A cold or conflated UI snapshot
 * must never be written back over the actual catalog.
 */
internal class LocalModelCatalog(
    private val data: DataStore<Preferences>,
    private val json: Json,
    private val filesDir: () -> File,
) {
    private val edits = Mutex()
    private val generatedName = Regex(
        """(?:chat_model|mmproj)_(?:v1_[a-f0-9]{64}_)?[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.gguf""",
    )

    private fun Preferences.localModels(): List<LocalChatModelConfig> =
        json.decodeFromString(this[LOCAL_CHAT_MODELS_JSON] ?: "[]")

    val models = data.data.map { prefs ->
        try { prefs.localModels() } catch (_: IllegalArgumentException) { emptyList() }
    }

    private val LocalChatModelConfig.ref get() = Constants.PROVIDER_LOCAL + ":" + modelId

    /** Repair legacy derived data at startup. Never infer deletion from an absent record. */
    suspend fun reconcile() {
        data.edit { prefs ->
            try {
                val models = prefs.localModels()
                prefs.publish(models, removed = null)
            } catch (_: IllegalArgumentException) {
                // A damaged entry must not turn into a durable empty catalog.
            }
        }
    }

    suspend fun add(model: LocalChatModelConfig, recommended: Boolean = false) = edit(null, model, recommended)

    suspend fun update(expected: LocalChatModelConfig, replacement: LocalChatModelConfig): LocalModelResult {
        require(expected.id == replacement.id)
        return edit(expected, replacement, false)
    }

    suspend fun remove(expected: LocalChatModelConfig) = withContext(NonCancellable) {
        // A confirmed removal owns its short commit and retirement even if the page leaves.
        edit(expected, null, false)
    }

    suspend fun markToolIncapable(model: LocalChatModelConfig) {
        data.edit { prefs ->
            if (model in prefs.localModels()) {
                prefs[LOCAL_TOOL_INCAPABLE_MODELS] = prefs[LOCAL_TOOL_INCAPABLE_MODELS].orEmpty() + model.modelId
            }
        }
    }

    private suspend fun edit(
        expected: LocalChatModelConfig?,
        proposed: LocalChatModelConfig?,
        recommended: Boolean,
    ): LocalModelResult = edits.withLock {
        var result = LocalModelResult.STALE
        val committed = try {
            data.edit transaction@{ prefs ->
                val models = prefs.localModels()
                val id = expected?.id ?: requireNotNull(proposed).id
                val matching = models.filter { it.id == id }
                if (matching != listOfNotNull(expected)) return@transaction
                val used = models.filterNot { it.id == id }.mapTo(hashSetOf()) { it.modelId }
                val next = when {
                    proposed == null -> null
                    proposed.modelId !in used -> proposed
                    recommended -> {
                        val candidate = generateSequence(2) { it + 1 }.map { proposed.modelId + "-" + it }
                            .first { it !in used }
                        proposed.copy(modelId = candidate)
                    }
                    else -> {
                        result = LocalModelResult.DUPLICATE
                        return@transaction
                    }
                }
                val updated = when {
                    next == null -> models.filterNot { it.id == id }
                    expected == null -> models + next
                    else -> models.map { if (it.id == id) next else it }
                }
                prefs[LOCAL_CHAT_MODELS_JSON] = json.encodeToString(updated)
                prefs.publish(updated, removed = expected?.ref, aliasesToSet = listOfNotNull(next))
                if (expected?.ref != next?.ref) prefs.changeIdentity(expected, next)
                result = LocalModelResult.SAVED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return@withLock LocalModelResult.FAILED
        } catch (_: IllegalArgumentException) {
            return@withLock LocalModelResult.FAILED
        }
        if (result == LocalModelResult.SAVED && expected != null) {
            // Refusing cleanup is safe. A cleanup error must never signal that the *save* failed.
            withContext(Dispatchers.IO) { retireUnusedFiles(expected, committed) }
        }
        result
    }

    private fun MutablePreferences.publish(
        models: List<LocalChatModelConfig>,
        removed: String?,
        aliasesToSet: List<LocalChatModelConfig> = models,
    ) {
        val catalog = json.decodeFromString<MutableMap<String, List<String>>>(this[AVAILABLE_MODELS_JSON] ?: "{}")
        val aliases = json.decodeFromString<MutableMap<String, String>>(this[MODEL_ALIASES_JSON] ?: "{}")
        val ids = models.map { it.ref }
        if (catalog[Constants.PROVIDER_LOCAL] != ids) {
            catalog[Constants.PROVIDER_LOCAL] = ids
            this[AVAILABLE_MODELS_JSON] = json.encodeToString(catalog)
        }
        if (removed != null) aliases.remove(removed)
        for (model in aliasesToSet) aliases[model.ref] = model.alias.trim()
        if (removed != null || aliasesToSet.isNotEmpty()) this[MODEL_ALIASES_JSON] = json.encodeToString(aliases)
    }

    private fun MutablePreferences.changeIdentity(old: LocalChatModelConfig?, next: LocalChatModelConfig?) {
        var enabled = this[ENABLED_MODELS].orEmpty()
        if (old != null) {
            val visibility = json.decodeFromString<MutableMap<String, Boolean>>(this[MODEL_PROVIDER_NAMES_JSON] ?: "{}")
            val show = visibility.remove(old.ref) ?: providerNameShownByDefault(old.ref)
            if (next != null) visibility[next.ref] = show
            this[MODEL_PROVIDER_NAMES_JSON] = json.encodeToString(visibility)
            this[LOCAL_TOOL_INCAPABLE_MODELS]?.let {
                this[LOCAL_TOOL_INCAPABLE_MODELS] = it.replaceModelReference(old.modelId, next?.modelId)
            }
            enabled = enabled - old.ref
            editModelContext(old.ref, next?.ref, null)
            replaceModelDependents(old.ref, next?.ref)
            if (this[SELECTED_MODEL] == old.ref && next != null) this[SELECTED_MODEL] = next.ref
        }
        if (next != null) enabled = enabled + next.ref
        replaceEnabledModels(enabled, selectFallback = true)
    }

    private fun retireUnusedFiles(old: LocalChatModelConfig, committed: Preferences) {
        try {
            val candidates = listOf(old.localFilePath, old.mmprojPath).filter(String::isNotBlank)
            if (candidates.isEmpty()) return
            val embeddings = json.decodeFromString<List<EmbeddingModelConfig>>(committed[EMBEDDING_MODELS_JSON] ?: "[]")
            val live = (committed.localModels().flatMap { listOf(it.localFilePath, it.mmprojPath) } +
                embeddings.map { it.localFilePath }).filter(String::isNotBlank).mapTo(hashSetOf()) { File(it).canonicalFile }
            val root = filesDir().canonicalFile
            for (path in candidates) {
                val file = File(path)
                if (!generatedName.matches(file.name) || file.parentFile?.canonicalFile != root) continue
                if (file.canonicalFile == File(root, file.name) && file.canonicalFile !in live && file.isFile) file.delete()
            }
        } catch (_: IllegalArgumentException) {
            // Unreadable embedding ownership. Keep the files.
        } catch (_: IOException) {
            // Unable to confirm the canonical app path.
        } catch (_: SecurityException) {
            // Storage access changed after the durable edit.
        }
    }
}

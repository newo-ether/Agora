package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Interactive edits always identify a single original. Only backup import may replace remote models. */
internal interface EmbeddingModelEdits {
    suspend fun current(): EmbeddingCatalog
    suspend fun add(model: EmbeddingModelConfig): EmbeddingChange?
    suspend fun remove(expected: EmbeddingModelConfig): EmbeddingChange?
    suspend fun select(expected: EmbeddingModelConfig): EmbeddingChange?
    suspend fun update(
        expected: EmbeddingModelConfig,
        name: String,
        batchSize: Int?,
        remoteApiKey: String?,
    ): EmbeddingChange?
}

internal class EmbeddingChange(
    val before: EmbeddingCatalog,
    val after: EmbeddingCatalog,
    retirement: (suspend () -> Unit)? = null,
) {
    private val pending = AtomicReference(retirement)

    suspend fun retireRemovedFile() {
        pending.getAndSet(null)?.invoke()
    }
}

internal class EmbeddingModelStore(
    private val data: DataStore<Preferences>,
    private val json: Json,
    private val filesDir: () -> File,
) : EmbeddingModelEdits {
    private fun Preferences.decode(): EmbeddingCatalog =
        EmbeddingCatalog(json.decodeFromString(this[EMBEDDING_MODELS_JSON] ?: "[]"), this[ACTIVE_EMBEDDING_MODEL_ID].orEmpty())

    val catalog = data.data.map { preferences ->
        try { preferences.decode() } catch (_: IllegalArgumentException) { EmbeddingCatalog() }
    }

    override suspend fun current() = catalog.first()

    override suspend fun add(model: EmbeddingModelConfig) = commit { before ->
        if (model.id.isBlank() || before.models.any { it.id == model.id }) return@commit null
        val activate = before.models.isEmpty() && recommendedEmbedding(model.localFilePath) == null
        EmbeddingCatalog(before.models + model, if (activate) model.id else before.activeId)
    }

    override suspend fun remove(expected: EmbeddingModelConfig): EmbeddingChange? {
        val change = commit { before ->
            if (!before.matches(expected)) return@commit null
            val remaining = before.models - expected
            val active = if (before.activeId == expected.id) remaining.firstOrNull()?.id.orEmpty() else before.activeId
            EmbeddingCatalog(remaining, active)
        } ?: return null
        val path = expected.localFilePath
        if (expected.type != EmbeddingModelType.LOCAL || path.isBlank()) return change
        return EmbeddingChange(change.before, change.after) { retireRemovedFile(path) }
    }

    override suspend fun select(expected: EmbeddingModelConfig) = commit { before ->
        if (!before.matches(expected)) return@commit null
        before.copy(activeId = expected.id)
    }

    override suspend fun update(
        expected: EmbeddingModelConfig,
        name: String,
        batchSize: Int?,
        remoteApiKey: String?,
    ) = commit { before ->
        if (!before.matches(expected)) return@commit null
        val updated = expected.copy(
            name = name,
            batchSize = batchSize ?: expected.batchSize,
            remoteApiKey = remoteApiKey ?: expected.remoteApiKey,
        )
        before.copy(models = before.models.map { if (it == expected) updated else it })
    }

    private fun EmbeddingCatalog.matches(expected: EmbeddingModelConfig) =
        models.singleOrNull { it.id == expected.id } == expected

    suspend fun restore(request: EmbeddingImport, warnings: MutableList<String>): EmbeddingChange? =
        commit(request) { request.applyTo(it, warnings) }

    private suspend fun commit(
        request: EmbeddingImport? = null,
        transform: (EmbeddingCatalog) -> EmbeddingCatalog?,
    ): EmbeddingChange? {
        var result: EmbeddingChange? = null
        data.edit { prefs ->
            // A failed decode must never convert a damaged catalog into a durable empty list.
            val before = try { prefs.decode() } catch (_: IllegalArgumentException) {
                error("Cannot read the embedding model catalog")
            }
            val after = transform(before) ?: return@edit
            request?.modelMethod?.let { prefs[MODEL_SEARCH_METHOD] = settledSearchMethod(it, after.models.isNotEmpty()) }
            request?.manualMethod?.let { prefs[MANUAL_SEARCH_METHOD] = settledSearchMethod(it, after.models.isNotEmpty()) }
            if (before == after) return@edit
            if (before.models != after.models) {
                prefs[EMBEDDING_MODELS_JSON] = prefs.encode(before.models, after.models)
                if (after.models.isEmpty()) prefs.settleSearchMethods()
            }
            if (before.activeId != after.activeId) prefs[ACTIVE_EMBEDDING_MODEL_ID] = after.activeId
            result = EmbeddingChange(before, after)
        }
        return result
    }

    /** Preserve local extension fields on the same binding. Never copy archive extensions into storage. */
    private fun Preferences.encode(before: List<EmbeddingModelConfig>, after: List<EmbeddingModelConfig>): String {
        val original = json.parseToJsonElement(this[EMBEDDING_MODELS_JSON] ?: "[]").jsonArray
        val byId = before.indices.groupBy { before[it].id }
        return JsonArray(after.map { model ->
            val matches = byId[model.id].orEmpty()
            val index = matches.singleOrNull() ?: matches.singleOrNull { before[it] == model }
            val record = json.encodeToJsonElement(model).jsonObject
            if (index == null || embeddingModelSemanticsChanged(before[index], model)) return@map record
            val old = original[index].jsonObject
            if (model == before[index]) return@map old
            val previous = json.encodeToJsonElement(before[index]).jsonObject
            JsonObject((old - previous.keys) + record)
        }).toString()
    }

    suspend fun saveModelSearchMethod(method: String) = saveMethod(MODEL_SEARCH_METHOD, method)

    suspend fun saveManualSearchMethod(method: String) = saveMethod(MANUAL_SEARCH_METHOD, method)

    private suspend fun saveMethod(key: Preferences.Key<String>, method: String) {
        data.edit { prefs ->
            val current = try { prefs.decode() } catch (_: IllegalArgumentException) { return@edit }
            prefs[key] = settledSearchMethod(method, current.models.isNotEmpty())
        }
    }

    suspend fun settleIfEmpty() {
        data.edit { prefs ->
            val current = try { prefs.decode() } catch (_: IllegalArgumentException) { return@edit }
            if (current.models.isEmpty()) prefs.settleSearchMethods()
        }
    }

    private fun MutablePreferences.settleSearchMethods() {
        for (key in listOf(MODEL_SEARCH_METHOD, MANUAL_SEARCH_METHOD)) {
            this[key]?.let { this[key] = settledSearchMethod(it, semanticAvailable = false) }
        }
    }

    /** Only a successful removal may release a generated, unshared GGUF after worker shutdown. */
    private suspend fun retireRemovedFile(path: String) {
        try {
            val file = File(path)
            val root = filesDir().canonicalFile
            if (!generatedName.matches(file.name) || file.parentFile?.canonicalFile != root) return
            if (file.canonicalFile != File(root, file.name) || !file.isFile) return
            val live = data.data.first()
            val chat = json.decodeFromString<List<LocalChatModelConfig>>(live[LOCAL_CHAT_MODELS_JSON] ?: "[]")
            val paths = live.decode().models.map { it.localFilePath } + chat.flatMap { listOf(it.localFilePath, it.mmprojPath) }
            if (paths.none { it.isNotBlank() && File(it).canonicalFile == file.canonicalFile }) file.delete()
        } catch (_: IllegalArgumentException) {
            // Unreadable ownership. Keep the file.
        } catch (_: IOException) {
            // Storage changed after the durable edit.
        } catch (_: SecurityException) {
            // Storage access changed after the durable edit.
        }
    }

    private companion object {
        val generatedName = Regex(
            """embedding_(?:v1_[a-f0-9]{64}_)?[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\.gguf""",
        )
    }
}

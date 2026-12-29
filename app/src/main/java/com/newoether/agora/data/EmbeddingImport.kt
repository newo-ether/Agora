package com.newoether.agora.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal class EmbeddingKeys(val values: Map<String, String>, val replace: Boolean)

/** Absence of Settings and absence of an active field have distinct restore semantics. */
internal class EmbeddingImport(
    settings: JsonObject?,
    replace: Boolean?,
    private val legacySecrets: Boolean,
    private val keys: EmbeddingKeys? = null,
) {
    private val archived = settings?.let(::archiveEmbeddingModels)
    private val replaceSettings = replace == true
    private val methods = settings?.takeIf { replace != null }
    val modelMethod = (methods?.get("modelSearchMethod") as? JsonPrimitive)?.contentOrNull
    val manualMethod = (methods?.get("manualSearchMethod") as? JsonPrimitive)?.contentOrNull
    private val hasActive = settings != null &&
        ("activeRemoteEmbeddingModelId" in settings || "activeEmbeddingModelId" in settings)
    private val requested = ((settings?.get("activeRemoteEmbeddingModelId") ?: settings?.get("activeEmbeddingModelId"))
        as? JsonPrimitive)?.contentOrNull
    private val structural = replace != null && (archived != null || replace || hasActive)

    val hasChanges get() = structural || modelMethod != null || manualMethod != null ||
        keys != null && (keys.replace || keys.values.isNotEmpty())

    fun applyTo(before: EmbeddingCatalog, warnings: MutableList<String>): EmbeddingCatalog {
        val merged = if (structural) restoreSettings(before, warnings) else before
        val secrets = keys ?: return merged
        val current = merged.models.uniqueRemoteModels()
        val recorded = archived?.uniqueRemoteModels()
        val accepted = secrets.values.filterKeys { id ->
            val model = current[id] ?: return@filterKeys false
            recorded == null || recorded[id]?.credentialEndpoint() == model.credentialEndpoint()
        }
        val ignored = secrets.values.size - accepted.size
        if (ignored > 0) {
            warnings += "ignored $ignored embedding credential record(s) without a matching model and endpoint"
        }
        return merged.copy(models = merged.models.map { model ->
            when {
                model.type != EmbeddingModelType.REMOTE -> model
                model.id in accepted -> model.copy(remoteApiKey = accepted.getValue(model.id))
                secrets.replace -> model.copy(remoteApiKey = "")
                else -> model
            }
        })
    }

    private fun restoreSettings(before: EmbeddingCatalog, warnings: MutableList<String>): EmbeddingCatalog {
        val local = before.models.filter { it.type == EmbeddingModelType.LOCAL }
        val localIds = local.mapTo(hashSetOf()) { it.id }
        val previous = before.models.uniqueRemoteModels()
        var conflicts = 0
        val imported = archived.orEmpty().uniqueRemoteModels().values.filter { it.id !in localIds }
        val skipped = archived.orEmpty().count { it.type == EmbeddingModelType.REMOTE } - imported.size
        if (skipped > 0) warnings += "ignored $skipped embedding model(s) with conflicting or invalid identities"
        val restored = imported.map { raw ->
            val model = checkNotNull(raw.asPortableRemoteConfig())
            val existing = previous[model.id]
            val key = when {
                legacySecrets && raw.remoteApiKey.isNotBlank() -> raw.remoteApiKey
                existing == null || existing.remoteApiKey.isBlank() -> ""
                existing.credentialEndpoint() == model.credentialEndpoint() -> existing.remoteApiKey
                else -> {
                    conflicts++
                    ""
                }
            }
            model.copy(remoteApiKey = key)
        }
        if (conflicts > 0) warnings += "ignored $conflicts embedding credential(s) after endpoint changes"
        val models = when {
            replaceSettings -> local + restored
            restored.isEmpty() -> before.models
            else -> {
                val additions = restored.associateByTo(linkedMapOf()) { it.id }
                before.models.map { additions.remove(it.id) ?: it } + additions.values
            }
        }
        val remote = models.uniqueRemoteModels()
        val active = requested?.takeIf { it in remote }
            ?: before.activeId.takeIf { it in localIds || (!replaceSettings && !hasActive && it in remote) }.orEmpty()
        return EmbeddingCatalog(models, active)
    }
}

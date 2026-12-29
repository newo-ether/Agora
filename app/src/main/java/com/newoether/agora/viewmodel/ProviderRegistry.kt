package com.newoether.agora.viewmodel

import com.newoether.agora.data.userCaFor
import com.newoether.agora.data.repository.renameConfiguredProviderModelReferences

import com.newoether.agora.api.DebugProvider
import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.ModelFetchEmptyResultException
import com.newoether.agora.api.ModelFetchTimeoutException
import com.newoether.agora.api.OAuthBackedProvider
import com.newoether.agora.api.anthropic.AnthropicProvider
import com.newoether.agora.api.gemini.GeminiProvider
import com.newoether.agora.api.local.LocalProvider
import com.newoether.agora.api.ollama.OllamaProvider
import com.newoether.agora.api.openai.CustomOpenAiProvider
import com.newoether.agora.api.openai.DeepSeekProvider
import com.newoether.agora.api.openai.GroqProvider
import com.newoether.agora.api.openai.OpenAiProvider
import com.newoether.agora.api.openai.OpenCodeGoProvider
import com.newoether.agora.api.openai.OpenRouterProvider
import com.newoether.agora.api.openai.QwenProvider
import com.newoether.agora.data.CustomEndpointProtocol
import com.newoether.agora.data.CustomEndpointResolution
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.CustomProviderIdentityPolicy
import com.newoether.agora.data.CustomProviderNamePolicy
import com.newoether.agora.data.ProviderEditorCommitResult
import com.newoether.agora.data.ProviderEditorDraft
import com.newoether.agora.data.canonicalCustomModelId
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.model.ModelId
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

internal fun createCustomProvider(
    config: CustomProviderConfig,
    baseUrl: String,
): LlmProvider? {
    if (!CustomProviderNamePolicy.isAllowed(config.name)) return null
    return when (config.protocol) {
        CustomEndpointProtocol.OPENAI -> CustomOpenAiProvider(config.name, baseUrl)
        CustomEndpointProtocol.GOOGLE -> GeminiProvider(config.name, baseUrl)
        CustomEndpointProtocol.ANTHROPIC -> AnthropicProvider(config.name, baseUrl)
        CustomEndpointProtocol.UNKNOWN -> null
    }
}

internal fun prefixFetchedModels(
    providerName: String,
    customConfig: CustomProviderConfig?,
    modelNames: List<String>,
): List<String> {
    val providerReference = customConfig?.providerId ?: providerName
    return modelNames.map { "$providerReference:${it.removePrefix("models/")}" }
}

internal fun customEndpointBaseUrlCandidates(
    protocol: CustomEndpointProtocol,
    baseUrl: String?,
): List<String?> {
    if (baseUrl.isNullOrBlank()) return listOf(baseUrl)
    val normalized = baseUrl.trim().trimEnd('/')
    val resolver = com.newoether.agora.api.BaseUrlResolver
    val unversioned = resolver.withoutTrailingVersion(normalized)
    return when (protocol) {
        CustomEndpointProtocol.OPENAI,
        CustomEndpointProtocol.ANTHROPIC -> buildList {
            add(normalized)
            if (!resolver.hasVersionSegment(normalized)) {
                add(0, resolver.withV1(normalized))
            } else if (unversioned != null) {
                add(resolver.withV1(unversioned))
                add(unversioned)
            }
        }.distinct()
        // GeminiProvider owns its v1beta completion so both model discovery and generation
        // use the same exact base URL semantics.
        CustomEndpointProtocol.GOOGLE -> buildList {
            add(normalized)
            // Compatibility with the former sync implementation, which may have persisted
            // its derived terminal `/v1` into the user-facing Base URL.
            if (unversioned != null) add(unversioned)
        }.distinct()
        CustomEndpointProtocol.UNKNOWN -> emptyList()
    }
}

internal fun CustomEndpointResolution.matches(
    protocol: CustomEndpointProtocol,
    configuredBaseUrl: String,
): Boolean =
    this.protocol == protocol &&
        this.configuredBaseUrl.trim().trimEnd('/') == configuredBaseUrl.trim().trimEnd('/') &&
        effectiveBaseUrl.isNotBlank()

/** Pure policy boundary used by both production code and JVM tests. Missing providers fail shut. */
internal fun providerConfigurationIsValid(
    providerName: String,
    activeKey: String,
    registered: Boolean,
    builtIn: Boolean,
    effectiveBaseUrl: String?,
    debugProviderEnabled: Boolean = false,
    /** Non-null for account sign-in providers, which need a stored login instead of a key. */
    accountSignedIn: Boolean? = null,
): Boolean = when {
    providerName == Constants.PROVIDER_UNKNOWN -> false
    !registered -> false
    accountSignedIn != null -> accountSignedIn
    providerName == DebugProvider.PROVIDER_NAME -> debugProviderEnabled
    providerName == Constants.PROVIDER_LOCAL -> true
    !builtIn || providerName == Constants.PROVIDER_OLLAMA -> !effectiveBaseUrl.isNullOrBlank()
    else -> activeKey.isNotBlank()
}

/**
 * Owns the set of LLM providers — built-in plus user-defined custom OpenAI-compatible
 * ones — and all logic for resolving a model/provider to a concrete [LlmProvider]
 * instance, its effective base URL, and its configured/credentialed status.
 *
 * Extracted from [ChatViewModel] so provider lifecycle (registration, rename, delete,
 * credential reconciliation) and model discovery live in one cohesive place. Each published
 * map is complete. A generation holding a previous map can finish on that same revision.
 */
class ProviderRegistry(
    private val settings: SettingsRepository,
    private val conversations: ConversationRepository,
    localProvider: LocalProvider,
    private val scope: CoroutineScope,
    appVersion: String = "?",
    accountProviders: Map<String, LlmProvider> = emptyMap(),
) {
    private val builtInProviders: Map<String, LlmProvider> = accountProviders + mapOf(
        Constants.PROVIDER_GOOGLE to GeminiProvider(),
        Constants.PROVIDER_OPENAI to OpenAiProvider(),
        Constants.PROVIDER_ANTHROPIC to AnthropicProvider(),
        Constants.PROVIDER_DEEPSEEK to DeepSeekProvider(),
        Constants.PROVIDER_QWEN to QwenProvider(),
        Constants.PROVIDER_GROQ to GroqProvider(),
        Constants.PROVIDER_OLLAMA to OllamaProvider(),
        Constants.PROVIDER_OPEN_ROUTER to OpenRouterProvider(),
        Constants.PROVIDER_OPENCODE_GO to OpenCodeGoProvider(appVersion),
        Constants.PROVIDER_LOCAL to localProvider
    )

    private val debugProvider = DebugProvider()

    private val registry = MutableStateFlow(builtInProviders)
    private val providers get() = registry.value
    private val runtimeEndpointResolutions = ConcurrentHashMap<String, CustomEndpointResolution>()
    private val initialCustomProviderSync = CompletableDeferred<Unit>()
    @Volatile
    private var syncStarted = false

    /** Latest complete provider map shared with normal provider synchronization and settings UI. */
    val all: Map<String, LlmProvider> get() = providers

    /** Immutable provider set captured for one generation admission. */
    fun generationSnapshot(): Map<String, LlmProvider> =
        if (isDebugProviderEnabled()) {
            providers + (DebugProvider.PROVIDER_NAME to debugProvider)
        } else {
            providers
        }

    private fun isDebugProviderEnabled(): Boolean =
        settings.application.developerOptionsEnabled.state.value && settings.application.debugModelEnabled.state.value

    fun isBuiltIn(name: String): Boolean =
        name == DebugProvider.PROVIDER_NAME || name in builtInProviders

    fun getInstance(name: String): LlmProvider = requireNotNull(getInstanceOrNull(name)) {
        "Provider is not registered: $name"
    }

    /** Null-tolerant lookup for UI reads: a settings page can recompose one frame after
     *  its provider was deleted, which must render gracefully, not crash. */
    fun getInstanceOrNull(name: String): LlmProvider? =
        if (name == DebugProvider.PROVIDER_NAME) {
            debugProvider.takeIf { isDebugProviderEnabled() }
        } else {
            providers[name]
        }

    fun getEffectiveBaseUrl(providerName: String): String? {
        if (providerName == DebugProvider.PROVIDER_NAME) return null
        val configuredBaseUrl = settings.providerBaseUrls.value[providerName]?.takeIf { it.isNotBlank() }
            ?: return providers[providerName]?.takeIf { !isBuiltIn(providerName) }?.defaultBaseUrl
        val customConfig = settings.customProviders.value.firstOrNull { it.name == providerName }
            ?: return configuredBaseUrl
        val resolution = sequenceOf(
            runtimeEndpointResolutions[providerName],
            settings.customEndpointResolutions.value[providerName],
        ).filterNotNull().firstOrNull {
            it.matches(customConfig.protocol, configuredBaseUrl)
        }
        return resolution?.effectiveBaseUrl ?: configuredBaseUrl
    }

    fun isConfigured(providerName: String, activeKey: String): Boolean =
        providerConfigurationIsValid(
            providerName = providerName,
            activeKey = activeKey,
            registered = getInstanceOrNull(providerName) != null,
            builtIn = isBuiltIn(providerName),
            effectiveBaseUrl = getEffectiveBaseUrl(providerName),
            debugProviderEnabled = isDebugProviderEnabled(),
            accountSignedIn = (getInstanceOrNull(providerName) as? OAuthBackedProvider)?.tokenSource?.signedIn,
        )

    fun providerForModel(modelId: String): String {
        if (modelId == DebugProvider.MODEL_ID) return DebugProvider.PROVIDER_NAME
        // Custom model IDs carry the provider's immutable ID. Resolve it to the mutable display
        // name only at the live connection boundary; renaming can no longer reclassify the model.
        if (modelId.contains(":")) {
            val reference = ModelId.parse(canonicalModelId(modelId)).providerName
            return providerDisplayName(reference, settings.customProviders.value)
        }
        // Unprefixed IDs: user-registered providers take priority over heuristics
        settings.availableModels.value.forEach { (providerName, models) ->
            if (models.contains(modelId)) return providerName
        }
        // Heuristic fallback for legacy unprefixed IDs
        return ModelId.parse(modelId).providerName
    }

    /** Canonicalizes legacy name-prefixed IDs, including historical names containing `:`. */
    fun canonicalModelId(modelId: String): String =
        canonicalCustomModelId(modelId, settings.customProviders.value)

    internal suspend fun onboard(
        name: String, url: String?, key: String?, protocol: CustomEndpointProtocol?, expected: CustomProviderConfig?,
    ): ProviderEditorCommitResult {
        val result = settings.providerEditor.onboard(name, url, key, protocol, expected)
        if (result == ProviderEditorCommitResult.SAVED && protocol != null && !url.isNullOrBlank()) {
            install(CustomProviderConfig(name, protocol), url)
        }
        return result
    }

    internal suspend fun renameCustom(expected: CustomProviderConfig, newName: String): ProviderEditorCommitResult {
        val name = newName.trim()
        val result = settings.providerEditor.rename(expected, name)
        if (result == ProviderEditorCommitResult.SAVED && name != expected.name) {
            // The old name can still be in use until the settings collector observes the rename.
            install(expected.copy(name = name), settings.providerBaseUrls.value[expected.name].orEmpty())
            runtimeEndpointResolutions.remove(expected.name)
        }
        return result
    }

    suspend fun commitEditor(start: ProviderEditorDraft, draft: ProviderEditorDraft): ProviderEditorCommitResult {
        val originalName = start.name
        val before = settings.customProviders.value.firstOrNull { it.name == originalName }
        val result = settings.providerEditor.commit(start, draft)
        if (result == ProviderEditorCommitResult.SAVED && before != null) {
            val updated = before.copy(name = draft.name.trim(), protocol = draft.protocol ?: before.protocol)
            install(updated, draft.baseUrl.trim())
            runtimeEndpointResolutions.remove(originalName)
        }
        return result
    }

    suspend fun createEditor(draft: ProviderEditorDraft): ProviderEditorCommitResult {
        val result = settings.providerEditor.create(draft)
        if (result == ProviderEditorCommitResult.SAVED) {
            install(CustomProviderConfig(draft.name.trim(), draft.protocol ?: CustomEndpointProtocol.OPENAI), draft.baseUrl.trim())
        }
        return result
    }

    private fun install(config: CustomProviderConfig, url: String) {
        val provider = createCustomProvider(config, url)
        runtimeEndpointResolutions.remove(config.name)
        registry.update { old -> if (provider != null) old + (config.name to provider) else old - config.name }
    }

    internal suspend fun deleteCustom(expected: CustomProviderConfig): ProviderEditorCommitResult {
        val result = settings.providerEditor.delete(expected)
        if (result == ProviderEditorCommitResult.SAVED) {
            registry.update { it - expected.name }
            runtimeEndpointResolutions.remove(expected.name)
        }
        return result
    }

    fun ensureCustomProvidersRegistered() {
        settings.customProviders.value.forEach { config ->
            if (config.name !in providers) {
                val url = settings.providerBaseUrls.value[config.name].orEmpty()
                val provider = createCustomProvider(config, url) ?: return@forEach
                registry.update { if (config.name in it) it else it + (config.name to provider) }
            }
        }
    }

    /** Starts and waits for the single identity-migration and live-map synchronization path. */
    suspend fun awaitInitialSync() {
        ensureStarted()
        initialCustomProviderSync.await()
    }

    /**
     * Fetches the live model list for a single provider and caches it. Unlike a full
     * sync this carries no global side effects (no snackbar, no syncing flag).
     */
    suspend fun fetchModelsForProvider(name: String): List<String> {
        if (name == Constants.PROVIDER_LOCAL) return emptyList()
        ensureCustomProvidersRegistered()
        val provider = providers[name] ?: return emptyList()
        val activeKey = settings.resolveActiveKey(name).orEmpty()
        if (!isConfigured(name, activeKey)) return emptyList()
        val baseUrl = if (!isBuiltIn(name)) {
            settings.providerBaseUrls.value[name]?.takeIf { it.isNotBlank() } ?: provider.defaultBaseUrl
        } else {
            // Built-in: a blank persisted entry is the same as absent (use the provider default).
            // Without this guard, "" flows straight to the provider, which only elvis-checks null
            // and would build a malformed relative endpoint.
            settings.providerBaseUrls.value[name]?.takeIf { it.isNotBlank() }
        }

        // Resolve protocol-specific versioning once during model sync. The successful
        // effective URL is cached separately from the user's Base URL and is only reusable
        // while both the configured URL and protocol still match.
        val customConfig = settings.customProviders.value.firstOrNull { it.name == name }
        val candidates: List<String?> = if (customConfig != null) {
            customEndpointBaseUrlCandidates(customConfig.protocol, baseUrl)
        } else {
            listOf(baseUrl)
        }

        var lastFailure: Exception? = null
        for (candidate in candidates) {
            try {
                val raw = withTimeout(Constants.MODEL_FETCH_TIMEOUT_MS) {
                    provider.fetchModels(activeKey, candidate, settings.userCaFor(name))
                }
                if (raw.isEmpty()) throw ModelFetchEmptyResultException()
                if (customConfig != null && candidate != null && baseUrl != null) {
                    val resolution = CustomEndpointResolution(
                        protocol = customConfig.protocol,
                        configuredBaseUrl = baseUrl,
                        effectiveBaseUrl = candidate,
                    )
                    runtimeEndpointResolutions[name] = resolution
                    settings.saveCustomEndpointResolution(name, resolution)
                }
                val prefixed = prefixFetchedModels(name, customConfig, raw)
                settings.saveAvailableModels(name, prefixed)
                return prefixed
            } catch (error: TimeoutCancellationException) {
                lastFailure = ModelFetchTimeoutException()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastFailure = error
            }
        }
        throw lastFailure ?: ModelFetchEmptyResultException()
    }

    /** Identity fingerprint of all providers' credentials/URLs — used to skip redundant syncs. */
    fun computeFingerprint(): String = providers.map { (name, _) ->
        val keyId = settings.credentials.value.activeIds[name] ?: ""
        val url = settings.providerBaseUrls.value[name] ?: ""
        val protocol = settings.customProviders.value
            .firstOrNull { it.name == name }
            ?.protocol
            ?.wireValue
            .orEmpty()
        "$name|$keyId|$url|$protocol|${settings.providerCertificates.value[name]?.host.orEmpty()}"
    }.sorted().joinToString(",").hashCode().toString()

    /** Starts the process-wide provider lifecycle once, from UI post-list or headless demand. */
    @Synchronized
    fun ensureStarted() {
        if (syncStarted) return
        syncStarted = true
        scope.launch {
            try {
                val pending = settings.normalizeCustomProviderIdentities()
                val migrationResults = pending.map { migration ->
                    migration to runCatching {
                        conversations.renameConfiguredProviderModelReferences(
                            migration.legacyReference,
                            migration.providerId,
                        )
                    }
                }
                settings.clearLegacyCustomProviderNames(
                    migrationResults.filter { (_, result) -> result.isSuccess }.map { it.first },
                )
                migrationResults.firstOrNull { (_, result) -> result.isFailure }
                    ?.second
                    ?.getOrThrow()
                settings.awaitInitialLoad()
                // Freeze the legacy-derived Provider list once, so later credential edits can no
                // longer change which built-ins are listed.
                // A failed write only defers this; the derived list stays readable.
                try {
                    settings.materializeProviderList()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                }
                settings.customProviders.first { custom ->
                    custom.all { CustomProviderIdentityPolicy.isStableId(it.id) }
                }
                settings.customProviders.collect { custom ->
                    val baseUrls = settings.getProviderBaseUrls()
                    registry.value = buildMap {
                        putAll(builtInProviders)
                        custom.forEach { config ->
                            createCustomProvider(config, baseUrls[config.name].orEmpty())?.let { put(config.name, it) }
                        }
                    }
                    initialCustomProviderSync.complete(Unit)
                }
            } catch (error: Throwable) {
                initialCustomProviderSync.completeExceptionally(error)
                throw error
            }
        }
        scope.launch {
            initialCustomProviderSync.await()
            collectCredentialChanges()
        }
    }

    /** After an account sign-in or sign-out: fetch that account's models, or drop them. */
    suspend fun refreshAccountProvider(name: String): List<String> {
        val provider = providers[name] as? OAuthBackedProvider ?: return emptyList()
        if (provider.tokenSource.signedIn) return fetchModelsForProvider(name)
        if (!settings.getAvailableModels()[name].isNullOrEmpty()) {
            settings.saveAvailableModels(name, emptyList())
            val known = settings.getAvailableModels().values.flatten().toSet() + settings.customModels.value
            val enabled = settings.enabledModels.value.intersect(known)
            if (enabled != settings.enabledModels.value) settings.setEnabledModels(enabled)
        }
        return emptyList()
    }

    private suspend fun collectCredentialChanges() {
        var prevConfigured = emptyMap<String, Boolean>()
        combine(
            settings.credentials,
            settings.providerBaseUrls,
        ) { credentials, _ -> credentials }
            .collect { credentials ->
                if (credentials.keys.isEmpty() && credentials.activeIds.isEmpty()) return@collect

                val current = mutableMapOf<String, Boolean>()
                val listed = settings.providerList.value.toSet()
                providers.toMap().forEach { (name, _) ->
                    // Removed built-ins keep their catalog; their configured state is not tracked.
                    if (isBuiltIn(name) && name != Constants.PROVIDER_LOCAL && name !in listed) {
                        return@forEach
                    }
                    val activeKey = credentials.activeKey(name).orEmpty()
                    current[name] = isConfigured(name, activeKey)
                }

                var changed = false
                current.forEach { (name, configured) ->
                    if (prevConfigured[name] == true && !configured) {
                        val existing = settings.getAvailableModels()[name]
                        if (!existing.isNullOrEmpty()) {
                            settings.saveAvailableModels(name, emptyList())
                            changed = true
                        }
                    }
                }
                prevConfigured = current

                if (changed) {
                    val allKnownModels =
                        settings.getAvailableModels().values.flatten().toSet() +
                            settings.customModels.value
                    val newEnabled = settings.enabledModels.value.intersect(allKnownModels)
                    if (newEnabled != settings.enabledModels.value) {
                        settings.setEnabledModels(newEnabled)
                    }
                }
            }
    }
}

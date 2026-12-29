package com.newoether.agora.viewmodel

import com.newoether.agora.data.ProviderConnections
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
import com.newoether.agora.data.ProviderEditorDraft
import com.newoether.agora.data.canonicalCustomModelId
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import com.newoether.agora.util.Constants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
    private val latest = ConcurrentHashMap<String, Any>()
    private val initialCustomProviderSync = CompletableDeferred<Unit>()
    @Volatile
    private var syncStarted = false

    private fun isDebugProviderEnabled(): Boolean =
        settings.application.developerOptionsEnabled.state.value && settings.application.debugModelEnabled.state.value

    /** Null-tolerant lookup for UI reads: a settings page can recompose one frame after
     *  its provider was deleted, which must render gracefully, not crash. */
    fun getInstanceOrNull(name: String): LlmProvider? =
        if (name == DebugProvider.PROVIDER_NAME) {
            debugProvider.takeIf { isDebugProviderEnabled() }
        } else {
            providers[name]
        }

    fun providerForModel(modelId: String): String =
        resolveModelProvider(modelId, settings.customProviders.value, settings.availableModels.value)

    fun canonicalModelId(modelId: String): String =
        canonicalCustomModelId(modelId, settings.customProviders.value)

    internal suspend fun onboard(
        name: String, url: String?, key: String?, protocol: CustomEndpointProtocol?, expected: CustomProviderConfig?,
    ) = settings.providerEditor.onboard(name, url, key, protocol, expected)

    internal suspend fun renameCustom(expected: CustomProviderConfig, newName: String) =
        settings.providerEditor.rename(expected, newName.trim())

    suspend fun commitEditor(start: ProviderEditorDraft, draft: ProviderEditorDraft) =
        settings.providerEditor.commit(start, draft)

    suspend fun createEditor(draft: ProviderEditorDraft) = settings.providerEditor.create(draft)

    internal suspend fun deleteCustom(expected: CustomProviderConfig) = settings.providerEditor.delete(expected)

    /** Starts and waits for the single identity-migration and live-map synchronization path. */
    suspend fun awaitInitialSync() {
        ensureStarted()
        initialCustomProviderSync.await()
    }

    private fun instances(connections: ProviderConnections): Map<String, LlmProvider> = buildMap {
        putAll(builtInProviders)
        connections.custom.forEach { config ->
            createCustomProvider(config, connections.urls[config.name].orEmpty())?.let { put(config.name, it) }
        }
    }

    private fun directory(connections: ProviderConnections): ProviderDirectory {
        val current = instances(connections)
        val enabled = if (isDebugProviderEnabled()) current + (DebugProvider.PROVIDER_NAME to debugProvider) else current
        return ProviderDirectory(connections, enabled, settings.providerCertificates)
    }

    internal suspend fun capture(): ProviderDirectory {
        awaitInitialSync()
        return directory(settings.providerCatalog.read())
    }

    /** A single-provider refresh may overlap a full refresh. Only the newest attempt can publish. */
    suspend fun fetchModelsForProvider(name: String): List<String> {
        if (name == Constants.PROVIDER_LOCAL) return emptyList()
        awaitInitialSync()
        val ticket = Any()
        latest[name] = ticket
        try {
            val catalog = settings.providerCatalog
            val connections = catalog.read()
            val endpoint = connections.endpoint(name)
            if (!endpoint.listed) return emptyList()
            val directory = directory(connections)
            val provider = directory.instances[name] ?: return emptyList()
            fun current() = latest[name] === ticket && (provider as? OAuthBackedProvider)?.loginCurrent != false
            if (!directory.isConfigured(name)) {
                catalog.publish(endpoint, emptyList()) { current() && !directory.isConfigured(name) }
                return emptyList()
            }
            val candidates = endpoint.custom?.let { customEndpointBaseUrlCandidates(it.protocol, endpoint.baseUrl) }
                ?: listOf(directory.getEffectiveBaseUrl(name))
            var lastFailure: Exception? = null
            for (candidate in candidates) {
                currentCoroutineContext().ensureActive()
                if (!current()) return emptyList()
                val raw = try {
                    withTimeout(Constants.MODEL_FETCH_TIMEOUT_MS) {
                        provider.fetchModels(directory.activeKey(name), candidate, directory.userCaFor(name))
                    }.ifEmpty { throw ModelFetchEmptyResultException() }
                } catch (error: TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    lastFailure = ModelFetchTimeoutException()
                    continue
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    lastFailure = error
                    continue
                }
                val resolution = if (endpoint.custom != null && candidate != null && endpoint.baseUrl != null) {
                    CustomEndpointResolution(endpoint.custom.protocol, endpoint.baseUrl, candidate)
                } else null
                val prefixed = prefixFetchedModels(name, endpoint.custom, raw)
                val accepted = catalog.publish(endpoint, prefixed, resolution) {
                    current() && directory.isConfigured(name)
                }
                return if (accepted) prefixed else emptyList()
            }
            throw lastFailure ?: ModelFetchEmptyResultException()
        } finally {
            latest.remove(name, ticket)
        }
    }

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
                observeConnections()
            } catch (error: Throwable) {
                initialCustomProviderSync.completeExceptionally(error)
                throw error
            }
        }
    }

    /** The account provider owns authentication. Discovery rechecks its state at publication. */
    suspend fun refreshAccountProvider(name: String): List<String> =
        if (builtInProviders[name] is OAuthBackedProvider) fetchModelsForProvider(name) else emptyList()

    private suspend fun observeConnections() {
        var previouslyConfigured = emptySet<String>()
        settings.providerCatalog.changes.collect { connections ->
            if (connections == null) {
                // Do not strand all waiters on a damaged optional record. Executing a request
                // still reads its own snapshot and refuses a damaged URL table.
                initialCustomProviderSync.complete(Unit)
                return@collect
            }
            val instances = instances(connections)
            registry.value = instances
            initialCustomProviderSync.complete(Unit)
            val state = ProviderDirectory(connections, instances, settings.providerCertificates)
            val configured = connections.listed.filterTo(mutableSetOf(), state::isConfigured)
            // Keep a removed built-in's cached models for an explicit re-add.
            for (name in previouslyConfigured - configured) {
                if (name !in connections.listed) continue
                val account = state.instances[name] as? OAuthBackedProvider
                settings.providerCatalog.publish(connections.endpoint(name), emptyList()) {
                    account?.loginCurrent != false && !state.isConfigured(name)
                }
            }
            previouslyConfigured = configured
        }
    }
}

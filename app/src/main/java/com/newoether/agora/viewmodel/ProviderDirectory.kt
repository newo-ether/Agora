package com.newoether.agora.viewmodel

import com.newoether.agora.api.DebugProvider
import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.OAuthBackedProvider
import com.newoether.agora.api.ProviderUserCa
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.ProviderCertificateApproval
import com.newoether.agora.data.ProviderConnections
import com.newoether.agora.data.canonicalCustomModelId
import com.newoether.agora.data.providerDisplayName
import com.newoether.agora.model.ModelId
import com.newoether.agora.util.Constants
import kotlinx.coroutines.flow.StateFlow

internal fun resolveModelProvider(
    modelId: String,
    custom: List<CustomProviderConfig>,
    available: Map<String, List<String>>,
): String {
    if (modelId == DebugProvider.MODEL_ID) return DebugProvider.PROVIDER_NAME
    if (':' in modelId) {
        val reference = ModelId.parse(canonicalCustomModelId(modelId, custom)).providerName
        return providerDisplayName(reference, custom)
    }
    // Legacy unprefixed models use their registered owner before the heuristic fallback.
    return available.entries.firstOrNull { modelId in it.value }?.key ?: ModelId.parse(modelId).providerName
}

/**
 * One admission, including its compact and image models, resolves every endpoint from the
 * same preference revision. Only the resulting configuration and providers enter the run.
 * Certificate consent remains revocable while that run is in flight.
 */
internal class ProviderDirectory(
    private val connections: ProviderConnections,
    providers: Map<String, LlmProvider>,
    private val certificates: StateFlow<Map<String, ProviderCertificateApproval>>,
) {
    val instances = providers.mapValues { (_, provider) ->
        (provider as? OAuthBackedProvider)?.bindLogin() ?: provider
    }
    val defaults get() = connections.defaults
    val customProviders get() = connections.custom

    fun providerForModel(modelId: String): String =
        resolveModelProvider(modelId, customProviders, connections.available)

    fun canonicalModelId(modelId: String): String = canonicalCustomModelId(modelId, customProviders)

    fun activeKey(name: String): String =
        if (name == Constants.PROVIDER_LOCAL || name !in instances || instances[name] is OAuthBackedProvider) ""
        else connections.credentials.activeKey(name).orEmpty()

    fun getEffectiveBaseUrl(name: String): String? {
        if (name == DebugProvider.PROVIDER_NAME) return null
        val account = instances[name] as? OAuthBackedProvider
        if (account != null) return account.tokenSource.login?.baseUrl
        val url = connections.urls[name]?.takeIf { it.isNotBlank() } ?: return null
        val custom = customProviders.singleOrNull { it.name == name } ?: return url
        val resolved = connections.resolutions[name]?.takeIf { it.matches(custom.protocol, url) &&
            it.effectiveBaseUrl in customEndpointBaseUrlCandidates(custom.protocol, url) }
        return resolved?.effectiveBaseUrl ?: url
    }

    fun userCaFor(name: String): ProviderUserCa? {
        val grant = connections.approvals[name] ?: return null
        val live = certificates
        return ProviderUserCa(grant.host) { live.value[name] == grant }
    }

    fun isConfigured(name: String): Boolean = providerConfigurationIsValid(
        providerName = name,
        activeKey = activeKey(name),
        registered = name in instances,
        builtIn = customProviders.none { it.name == name },
        effectiveBaseUrl = getEffectiveBaseUrl(name),
        debugProviderEnabled = DebugProvider.PROVIDER_NAME in instances,
        accountSignedIn = (instances[name] as? OAuthBackedProvider)?.tokenSource?.signedIn,
    )
}

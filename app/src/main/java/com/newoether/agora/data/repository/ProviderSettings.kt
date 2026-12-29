package com.newoether.agora.data.repository

import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.ProviderCatalogStore
import com.newoether.agora.data.ProviderCertificateApproval
import com.newoether.agora.data.ProviderConnections
import com.newoether.agora.data.ProviderListStore
import com.newoether.agora.data.ProviderRequestDefaults
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A list edit changes membership, never a provider's credentials. Only the provider and
 * onboarding editors need the complete connection; display clients observe the matching
 * metadata projections without retaining any keys. Publish all before startup is ready.
 */
internal class ProviderSettings(
    private val list: ProviderListStore,
    private val catalog: ProviderCatalogStore,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    private val writes = SettingWrites(scope)
    private val current = MutableStateFlow(ProviderConnections.Unavailable)
    private val names = MutableStateFlow(emptyList<String>())
    private val custom = MutableStateFlow(emptyList<CustomProviderConfig>())
    private val request = MutableStateFlow(ProviderRequestDefaults())
    private val grants = MutableStateFlow(emptyMap<String, ProviderCertificateApproval>())

    val connections = current.asStateFlow()
    val providerList = names.asStateFlow()
    val customProviders = custom.asStateFlow()
    val defaults = request.asStateFlow()
    val certificates = grants.asStateFlow()
    val trustUserCertificates = catalog.trustUserCertificates

    fun setTrustUserCertificates(enabled: Boolean) = writes.enqueue { catalog.saveTrustUserCertificates(enabled) }

    init {
        publication.publish(catalog.changes) { snapshot ->
            val next = snapshot ?: ProviderConnections.Unavailable
            request.value = next.defaults
            grants.value = next.approvals
            names.value = next.listed
            custom.value = next.custom
            current.value = next
        }
    }

    fun addBuiltIn(name: String) = writes.enqueue { list.addBuiltIn(name) }
    fun removeBuiltIn(name: String) = writes.enqueue { list.removeBuiltIn(name) }
    fun reorder(order: List<String>) = order.toList().let { requested ->
        writes.enqueue { list.reorder(requested) }
    }

    fun stableReference(reference: String): String {
        val normalized = reference.trim()
        return custom.value.firstOrNull { provider ->
            provider.name == normalized || provider.ownsIdentity(normalized)
        }?.providerId ?: normalized
    }
}

package com.newoether.agora.data.repository

import com.newoether.agora.data.WebSearchPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.map

internal class WebSearchSettings(
    private val store: WebSearchPreferences,
    publication: SettingsFlowPublication,
    scope: CoroutineScope,
) {
    val webSearchEnabled = publication.editable(store.configuration.map { it.enabled }, false) {
        store.saveSettings(enabled = it)
    }
    val webSearchProvider = publication.editable(store.configuration.map { it.provider }, "exa") {
        store.saveSettings(provider = it)
    }
    val webSearchNumResults = publication.editable(store.configuration.map { it.numResults }, 5) {
        store.saveSettings(numResults = it)
    }
    val baseUrl = publication.hot(store.configuration.map { it.baseUrl }, "")
    private val addressWrites = SettingWrites(scope)
    fun setAddress(expected: String, edited: String) {
        addressWrites.enqueue { store.saveAddress(expected, edited) }
    }

    val apiKeys = publication.hot(store.resolvedKeys, emptyMap())
    val keyEditor get() = store.keyEditor

    private val keyWrites = SettingWrites(scope)
    fun setWebSearchApiKey(provider: String, apiKey: String) =
        keyWrites.enqueue { store.saveWebSearchApiKey(provider, apiKey) }

    fun setUseDeepSeekSearchKey(use: Boolean) = keyWrites.enqueue { store.saveUseDeepSeekSearchKey(use) }
}

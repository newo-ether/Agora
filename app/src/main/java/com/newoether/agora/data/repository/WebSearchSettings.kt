package com.newoether.agora.data.repository

import com.newoether.agora.data.WebSearchPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class WebSearchSettings(
    private val store: WebSearchPreferences,
    publication: SettingsFlowPublication,
    private val scope: CoroutineScope,
) {
    val webSearchEnabled = publication.editable(store.webSearchEnabled, false, store::saveWebSearchEnabled)
    val webSearchProvider = publication.editable(store.webSearchProvider, "exa", store::saveWebSearchProvider)
    val webSearchNumResults = publication.editable(store.webSearchNumResults, 5, store::saveWebSearchNumResults)
    val webSearchBaseUrl = publication.editable(store.webSearchBaseUrl, "", store::saveWebSearchBaseUrl)

    fun setWebSearchApiKey(provider: String, apiKey: String) = scope.launch { store.saveWebSearchApiKey(provider, apiKey) }
}

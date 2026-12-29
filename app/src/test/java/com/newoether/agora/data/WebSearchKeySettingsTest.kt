package com.newoether.agora.data

import com.newoether.agora.util.Constants
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class WebSearchKeySettingsTest {
    private val provider = Constants.PROVIDER_DEEPSEEK
    private val first = ApiKeyEntry("first", "work", "one", provider)
    private val second = ApiKeyEntry("second", "personal", "two", provider)
    private val separate = mapOf("deepseek" to "manual", "brave" to "other")

    @Test fun followsActiveProviderKeyWithoutOverwritingCustomSearchSecret() = runTest {
        withFileSettings { settings, context ->
            settings.webSearch.saveWebSearchApiKeys(separate)
            settings.modelPreferenceStore.saveApiKeys(listOf(first))
            assertEquals(separate, settings.resolvedWebSearchKeys.first())
            settings.saveUseDeepSeekSearchKey(true)
            assertEquals(separate + ("deepseek" to "one"), SettingsManager(context).resolvedWebSearchKeys.first())
            settings.modelPreferenceStore.saveApiKeys(listOf(first, second))
            settings.modelPreferenceStore.setActiveApiKeyId(provider, second.id)
            assertEquals("two", settings.resolvedWebSearchKeys.first()["deepseek"])
            settings.modelPreferenceStore.setActiveApiKeyId(provider, first.id)
            assertEquals("one", settings.resolvedWebSearchKeys.first()["deepseek"])
            settings.webSearch.saveWebSearchProvider("brave")
            assertEquals(separate, settings.webSearch.webSearchApiKeys.first())
            settings.saveUseDeepSeekSearchKey(false)
            assertEquals(separate, settings.resolvedWebSearchKeys.first())
        }
    }

    @Test fun staleWrongProviderEmptyAndAmbiguousKeysCannotFallThroughToManualSecrets() = runTest {
        withFileSettings { settings, _ ->
            settings.webSearch.saveWebSearchApiKeys(separate)
            settings.saveUseDeepSeekSearchKey(true)
            for (keys in listOf(emptyList(), listOf(first, second), listOf(first.copy(key = " ")),
                listOf(first.copy(provider = Constants.PROVIDER_DEEPSEEK_ACCOUNT)))) {
                settings.modelPreferenceStore.saveApiKeys(keys)
                assertEquals(separate - "deepseek", settings.resolvedWebSearchKeys.first())
            }
            settings.modelPreferenceStore.saveApiKeys(listOf(first, second.copy(provider = Constants.PROVIDER_OPENAI)))
            settings.modelPreferenceStore.setActiveApiKeyId(provider, second.id)
            assertEquals(separate - "deepseek", settings.resolvedWebSearchKeys.first())
            settings.modelPreferenceStore.saveApiKeys(listOf(first))
            assertEquals(separate - "deepseek", settings.resolvedWebSearchKeys.first())
        }
    }
}

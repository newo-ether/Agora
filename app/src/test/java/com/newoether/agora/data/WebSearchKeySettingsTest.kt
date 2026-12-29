package com.newoether.agora.data

import androidx.datastore.preferences.core.edit
import com.newoether.agora.data.repository.SettingsFlowPublication
import com.newoether.agora.data.repository.WebSearchSettings
import com.newoether.agora.util.Constants
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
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
            settings.webSearch.restoreKeys(separate, replace = true)
            settings.context.dataStore.seedKeys(listOf(first))
            assertEquals(separate, settings.webSearch.resolvedKeys.first())
            settings.webSearch.saveUseDeepSeekSearchKey(true)
            assertEquals(separate + ("deepseek" to "one"), SettingsManager(context).webSearch.resolvedKeys.first())
            settings.context.dataStore.seedKeys(listOf(first, second))
            settings.context.dataStore.seedSelection(provider, second.id)
            assertEquals("two", settings.webSearch.resolvedKeys.first()["deepseek"])
            settings.context.dataStore.seedSelection(provider, first.id)
            assertEquals("one", settings.webSearch.resolvedKeys.first()["deepseek"])
            settings.webSearch.saveSettings(provider = "brave")
            assertEquals(separate, settings.webSearch.captureKeys())
            settings.webSearch.saveUseDeepSeekSearchKey(false)
            assertEquals(separate, settings.webSearch.resolvedKeys.first())
        }
    }

    @Test fun staleWrongProviderEmptyAndAmbiguousKeysCannotFallThroughToManualSecrets() = runTest {
        withFileSettings { settings, _ ->
            settings.webSearch.restoreKeys(separate, replace = true)
            settings.webSearch.saveUseDeepSeekSearchKey(true)
            for (keys in listOf(emptyList(), listOf(first, second), listOf(first.copy(key = " ")),
                listOf(first.copy(provider = Constants.PROVIDER_DEEPSEEK_ACCOUNT)))) {
                settings.context.dataStore.seedKeys(keys)
                assertEquals(separate - "deepseek", settings.webSearch.resolvedKeys.first())
            }
            settings.context.dataStore.seedKeys(listOf(first, second.copy(provider = Constants.PROVIDER_OPENAI)))
            settings.context.dataStore.seedSelection(provider, second.id)
            assertEquals(separate - "deepseek", settings.webSearch.resolvedKeys.first())
            settings.context.dataStore.seedKeys(listOf(first))
            assertEquals(separate - "deepseek", settings.webSearch.resolvedKeys.first())
        }
    }

    @Test fun aRelayKeyCannotFollowTheModelProviderNameToStandaloneSearch() = runTest {
        withFileSettings { settings, context ->
            settings.webSearch.restoreKeys(separate, replace = true)
            context.dataStore.seedKeys(listOf(first))
            settings.webSearch.saveUseDeepSeekSearchKey(true)
            for (address in listOf("https://relay.invalid", "http://api.deepseek.com",
                "https://api.deepseek.com:444", "https://api.deepseek.com/other")) {
                context.dataStore.seedAddress(provider, address)
                assertEquals(separate - "deepseek", settings.webSearch.resolvedKeys.first())
            }
            for (address in listOf("https://api.deepseek.com/", "https://api.deepseek.com/v1/")) {
                context.dataStore.seedAddress(provider, address)
                assertEquals("one", settings.webSearch.resolvedKeys.first()["deepseek"])
            }
            settings.webSearch.saveUseDeepSeekSearchKey(false)
            assertEquals(separate, settings.webSearch.resolvedKeys.first())
        }
    }

    @Test fun malformedSelectionAndAddressCannotBeTreatedAsImplicitDefault() = runTest {
        withFileSettings { settings, context ->
            settings.webSearch.restoreKeys(separate, replace = true)
            context.dataStore.seedKeys(listOf(first))
            settings.webSearch.saveUseDeepSeekSearchKey(true)
            for (field in listOf(ACTIVE_API_KEY_IDS_JSON, PROVIDER_BASE_URLS, API_KEYS_JSON)) {
                context.dataStore.edit { it[field] = "{" }
                assertEquals(separate - "deepseek", settings.webSearch.resolvedKeys.first())
                context.dataStore.edit { it.remove(field) }
            }
        }
    }

    @Test fun readinessPublishesTheKeyBeforeReturningWithoutStartingThePageEditor() = runTest {
        withFileSettings { settings, context ->
            settings.webSearch.restoreKeys(separate, replace = true)
            context.dataStore.seedKeys(listOf(first))
            val encoded = requireNotNull(context.dataStore.data.first()[API_KEYS_JSON])
            val modelReads = AtomicInteger()
            every { SecretCrypto.decrypt(encoded) } answers {
                modelReads.incrementAndGet()
                encoded
            }
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.Default)
            try {
                val publication = SettingsFlowPublication(scope)
                val search = WebSearchSettings(settings.webSearch, publication, scope)
                publication.awaitInitialLoad()
                assertEquals(separate, search.apiKeys.value)
                assertEquals(0, modelReads.get())
                val editor = search.keyEditor.first()
                assertEquals(separate, editor.separate)
                assertTrue(editor.readable && editor.hasDeepSeek && !editor.useDeepSeek)
                assertEquals(1, modelReads.get())
                search.setUseDeepSeekSearchKey(true).join()
                assertEquals("one", search.apiKeys.first { it["deepseek"] == "one" }["deepseek"])
                context.dataStore.seedAddress(provider, "https://relay.invalid")
                assertEquals(separate - "deepseek", search.apiKeys.first { "deepseek" !in it })
                assertFalse(search.keyEditor.first().hasDeepSeek)
                search.setWebSearchApiKey("brave", "old")
                search.setWebSearchApiKey("brave", "new")
                search.setWebSearchApiKey("exa", "other").join()
                assertEquals(mapOf("brave" to "new", "deepseek" to "manual", "exa" to "other"),
                    settings.webSearch.captureKeys())
            } finally {
                job.cancelAndJoin()
            }
        }
    }
}

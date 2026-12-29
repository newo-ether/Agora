package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.Constants
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProviderAtomicEditsTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun storage(scope: CoroutineScope) = PreferenceDataStoreFactory.create(
        scope = scope,
        storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
            temporary.root.resolve("settings.preferences_pb").absolutePath.toPath()
        },
    )

    @Before fun useFixtureEnvelope() {
        mockkObject(SecretCrypto)
        every { SecretCrypto.encrypt(any()) } answers { "fixture:" + firstArg<String>() }
        every { SecretCrypto.decrypt(any()) } answers { firstArg<String>().removePrefix("fixture:") }
        every { SecretCrypto.isEncrypted(any()) } answers { firstArg<String>().startsWith("fixture:") }
    }

    @After fun restore() = unmockkObject(SecretCrypto)

    private val openAi = Constants.PROVIDER_OPENAI
    private val google = Constants.PROVIDER_GOOGLE
    private val url = "https://relay.example/v1"
    private val relay = newProviderEditorDraft("1h").copy(name = "Relay", baseUrl = url)

    private class Fixture(val data: DataStore<Preferences>) {
        val list = ProviderListStore(data, Json)
        val editor = ProviderEditorStore(data, Json, list)
        val models = SettingsModelPreferenceStore(data, Json)
    }

    @Test fun onboardingCannotOverwriteAnotherProviderOrExposeAnUnownedKey() = runTest {
        val f = Fixture(storage(backgroundScope))
        val results = listOf(openAi, google, "Relay").map { name ->
            async {
                val custom = name == "Relay"
                f.editor.onboard(name, url.takeIf { custom }, "key-$name", relay.protocol.takeIf { custom }, null)
            }
        }.awaitAll()
        assertTrue(results.all { it == ProviderEditorCommitResult.SAVED })
        assertEquals(setOf(openAi, google, "Relay"), f.list.providerList.first().toSet())
        val saved = f.models.credentials.first()
        assertEquals(3, saved.keys.size)
        assertEquals("key-Relay", saved.activeKey("Relay"))
        assertEquals("key-$google", saved.activeKey(google))
        assertEquals(url, f.models.providerBaseUrls.first()["Relay"])
        val wrong = saved.copy(activeIds = mapOf(openAi to saved.activeIds.getValue(google)))
        assertEquals(null, wrong.activeKey(openAi))
        assertEquals(null, saved.copy(keys = saved.keys + saved.keys).activeKey(google))
        assertFalse(saved.toString().contains("key-"))
        assertFalse(relay.copy(apiKeys = saved.keys).toString().contains("key-"))
    }

    @Test fun failuresNeverPersistPartialProvidersOrReplaceAnEncryptedBlobWithPlaintext() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.data.edit { it[API_KEYS_JSON] = "fixture:damaged" }
        val broken = f.data.data.first()
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.create(relay))
        assertEquals(broken, f.data.data.first())
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.onboard(openAi, null, "new", null, null))
        assertEquals(broken, f.data.data.first())
        f.data.edit { it[API_KEYS_JSON] = "fixture:[]" }
        val encrypted = f.data.data.first()
        every { SecretCrypto.encrypt(any()) } answers { firstArg<String>() }
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.onboard(openAi, null, "new", null, null))
        assertEquals(encrypted, f.data.data.first())
        assertEquals(ProviderEditorCommitResult.URL_REQUIRED, f.editor.create(relay.copy(baseUrl = "")))
        assertEquals(encrypted, f.data.data.first())
    }

    @Test fun staleEditorsCannotDeleteRenameOrReplaceARecreatedProvider() = runTest {
        val f = Fixture(storage(backgroundScope))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.create(relay))
        val original = f.models.customProviders.first().single()
        val start = relay.copy(providerId = original.id)
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.delete(original))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.create(relay))
        val replacement = f.data.data.first()
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.delete(original))
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.rename(original, "Other"))
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.commit(start, start.copy(cacheEnabled = false)))
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.onboard("Relay", url, "stale", relay.protocol, original))
        assertEquals(replacement, f.data.data.first())
    }

    @Test fun staleDraftCannotRestoreARevokedCredentialOrOverwriteAnEndpointChange() = runTest {
        val f = Fixture(storage(backgroundScope))
        val blank = relay.copy(name = openAi, baseUrl = "", protocol = null)
        val key = ApiKeyEntry(name = "main", provider = openAi, key = "sample")
        val withKey = blank.copy(activeKeyId = key.id, apiKeys = listOf(key))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(blank, withKey))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.onboard(google, null, "independent", null, null))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(withKey, blank))
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.commit(withKey, withKey.copy(baseUrl = url)))
        assertEquals(null, f.models.credentials.first().activeKey(openAi))
        assertEquals("independent", f.models.credentials.first().activeKey(google))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(blank, blank.copy(baseUrl = url)))
        val before = f.data.data.first()
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.commit(blank, withKey))
        assertEquals(before, f.data.data.first())
    }

    @Test fun legacyNameOnlyRenameKeepsCatalogOrderStableIdentityAndCredentialsWithoutInventingAUrl() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.list.addBuiltIn(openAi)
        f.editor.onboard("Relay", url, "original", relay.protocol, null)
        val config = f.models.customProviders.first().single()
        val model = config.providerId + ":v1"
        val other = config.providerId + "x:v1"
        f.models.saveAvailableModels("Relay", listOf(model))
        f.models.saveCustomModels(setOf(model, other))
        f.models.saveModelAliases(mapOf(model to "alias", other to "other"))
        f.models.saveEnabledModels(setOf(model, other))
        f.data.edit { it.remove(PROVIDER_BASE_URLS) }
        f.list.reorder(listOf("Relay", openAi))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.rename(config, "Renamed"))
        val renamed = f.models.customProviders.first().single()
        assertEquals(config.copy(name = "Renamed"), renamed)
        assertEquals(listOf("Renamed", openAi), f.list.providerList.first())
        assertTrue(f.models.providerBaseUrls.first().isEmpty())
        assertEquals(mapOf("Renamed" to listOf(model)), f.models.availableModels.first())
        assertEquals("original", f.models.credentials.first().activeKey("Renamed"))
        assertEquals(null, f.models.credentials.first().activeKey("Relay"))
        assertEquals("alias", f.models.modelAliases.first()[model])
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.delete(renamed))
        assertEquals(listOf(openAi), f.list.providerList.first())
        assertEquals(setOf(other), f.models.enabledModels.first())
        assertEquals(setOf(other), f.models.customModels.first())
        assertEquals(mapOf(other to "other"), f.models.modelAliases.first())
        assertTrue(f.models.credentials.first().keys.isEmpty())
    }

    @Test fun interactiveSelectionRepairsTheCurrentDiskValueWhileBulkRestorePreservesSelection() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.models.saveSelectedModel("missing")
        f.models.saveEnabledModels(setOf("one", "two"))
        assertEquals("missing", f.models.selectedModel.first())
        f.models.saveEnabledModels(setOf("two", "one"), selectFallback = true)
        assertEquals("two", f.models.selectedModel.first())
        f.models.saveEnabledModels(setOf("one", "two"), selectFallback = true)
        assertEquals("two", f.models.selectedModel.first())
        f.models.saveEnabledModels(emptySet(), selectFallback = true)
        assertEquals("", f.models.selectedModel.first())
    }
}

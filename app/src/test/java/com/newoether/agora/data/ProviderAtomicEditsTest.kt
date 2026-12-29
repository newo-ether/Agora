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
        val catalog = ProviderCatalogStore(data, Json)
        val list = ProviderListStore(data, Json)
        val editor = ProviderEditorStore(data, Json, list)
        val models = SettingsModelPreferenceStore(data, Json)
    }

    @Test fun welcomeUpdatesOnlyTheActiveEntryAndPreservesLabelsAndOrder() = runTest {
        val f = Fixture(storage(backgroundScope))
        val blank = relay.copy(name = openAi, baseUrl = "", protocol = null)
        val first = ApiKeyEntry(name = "first", provider = openAi, key = "sample1")
        val second = ApiKeyEntry(name = "second", provider = openAi, key = "sample2")
        val start = blank.copy(activeKeyId = second.id, apiKeys = listOf(first, second))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(blank, start))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.onboard(f.catalog.read().welcome(openAi), null, "updated", null).result)
        assertEquals(
            ProviderCredentials(listOf(first, second.copy(key = "updated")), mapOf(openAi to second.id)),
            f.catalog.read().credentials,
        )
    }

    @Test fun backNavigationUsesTheCommittedWelcomeVersionAndRejectsStaleEdits() = runTest {
        val f = Fixture(storage(backgroundScope))
        val created = f.editor.onboard(WelcomeProvider("Relay"), url, "first", relay.protocol)
        val initial = requireNotNull(created.saved)
        assertEquals(f.catalog.read().welcome("Relay"), initial)
        assertTrue(initial.custom != null)
        assertFalse(initial.toString().contains("first"))
        val changed = f.editor.onboard(initial, url, "second", relay.protocol)
        assertEquals("second", changed.saved?.entry?.key)
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.onboard(initial, url, "old", relay.protocol).result)
        assertEquals(changed.saved, f.catalog.read().welcome("Relay"))
        val unchanged = f.data.data.first()
        assertEquals(changed, f.editor.onboard(requireNotNull(changed.saved), url, "second", relay.protocol))
        assertEquals(unchanged, f.data.data.first())
    }

    @Test fun welcomeCannotReplayTheOldKeyAfterAnEndpointEdit() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.editor.create(relay)
        val original = f.models.customProviders.first().single()
        val selected = f.catalog.read().welcome("Relay")
        val draft = relay.copy(providerId = original.id)
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(draft, draft.copy(baseUrl = "https://moved.invalid")))
        val afterMove = f.data.data.first()
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.onboard(selected, url, "late", relay.protocol).result)
        assertEquals(afterMove, f.data.data.first())
    }

    @Test fun onboardingCannotOverwriteAnotherProviderOrExposeAnUnownedKey() = runTest {
        val f = Fixture(storage(backgroundScope))
        val results = listOf(openAi, google, "Relay").map { name ->
            async {
                val custom = name == "Relay"
                f.editor.onboard(WelcomeProvider(name), url.takeIf { custom }, "key-$name", relay.protocol.takeIf { custom }).result
            }
        }.awaitAll()
        assertTrue(results.all { it == ProviderEditorCommitResult.SAVED })
        assertEquals(setOf(openAi, google, "Relay"), f.list.providerList.first().toSet())
        val saved = f.catalog.read().credentials
        assertEquals(3, saved.keys.size)
        assertEquals("key-Relay", saved.activeKey("Relay"))
        assertEquals("key-$google", saved.activeKey(google))
        assertEquals(url, f.catalog.read().urls["Relay"])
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
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.onboard(WelcomeProvider(openAi), null, "new", null).result)
        assertEquals(broken, f.data.data.first())
        f.data.edit { it[API_KEYS_JSON] = "fixture:[]" }
        val encrypted = f.data.data.first()
        every { SecretCrypto.encrypt(any()) } answers { firstArg<String>() }
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.onboard(WelcomeProvider(openAi), null, "new", null).result)
        assertEquals(encrypted, f.data.data.first())
        assertEquals(ProviderEditorCommitResult.URL_REQUIRED, f.editor.create(relay.copy(baseUrl = "")))
        assertEquals(encrypted, f.data.data.first())
    }

    @Test fun staleEditorsCannotDeleteRenameOrReplaceARecreatedProvider() = runTest {
        val f = Fixture(storage(backgroundScope))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.create(relay))
        val original = f.models.customProviders.first().single()
        val selected = f.catalog.read().welcome("Relay")
        val start = relay.copy(providerId = original.id)
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.delete(original))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.create(relay))
        val replacement = f.data.data.first()
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.delete(original))
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.rename(original, "Other"))
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.commit(start, start.copy(cacheEnabled = false)))
        assertEquals(ProviderEditorCommitResult.MISSING, f.editor.onboard(selected, url, "stale", relay.protocol).result)
        assertEquals(replacement, f.data.data.first())
    }

    @Test fun staleDraftCannotRestoreARevokedCredentialOrOverwriteAnEndpointChange() = runTest {
        val f = Fixture(storage(backgroundScope))
        val blank = relay.copy(name = openAi, baseUrl = "", protocol = null)
        val key = ApiKeyEntry(name = "main", provider = openAi, key = "sample")
        val withKey = blank.copy(activeKeyId = key.id, apiKeys = listOf(key))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(blank, withKey))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.onboard(WelcomeProvider(google), null, "independent", null).result)
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(withKey, blank))
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.commit(withKey, withKey.copy(baseUrl = url)))
        assertEquals(null, f.catalog.read().credentials.activeKey(openAi))
        assertEquals("independent", f.catalog.read().credentials.activeKey(google))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(blank, blank.copy(baseUrl = url)))
        val before = f.data.data.first()
        assertEquals(ProviderEditorCommitResult.FAILED, f.editor.commit(blank, withKey))
        assertEquals(before, f.data.data.first())
    }

    @Test fun legacyNameOnlyRenameKeepsCatalogOrderStableIdentityAndCredentialsWithoutInventingAUrl() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.list.addBuiltIn(openAi)
        f.editor.onboard(WelcomeProvider("Relay"), url, "original", relay.protocol)
        val config = f.models.customProviders.first().single()
        val model = config.providerId + ":v1"
        val other = config.providerId + "x:v1"
        f.data.seedCatalog("Relay", listOf(model))
        f.models.restoreSelection(replace = true, custom = setOf(model, other))
        f.models.restoreSelection(replace = true, aliases = mapOf(model to "alias", other to "other"))
        f.models.restoreSelection(replace = true, enabled = setOf(model, other))
        f.data.edit { it.remove(PROVIDER_BASE_URLS) }
        f.list.reorder(listOf("Relay", openAi))
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.rename(config, "Renamed"))
        val renamed = f.models.customProviders.first().single()
        assertEquals(config.copy(name = "Renamed"), renamed)
        assertEquals(listOf("Renamed", openAi), f.list.providerList.first())
        assertTrue(f.catalog.read().urls.isEmpty())
        assertEquals(mapOf("Renamed" to listOf(model)), f.models.availableModels.first())
        assertEquals("original", f.catalog.read().credentials.activeKey("Renamed"))
        assertEquals(null, f.catalog.read().credentials.activeKey("Relay"))
        assertEquals("alias", f.models.modelAliases.first()[model])
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.delete(renamed))
        assertEquals(listOf(openAi), f.list.providerList.first())
        assertEquals(setOf(other), f.models.enabledModels.first())
        assertEquals(setOf(other), f.models.customModels.first())
        assertEquals(mapOf(other to "other"), f.models.modelAliases.first())
        assertTrue(f.catalog.read().credentials.keys.isEmpty())
    }

    @Test fun interactiveSelectionRepairsTheCurrentDiskValueWhileBulkRestorePreservesSelection() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.models.restoreSelection(true, selected = "missing", enabled = setOf("one", "two"))
        assertEquals("missing", f.models.selectedModel.first())
        f.models.setEnabled("one", false)
        assertEquals("two", f.models.selectedModel.first())
        f.models.setEnabled("two", false)
        assertEquals("", f.models.selectedModel.first())
    }

    @Test fun independentTogglesAndImportsMergeWithTheLatestCatalogAndPreserveOtherEdits() = runTest {
        val f = Fixture(storage(backgroundScope))
        val current = (1..16).map { "Relay:$it" }
        f.models.restoreSelection(true, custom = current.toSet())
        val tasks = current.map { id -> async { f.models.setEnabled(id, true) } } +
            current.map { id -> async {
                f.models.restoreSelection(false, aliases = mapOf(id to "Model $id"), custom = setOf("Other:$id"))
            } }
        tasks.awaitAll()
        assertEquals(current.toSet(), f.models.enabledModels.first())
        assertEquals(32, f.models.customModels.first().size)
        assertEquals(current.associateWith { "Model $it" }, f.models.modelAliases.first())
        val first = f.models.selectedModel.first()
        val next = current.first { it != first }
        f.models.selectDefault(next, first)
        f.models.selectDefault(first, first)
        assertEquals(next, f.models.selectedModel.first())
        f.models.setEnabled("removed", true)
        f.models.selectWelcome("removed")
        assertEquals(next, f.models.selectedModel.first())
        assertEquals(current.toSet(), f.models.enabledModels.first())
        f.models.selectWelcome(first)
        assertEquals(first, f.models.selectedModel.first())
        assertEquals(setOf(first), f.models.enabledModels.first())
        f.models.selectDefault(next, first)
        assertEquals(first, f.models.selectedModel.first())
    }

    @Test fun onlyTheProbedIdentityMayPublishModelsAndAnEffectiveEndpoint() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.editor.onboard(WelcomeProvider("Relay"), url, "old", relay.protocol)
        val original = f.catalog.read()
        val target = original.endpoint("Relay")
        val model = target.custom!!.providerId + ":image"
        val resolution = CustomEndpointResolution(target.custom.protocol, url, "https://relay.example")
        assertFalse(original.toString().contains("old"))
        assertFalse(target.toString().contains(url))
        assertTrue(f.catalog.publish(target, listOf(model), resolution) { true })
        val current = f.catalog.read()
        assertEquals(listOf(model), current.available["Relay"])
        assertEquals(resolution, current.resolutions["Relay"])
        assertFalse(f.catalog.publish(target, listOf("old-result"), resolution) { false })
        assertEquals(current, f.catalog.read())

        f.editor.onboard(original.welcome("Relay"), url, "rotated", relay.protocol)
        assertFalse(f.catalog.publish(target, listOf(model), resolution) { true })
        val rotated = f.catalog.read().endpoint("Relay")
        assertEquals(target.activeId, rotated.activeId)
        assertEquals("rotated", rotated.key)
        f.editor.onboard(f.catalog.read().welcome("Relay"), "https://next.invalid", null, relay.protocol)
        assertFalse(f.catalog.publish(rotated, emptyList()) { true })
        assertTrue(f.catalog.read().resolutions.isEmpty())
        val moved = f.catalog.read().endpoint("Relay")
        f.editor.rename(target.custom, "Moved")
        assertFalse(f.catalog.publish(moved, listOf(model)) { true })
        val renamed = f.catalog.read().endpoint("Moved")
        f.editor.delete(renamed.custom!!)
        f.editor.onboard(WelcomeProvider("Moved"), moved.baseUrl, "rotated", relay.protocol)
        assertFalse(f.catalog.publish(renamed, listOf(model)) { true })
        assertTrue(f.catalog.read().available.isEmpty())
    }

    @Test fun removingTheLastCredentialPrunesOnlyUnavailableModelsAndKeepsAnUnrelatedSelection() = runTest {
        val f = Fixture(storage(backgroundScope))
        val blank = relay.copy(name = openAi, baseUrl = "", protocol = null)
        val key = ApiKeyEntry(name = "main", provider = openAi, key = "sample")
        val withKey = blank.copy(activeKeyId = key.id, apiKeys = listOf(key))
        f.editor.commit(blank, withKey)
        val active = f.catalog.read().endpoint(openAi)
        val model = "$openAi:demo"
        assertTrue(f.catalog.publish(active, listOf(model)) { true })
        f.models.restoreSelection(replace = true, custom = setOf("local:model"))
        f.models.restoreSelection(replace = true, enabled = setOf(model, "local:model"))
        f.models.restoreSelection(replace = true, selected = model)
        assertEquals(ProviderEditorCommitResult.SAVED, f.editor.commit(withKey, blank))
        val cleared = f.catalog.read().endpoint(openAi)
        assertEquals("", cleared.key)
        assertFalse(f.catalog.publish(active, listOf(model)) { true })
        assertTrue(f.catalog.publish(cleared, emptyList()) { true })
        assertEquals(setOf("local:model"), f.models.enabledModels.first())
        assertEquals("local:model", f.models.selectedModel.first())
        f.models.restoreSelection(replace = true, custom = setOf("local:model", "independent"))
        f.models.restoreSelection(replace = true, enabled = setOf("independent", "local:model", "gone"))
        f.catalog.reconcileEnabled()
        assertEquals(setOf("independent", "local:model"), f.models.enabledModels.first())
        assertEquals("local:model", f.models.selectedModel.first())
    }

    @Test fun removedBuiltInsKeepTheirCatalogAndCannotReceiveLateResults() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.editor.onboard(WelcomeProvider(openAi), null, "original", null)
        val active = f.catalog.read().endpoint(openAi)
        val models = listOf("$openAi:demo")
        assertTrue(f.catalog.publish(active, models) { true })
        f.list.removeBuiltIn(openAi)
        val hidden = f.catalog.read().endpoint(openAi)
        assertFalse(hidden.listed)
        assertFalse(f.catalog.publish(active, emptyList()) { true })
        assertFalse(f.catalog.publish(hidden, emptyList()) { true })
        assertEquals(models, f.catalog.read().available[openAi])
    }

    @Test fun undecodableCredentialsNeverTriggerAnObserverClearOrAWrite() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.editor.onboard(WelcomeProvider(openAi), null, "original", null)
        val active = f.catalog.read().endpoint(openAi)
        assertTrue(f.catalog.publish(active, listOf("$openAi:model")) { true })
        f.data.edit { it[API_KEYS_JSON] = "fixture:malformed" }
        val corrupted = f.data.data.first()
        assertEquals(null, f.catalog.changes.first())
        assertEquals("", f.catalog.read().endpoint(openAi).key)
        assertTrue(runCatching { f.catalog.publish(active, emptyList()) { true } }.isFailure)
        assertEquals(corrupted, f.data.data.first())
    }

    @Test fun changingKeyMaterialWithTheSameIdDuringDiscoveryInvalidatesOnlyTheNextAttempt() = runTest {
        val f = Fixture(storage(backgroundScope))
        f.editor.onboard(WelcomeProvider(openAi), url, "first", null)
        val before = f.catalog.read().endpoint(openAi)
        val admitted = f.catalog.plan()
        f.catalog.recordAttempt(admitted)
        assertFalse(f.catalog.plan().changed)
        f.editor.onboard(f.catalog.read().welcome(openAi), url, "second", null)
        assertEquals(before.activeId, f.catalog.read().endpoint(openAi).activeId)
        f.catalog.recordAttempt(admitted)
        assertTrue(f.catalog.plan().changed)
        assertEquals(admitted.fingerprint, f.data.data.first()[LAST_MODELS_FETCH_FINGERPRINT])
        assertFalse(admitted.fingerprint.contains(url))
        assertFalse(f.catalog.read().credentials.keys.toString().contains("second"))
        f.catalog.recordAttempt(f.catalog.plan())
        f.models.restoreSelection(replace = true, selected = "unrelated")
        assertFalse(f.catalog.plan().changed)
    }
}

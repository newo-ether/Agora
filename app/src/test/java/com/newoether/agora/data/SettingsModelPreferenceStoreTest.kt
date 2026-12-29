package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsModelPreferenceStoreTest {
    @Test
    fun cacheDefaultsAndIndependentFieldsSurviveRestart() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        assertTrue(ProviderCatalogStore(dataStore, testJson).read().defaults.promptCache)
        assertEquals("1h", ProviderCatalogStore(dataStore, testJson).read().defaults.cacheTtl)
        store.saveAnthropicCacheTtl("5m")
        store.saveAnthropicCacheEnabled(false)
        val restarted = SettingsModelPreferenceStore(dataStore, testJson)
        assertFalse(ProviderCatalogStore(dataStore, testJson).read().defaults.promptCache)
        assertEquals("5m", ProviderCatalogStore(dataStore, testJson).read().defaults.cacheTtl)
        restarted.saveAnthropicCacheEnabled(true)
        assertEquals("5m", ProviderCatalogStore(dataStore, testJson).read().defaults.cacheTtl)
        val before = dataStore.data.first()
        assertTrue(runCatching { restarted.saveAnthropicCacheTtl("invalid") }.isFailure)
        assertEquals(before, dataStore.data.first())
    }
    @Test
    fun customCacheUpdatesUseStableIdentityPreserveOtherFieldsAndNeverRecreateDeletedProviders() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val editor = ProviderEditorStore(dataStore, testJson, ProviderListStore(dataStore, testJson))
        val draft = newProviderEditorDraft("1h").copy(
            name = "Relay",
            protocol = CustomEndpointProtocol.ANTHROPIC,
            baseUrl = "https://relay.example/v1",
        )
        assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft))
        assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft.copy(name = "Other")))
        val original = store.customProviders.first()
        val start = draft.copy(providerId = original.first().providerId)
        val shorter = start.copy(cacheTtl = "5m")
        assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(start, shorter))
        val disabled = shorter.copy(cacheEnabled = false)
        assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(shorter, disabled))
        val saved = store.customProviders.first()
        assertFalse(saved.first().anthropicCacheEnabled)
        assertEquals("5m", saved.first().anthropicCacheTtl)
        assertEquals(original.last(), saved.last())
        val renamed = disabled.copy(name = "Renamed", protocol = CustomEndpointProtocol.OPENAI, cacheEnabled = true)
        assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(disabled, renamed))
        val restarted = SettingsModelPreferenceStore(dataStore, testJson)
        val updated = restarted.customProviders.first().first()
        assertEquals("5m", updated.anthropicCacheTtl)
        assertTrue(updated.anthropicCacheEnabled)
        assertEquals(CustomEndpointProtocol.OPENAI, updated.protocol)
        assertEquals(ProviderEditorCommitResult.FAILED, editor.commit(renamed, renamed.copy(cacheTtl = "invalid")))
        assertEquals(ProviderEditorCommitResult.SAVED, editor.delete(updated))
        val before = dataStore.data.first()
        assertEquals(ProviderEditorCommitResult.MISSING, editor.commit(renamed, renamed.copy(cacheEnabled = false)))
        assertEquals(listOf(original.last()), store.customProviders.first())
        assertEquals(before, dataStore.data.first())
    }

    @Test
    fun providerNameMigrationPreservesExistingPresentationOnceWithoutChangingAliases() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        dataStore.edit {
            it[MODEL_ALIASES_JSON] = testJson.encodeToString(
                mapOf("OpenAI:manual" to "Work", "OpenAI:blank" to "  "),
            )
            it[SELECTED_MODEL] = "OpenAI:automatic"
        }
        val original = dataStore.data.first()
        assertTrue(modelProviderNamesMigration.shouldMigrate(original))
        val migrated = modelProviderNamesMigration.migrate(original)
        assertEquals(original[MODEL_ALIASES_JSON], migrated[MODEL_ALIASES_JSON])
        assertEquals(original[SELECTED_MODEL], migrated[SELECTED_MODEL])
        val store = SettingsModelPreferenceStore(InMemoryPreferencesDataStore(migrated), testJson)
        assertEquals(mapOf("OpenAI:manual" to false), store.modelProviderNames.first())
        assertFalse(modelProviderNamesMigration.shouldMigrate(migrated))
        store.updateModelAlias("OpenAI:manual", "")
        store.updateModelAlias("OpenAI:automatic", "New alias")
        assertEquals(mapOf("OpenAI:manual" to false), store.modelProviderNames.first())
        assertEquals(migrated, modelProviderNamesMigration.migrate(migrated))
    }

    @Test
    fun freshModelsShowProviderEvenWhenCreatedWithAnAlias() = runTest {
        val migrated = modelProviderNamesMigration.migrate(emptyPreferences())
        val dataStore = InMemoryPreferencesDataStore(migrated)
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        store.addCustomModel("Gateway:new", "My alias")
        assertTrue(store.modelProviderNames.first()["Gateway:new"] != false)
        assertFalse(modelProviderNamesMigration.shouldMigrate(dataStore.data.first()))
        assertEquals(mapOf("Gateway:new" to "My alias"), store.modelAliases.first())
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun aliasAndProviderSwitchPublishTogetherAndAliasOnlyUpdatesPreserveTheSwitch() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val observed = mutableListOf<Preferences>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            dataStore.data.toList(observed)
        }
        store.updateModelAlias("OpenAI:model", "Work", showProviderName = false)
        assertEquals(2, observed.size)
        val saved = SettingsModelPreferenceStore(InMemoryPreferencesDataStore(observed.last()), testJson)
        assertEquals(mapOf("OpenAI:model" to "Work"), saved.modelAliases.first())
        assertEquals(mapOf("OpenAI:model" to false), saved.modelProviderNames.first())
        store.updateModelAlias("OpenAI:model", "")
        assertTrue(store.modelAliases.first().isEmpty())
        assertEquals(false, store.modelProviderNames.first()["OpenAI:model"])
        store.updateModelAlias("OpenAI:model", "", showProviderName = true)
        assertEquals(true, store.modelProviderNames.first()["OpenAI:model"])
    }

    @Test
    fun customModelEditorSavesAliasAndProviderChoiceWithCreationAndIdentityChanges() = runTest {
        val store = SettingsModelPreferenceStore(InMemoryPreferencesDataStore(), testJson)
        store.addCustomModel("Gateway:old", "Work", showProviderName = false)
        assertEquals(mapOf("Gateway:old" to false), store.modelProviderNames.first())
        store.replaceCustomModel("Gateway:old", "Gateway:old", "Renamed", showProviderName = true)
        assertEquals(mapOf("Gateway:old" to "Renamed"), store.modelAliases.first())
        assertEquals(mapOf("Gateway:old" to true), store.modelProviderNames.first())
        store.replaceCustomModel("Gateway:old", "Gateway:new", "", showProviderName = false)
        assertEquals(setOf("Gateway:new"), store.customModels.first())
        assertTrue(store.modelAliases.first().isEmpty())
        assertEquals(mapOf("Gateway:new" to false), store.modelProviderNames.first())
    }

    @Test
    fun contextWindowFollowsStableModelIdentityAndExplicitClearRestoresAuto() = runTest {
        val disk = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(disk, testJson)
        store.addCustomModel("Gateway:old", "Work", contextEdit = ModelContextEdit(100_001))
        store.updateModelAlias("Direct:old", "", contextEdit = ModelContextEdit(90_005))
        store.updateModelAlias("Gateway:old", "Same alias")
        store.replaceCustomModel("Gateway:old", "Gateway:new", "Same alias")
        val reloaded = SettingsModelPreferenceStore(disk, testJson)
        assertEquals(
            mapOf("Gateway:new" to 100_001, "Direct:old" to 90_005),
            reloaded.modelContextWindows.first(),
        )
        reloaded.replaceCustomModel("Gateway:new", "Gateway:new", "", contextEdit = ModelContextEdit(null))
        assertEquals(mapOf("Direct:old" to 90_005), store.modelContextWindows.first())
        disk.edit { it.renameProviderModelReferences(testJson, "Direct", "Renamed") }
        assertEquals(mapOf("Renamed:old" to 90_005), store.modelContextWindows.first())
        disk.edit { it.removeProviderDisplayPreferences(testJson, "Renamed") }
        assertTrue(store.modelContextWindows.first().isEmpty())
        store.updateModelAlias("Gateway:new", "", contextEdit = ModelContextEdit(256_000))
        store.replaceCustomModel("Gateway:new", null, "")
        assertTrue(store.modelContextWindows.first().isEmpty())
    }

    @Test
    fun modelContextMergePreservesUnrelatedModelsAndRejectsInvalidValues() = runTest {
        val store = SettingsModelPreferenceStore(InMemoryPreferencesDataStore(), testJson)
        store.saveModelContextWindows(mapOf("OpenAI:a" to 5_000), replace = true)
        store.saveModelContextWindows(mapOf("Relay:a" to 7_000, "bad" to -1), replace = false)
        assertEquals(mapOf("OpenAI:a" to 5_000, "Relay:a" to 7_000), store.modelContextWindows.first())
        store.saveModelContextWindows(mapOf("Relay:b" to 100_000), replace = true)
        assertEquals(mapOf("Relay:b" to 100_000), store.modelContextWindows.first())
    }

    @Test
    fun malformedProviderPreferencesDoNotPartiallySaveAnAlias() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        dataStore.edit {
            it[MODEL_ALIASES_JSON] = "{\"OpenAI:model\":\"Original\"}"
            it[MODEL_PROVIDER_NAMES_JSON] = "malformed"
        }
        val before = dataStore.data.first()
        val result = runCatching { store.updateModelAlias("OpenAI:model", "Changed", false) }
        assertTrue(result.isFailure)
        assertEquals(before, dataStore.data.first())
    }

    @Test
    fun providerPreferencesMergeAndReplacePreserveExplicitFalse() = runTest {
        val store = SettingsModelPreferenceStore(InMemoryPreferencesDataStore(), testJson)
        store.saveModelProviderNames(mapOf("OpenAI:a" to false))
        store.saveModelProviderNames(mapOf("OpenAI:b" to true), replace = false)
        assertEquals(mapOf("OpenAI:a" to false, "OpenAI:b" to true), store.modelProviderNames.first())
        store.saveModelProviderNames(mapOf("OpenAI:b" to false))
        assertEquals(mapOf("OpenAI:b" to false), store.modelProviderNames.first())
        store.saveModelProviderNames(emptyMap())
        assertTrue(store.modelProviderNames.first().isEmpty())
    }

    @Test
    fun providerVisibilityFollowsModelReplacementAndDeletionWithoutChangingAnotherModel() = runTest {
        val store = SettingsModelPreferenceStore(InMemoryPreferencesDataStore(), testJson)
        store.addCustomModel("Gateway:old", "Alias")
        store.saveModelProviderNames(mapOf("Gateway:old" to false, "Other:keep" to false))
        store.replaceCustomModel("Gateway:old", "Gateway:old", "Renamed")
        assertEquals(false, store.modelProviderNames.first()["Gateway:old"])
        store.replaceCustomModel("Gateway:old", "Gateway:new", "")
        assertEquals(mapOf("Gateway:new" to false, "Other:keep" to false), store.modelProviderNames.first())
        store.replaceCustomModel("Gateway:new", null, "")
        assertEquals(mapOf("Other:keep" to false), store.modelProviderNames.first())
        store.addCustomModel("Gateway:new", "Recreated")
        assertTrue(store.modelProviderNames.first()["Gateway:new"] != false)
    }

    @Test
    fun providerVisibilityRemapsLegacyKeysPreservesCanonicalChoicesAndSurvivesRestart() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val id = "custom-provider-00000000-0000-4000-8000-000000000001"
        dataStore.seedCustomProviders(
            listOf(CustomProviderConfig("Relay", id = id, legacyNames = setOf("Relay"))),
        )
        store.saveModelProviderNames(mapOf("Relay:a" to false, "Relay:b" to false, "$id:b" to true))
        store.normalizeCustomProviderIdentities()
        assertEquals(mapOf("$id:a" to false, "$id:b" to true), store.modelProviderNames.first())
        val restarted = SettingsModelPreferenceStore(dataStore, testJson)
        dataStore.seedCustomProviders(listOf(CustomProviderConfig("Renamed", id = id)))
        restarted.normalizeCustomProviderIdentities()
        assertEquals(store.modelProviderNames.first(), restarted.modelProviderNames.first())
        restarted.saveModelProviderNames(mapOf("Other:c" to false), replace = false)
        dataStore.edit { it.removeProviderDisplayPreferences(testJson, id) }
        assertEquals(mapOf("Other:c" to false), restarted.modelProviderNames.first())
    }

    @Test
    fun initializedResetAndLaterAliasRestoreCannotReapplyLegacyMigration() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        store.saveModelProviderNames(emptyMap())
        store.restoreSelection(replace = true, aliases = mapOf("OpenAI:model" to "Imported old alias"))
        assertFalse(modelProviderNamesMigration.shouldMigrate(dataStore.data.first()))
        assertTrue(store.modelProviderNames.first()["OpenAI:model"] != false)
    }

    @Test
    fun localModelIdentityChangesCarryVisibilityAndDeletionRestoresNewModelDefault() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val local = LocalModelCatalog(dataStore, testJson) { error("no files") }
        val model = LocalChatModelConfig(id = "device-model", modelId = "old", alias = "Local alias")
        local.add(model)
        store.saveModelProviderNames(mapOf("Local:old" to false, "OpenAI:keep" to false))
        val new = model.copy(modelId = "new")
        local.update(model, new)
        assertEquals(mapOf("Local:new" to false, "OpenAI:keep" to false), store.modelProviderNames.first())
        local.remove(new)
        assertEquals(mapOf("OpenAI:keep" to false), store.modelProviderNames.first())
    }

    @Test
    fun blankProviderBaseUrlRestoresDefaultByRemovingOverride() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val editor = ProviderEditorStore(dataStore, testJson, ProviderListStore(dataStore, testJson))
        val start = newProviderEditorDraft("1h").copy(name = "Anthropic", protocol = null)
        val changed = start.copy(baseUrl = "https://relay.example/v1")
        assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(start, changed))
        val catalog = ProviderCatalogStore(dataStore, testJson)
        assertEquals(mapOf("Anthropic" to "https://relay.example/v1"), catalog.read().urls)
        assertEquals(ProviderEditorCommitResult.SAVED, editor.commit(changed, changed.copy(baseUrl = "  ")))
        assertTrue(catalog.read().urls.isEmpty())
        assertEquals("{}", dataStore.data.first()[PROVIDER_BASE_URLS])
    }

    @Test
    fun addingCustomModelCommitsSelectionEnablementAndAliasTogether() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)

        store.addCustomModel("Gateway:model", "  Alias  ")

        assertEquals(setOf("Gateway:model"), store.customModels.first())
        assertEquals(setOf("Gateway:model"), store.enabledModels.first())
        assertEquals("Gateway:model", store.selectedModel.first())
        assertEquals(mapOf("Gateway:model" to "Alias"), store.modelAliases.first())
    }

    @Test
    fun replacingCustomModelRemapsEveryModelReferenceAtomically() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        store.addCustomModel("Gateway:old", "Old alias")
        dataStore.edit { preferences ->
            preferences[TITLE_GENERATION_MODEL] = "Gateway:old"
            preferences[CONTEXT_COMPACT_MODEL] = "Gateway:old"
            preferences[IMAGE_TRANSCRIPTION_ENABLED_MODELS] = setOf("Gateway:old")
        }

        store.replaceCustomModel("Gateway:old", "Gateway:new", "New alias")

        val preferences = dataStore.data.first()
        assertFalse("Gateway:old" in store.customModels.first())
        assertEquals(setOf("Gateway:new"), store.customModels.first())
        assertEquals(setOf("Gateway:new"), store.enabledModels.first())
        assertEquals("Gateway:new", store.selectedModel.first())
        assertEquals(mapOf("Gateway:new" to "New alias"), store.modelAliases.first())
        assertEquals("Gateway:new", preferences[TITLE_GENERATION_MODEL])
        assertEquals("Gateway:new", preferences[CONTEXT_COMPACT_MODEL])
        assertEquals(
            setOf("Gateway:new"),
            preferences[IMAGE_TRANSCRIPTION_ENABLED_MODELS],
        )
    }

    @Test
    fun invalidatingModelCachesClearsDerivedModelsEndpointsAndFingerprint() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        dataStore.seedCatalog("Anthropic", listOf("claude"))
        val endpoint = CustomEndpointResolution(
            protocol = CustomEndpointProtocol.OPENAI,
            configuredBaseUrl = "https://gateway.example",
            effectiveBaseUrl = "https://gateway.example/v1",
        )
        dataStore.edit { it[CUSTOM_ENDPOINT_RESOLUTIONS_JSON] = testJson.encodeToString(mapOf("Gateway" to endpoint)) }
        dataStore.edit { it[LAST_MODELS_FETCH_FINGERPRINT] = "fingerprint" }

        store.invalidatePortableModelCaches()

        assertTrue(store.availableModels.first().isEmpty())
        assertTrue(CUSTOM_ENDPOINT_RESOLUTIONS_JSON !in dataStore.data.first())
        assertTrue(LAST_MODELS_FETCH_FINGERPRINT !in dataStore.data.first())
    }

    @Test
    fun legacyProviderIdentityAndEveryDataStoreModelReferenceMigrateAtomically() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        dataStore.edit { preferences ->
            preferences[CUSTOM_PROVIDERS_JSON] = testJson.encodeToString(
                listOf(CustomProviderConfig("Relay X")),
            )
            preferences[CUSTOM_MODELS] = setOf("Relay X:custom")
            preferences[ENABLED_MODELS] = setOf("Relay X:catalog", "OpenAI:gpt-5")
            preferences[SELECTED_MODEL] = "Relay X:catalog"
            preferences[TITLE_GENERATION_MODEL] = "Relay X:catalog"
            preferences[CONTEXT_COMPACT_MODEL] = "Relay X:custom"
            preferences[IMAGE_TRANSCRIPTION_MODEL] = "Relay X:catalog"
            preferences[IMAGE_TRANSCRIPTION_ENABLED_MODELS] = setOf("Relay X:catalog")
            preferences[MODEL_ALIASES_JSON] = testJson.encodeToString(
                mapOf("Relay X:catalog" to "Alias"),
            )
            preferences[AVAILABLE_MODELS_JSON] = testJson.encodeToString(
                mapOf("Relay X" to listOf("Relay X:catalog")),
            )
            preferences[PROVIDER_BASE_URLS] = testJson.encodeToString(
                mapOf("Relay X" to "https://relay.invalid"),
            )
        }

        val migrations = store.normalizeCustomProviderIdentities()
        val provider = store.customProviders.first().single()
        val prefix = "${provider.id}:"

        assertTrue(CustomProviderIdentityPolicy.isStableId(provider.id))
        assertEquals(setOf("Relay X"), provider.legacyNames)
        assertEquals(
            listOf(CustomProviderIdentityMigration("Relay X", provider.id)),
            migrations,
        )
        assertEquals(setOf(prefix + "custom"), store.customModels.first())
        assertEquals(setOf(prefix + "catalog", "OpenAI:gpt-5"), store.enabledModels.first())
        assertEquals(prefix + "catalog", store.selectedModel.first())
        assertEquals(mapOf(prefix + "catalog" to "Alias"), store.modelAliases.first())
        assertEquals(
            mapOf("Relay X" to listOf(prefix + "catalog")),
            store.availableModels.first(),
        )
        assertEquals(
            mapOf("Relay X" to "https://relay.invalid"),
            ProviderCatalogStore(dataStore, testJson).read().urls,
        )

        store.clearLegacyCustomProviderNames(migrations)
        assertTrue(store.customProviders.first().single().legacyNames.isEmpty())
        assertEquals(emptyList<CustomProviderIdentityMigration>(), store.normalizeCustomProviderIdentities())
    }

    @Test
    fun staleLegacyProviderWriteCannotForkModelAliasesOntoANewIdentity() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        dataStore.edit { preferences ->
            preferences[CUSTOM_PROVIDERS_JSON] = testJson.encodeToString(
                listOf(CustomProviderConfig("Relay X")),
            )
            preferences[MODEL_ALIASES_JSON] = testJson.encodeToString(
                mapOf("Relay X:model" to "My Alias"),
            )
        }

        store.normalizeCustomProviderIdentities()
        val firstId = store.customProviders.first().single().id
        dataStore.seedCustomProviders(listOf(CustomProviderConfig("Relay X")))
        store.normalizeCustomProviderIdentities()

        assertEquals(firstId, store.customProviders.first().single().id)
        assertEquals(mapOf("$firstId:model" to "My Alias"), store.modelAliases.first())
    }

    @Test
    fun orphanedAliasFromIntermediateIdentityBuildMovesToItsUniqueCurrentProvider() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val orphanId = "custom-provider-00000000-0000-4000-8000-000000000001"
        val currentId = "custom-provider-00000000-0000-4000-8000-000000000002"
        dataStore.edit { preferences ->
            preferences[CUSTOM_PROVIDERS_JSON] = testJson.encodeToString(
                listOf(CustomProviderConfig(name = "Relay X", id = currentId)),
            )
            preferences[ENABLED_MODELS] = setOf("$currentId:model")
            preferences[MODEL_ALIASES_JSON] = testJson.encodeToString(
                mapOf("$orphanId:model" to "My Alias"),
            )
        }

        store.normalizeCustomProviderIdentities()

        assertEquals(mapOf("$currentId:model" to "My Alias"), store.modelAliases.first())
    }

    @Test
    fun stableProviderWithoutLegacyNamesHasNoPendingMigration() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000002"
        dataStore.edit { preferences ->
            preferences[CUSTOM_PROVIDERS_JSON] = testJson.encodeToString(
                listOf(CustomProviderConfig(name = "Relay X", id = providerId)),
            )
            preferences[ENABLED_MODELS] = setOf("$providerId:model")
            preferences[MODEL_ALIASES_JSON] = testJson.encodeToString(
                mapOf("Relay X:model" to "My Alias"),
            )
        }

        val migrations = store.normalizeCustomProviderIdentities()

        assertEquals(mapOf("Relay X:model" to "My Alias"), store.modelAliases.first())
        assertEquals(emptyList<CustomProviderIdentityMigration>(), migrations)
    }

    @Test
    fun localCatalogSynchronizationCannotOverwriteOrDeleteUnrelatedAliases() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000002"
        store.restoreSelection(replace = true, aliases = mapOf(
                "$providerId:model" to "Custom alias",
                "Local:old" to "Old local alias",
            ),
        )

        val local = LocalModelCatalog(dataStore, testJson) { error("no files") }
        local.add(LocalChatModelConfig(modelId = "new", alias = "New local alias"))
        local.reconcile()

        assertEquals(
            mapOf(
                "$providerId:model" to "Custom alias",
                "Local:old" to "Old local alias",
                "Local:new" to "New local alias",
            ),
            store.modelAliases.first(),
        )
    }

    @Test
    fun aliasMutationReadsLatestDurableMapInsteadOfReplacingItWithAStaleSnapshot() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000002"
        store.restoreSelection(replace = true, aliases = mapOf("$providerId:model" to "Preserved"))

        store.updateModelAlias("OpenAI:gpt-5", "Work")

        assertEquals(
            mapOf(
                "$providerId:model" to "Preserved",
                "OpenAI:gpt-5" to "Work",
            ),
            store.modelAliases.first(),
        )
    }

    @Test
    fun renamingAProviderMovesItsCatalogAndRemapsNameKeyedModelReferences() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(dataStore, testJson)
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000002"
        dataStore.edit { preferences ->
            preferences[AVAILABLE_MODELS_JSON] =
                testJson.encodeToString(mapOf("Relay" to listOf("a", "b")))
            preferences[ENABLED_MODELS] = setOf("Relay:a", "$providerId:c", "OpenAI:gpt-5")
            preferences[SELECTED_MODEL] = "Relay:b"
            preferences[MODEL_ALIASES_JSON] = testJson.encodeToString(mapOf("Relay:a" to "Work"))
        }

        dataStore.edit { it.renameProviderModelReferences(testJson, "Relay", "Relay 2") }

        val catalog = store.availableModels.first()
        assertEquals(listOf("a", "b"), catalog["Relay 2"])
        assertFalse(catalog.containsKey("Relay"))
        // A custom Provider's stable-ID references keep working; only name-keyed ones move.
        assertEquals(setOf("Relay 2:a", "$providerId:c", "OpenAI:gpt-5"), store.enabledModels.first())
        assertEquals("Relay 2:b", store.selectedModel.first())
        assertEquals(mapOf("Relay 2:a" to "Work"), store.modelAliases.first())
    }

    @Test
    fun freshInstallCustomAliasSurvivesStartupSynchronizationRenameAndRestartNormalization() =
        runTest {
            val dataStore = InMemoryPreferencesDataStore()
            val store = SettingsModelPreferenceStore(dataStore, testJson)
            val providerId = "custom-provider-00000000-0000-4000-8000-000000000002"
            dataStore.seedCustomProviders(
                listOf(CustomProviderConfig(name = "Relay X", id = providerId)),
            )
            store.addCustomModel("$providerId:model", "My alias")

            val local = LocalModelCatalog(dataStore, testJson) { error("no files") }
            local.add(LocalChatModelConfig(modelId = "device", alias = "On device"))
            local.reconcile()
            store.normalizeCustomProviderIdentities()
            dataStore.seedCustomProviders(
                listOf(CustomProviderConfig(name = "Renamed relay", id = providerId)),
            )
            store.normalizeCustomProviderIdentities()

            assertEquals(
                mapOf(
                    "$providerId:model" to "My alias",
                    "Local:device" to "On device",
                ),
                store.modelAliases.first(),
            )
        }

    @Test
    fun staleModelFormsCannotRecreateDeletedMetadataOrCollapseTwoExistingModels() = runTest {
        val store = SettingsModelPreferenceStore(InMemoryPreferencesDataStore(), testJson)
        store.addCustomModel("Relay:one", "One")
        store.addCustomModel("Relay:two", "Two")
        store.replaceCustomModel("Relay:one", "Relay:two", "Lost")
        assertEquals(setOf("Relay:one", "Relay:two"), store.customModels.first())
        store.replaceCustomModel("Relay:one", null, "")
        store.replaceCustomModel("Relay:one", "Relay:one", "Ghost", false, ModelContextEdit(9000))
        assertEquals(mapOf("Relay:two" to "Two"), store.modelAliases.first())
        assertTrue("Relay:one" !in store.modelProviderNames.first())
        assertTrue(store.modelContextWindows.first().isEmpty())
    }

    @Test
    fun unreadableAliasMapCannotBeOverwrittenByAddOrRename() = runTest {
        val disk = InMemoryPreferencesDataStore()
        val store = SettingsModelPreferenceStore(disk, testJson)
        store.addCustomModel("Relay:one", "One")
        disk.edit { it[MODEL_ALIASES_JSON] = "{broken" }
        store.replaceCustomModel("Relay:one", "Relay:two", "")
        store.addCustomModel("Relay:three", "Three")
        assertEquals("{broken", disk.data.first()[MODEL_ALIASES_JSON])
        assertEquals(setOf("Relay:one"), store.customModels.first())
    }

    private class InMemoryPreferencesDataStore(
        initial: Preferences = emptyPreferences(),
    ) : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(initial)

        override val data: Flow<Preferences> = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences = mutex.withLock {
            transform(state.value).also { state.value = it }
        }
    }

    private companion object {
        val testJson = Json { ignoreUnknownKeys = true }
    }
}

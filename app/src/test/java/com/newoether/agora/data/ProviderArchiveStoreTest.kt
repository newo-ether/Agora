package com.newoether.agora.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.Constants
import com.newoether.agora.util.SecretCrypto
import io.mockk.every
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** No provider is instantiated. FileSettings uses an isolated DataStore and synthetic credentials. */
class ProviderArchiveStoreTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val openAi = Constants.PROVIDER_OPENAI
    private val other = Constants.PROVIDER_ANTHROPIC
    private val oldUrl = "https://old.invalid/v1"
    private val newUrl = "https://new.invalid/v1"
    private val relay = CustomProviderConfig("Relay", id = CustomProviderIdentityPolicy.newId())

    private fun key(provider: String, id: String = "id", value: String = "old-secret") =
        ApiKeyEntry(id, "Test", value, provider)

    private fun archive(
        routes: Map<String, String>,
        custom: List<CustomProviderConfig> = emptyList(),
    ) = json.parseToJsonElement(
        """{"providerBaseUrls":${json.encodeToString(routes)},"customProviders":${json.encodeToString(custom)}}""",
    ).jsonObject

    private fun secrets(vararg entries: ApiKeyEntry) = NativeBackupSecrets(
        apiKeys = entries.toList(),
        activeApiKeyIds = entries.associate { it.provider to it.id },
    )

    private suspend fun Context.seed(
        keys: NativeBackupSecrets = secrets(key(openAi)),
        routes: Map<String, String> = mapOf(openAi to oldUrl),
        custom: List<CustomProviderConfig> = emptyList(),
    ) {
        dataStore.edit {
            it[CUSTOM_PROVIDERS_JSON] = json.encodeToString(custom)
            it[PROVIDER_BASE_URLS] = json.encodeToString(routes)
            it[API_KEYS_JSON] = json.encodeToString(keys.apiKeys)
            it[ACTIVE_API_KEY_IDS_JSON] = json.encodeToString(keys.activeApiKeyIds)
        }
    }

    private suspend fun SettingsManager.restore(
        obj: JsonObject, replace: Boolean, imported: NativeBackupSecrets? = null, replaceKeys: Boolean = false,
    ) = PortableSettingsArchive.restoreFromJsonObject(
        obj, this, replace, false, null, imported?.let { ProviderKeyImport(it, replaceKeys) },
    ) { it }

    @Test fun separatedEntriesUseOneCaptureEvenIfEveryProviderFieldChangesBetweenWrites() = runTest {
        withFileSettings { manager, context ->
            context.seed(secrets(key(relay.name)), mapOf(relay.name to oldUrl), listOf(relay))
            val snapshot = manager.providerCatalog.archive.capture()
            val structural = PortableSettingsArchive.toJsonObject(manager, false, providerSnapshot = snapshot.settings)
            context.seed(secrets(key(openAi, "next", "new-secret")), mapOf(openAi to newUrl))
            val archived = NativeBackupSecretsPolicy.capture(manager, providerCredentials = snapshot.credentials)
            assertEquals(listOf(key(relay.name)), archived.apiKeys)
            assertEquals(mapOf(relay.name to "id"), archived.activeApiKeyIds)
            assertEquals(oldUrl, structural.getValue("providerBaseUrls").jsonObject[relay.name].toString().trim('"'))
            assertTrue(structural.getValue("customProviders").toString().contains(relay.id))
            assertFalse(structural.toString().contains("old-secret"))
            assertFalse(structural.toString().contains("new-secret"))
            assertFalse(snapshot.toString().contains("old-secret"))
        }
    }

    @Test fun combinedReplacementExposesOnlyCompletePairsIncludingDuringPortableReset() = runTest {
        withFileSettings { _, context ->
            context.seed()
            val store = context.dataStore
            val commits = mutableListOf<Pair<String?, String?>>()
            val observing = object : DataStore<Preferences> by store {
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                    store.updateData(transform).also { prefs ->
                        val saved = prefs.providerConnections(json, strict = true)
                        commits += saved.urls[openAi] to saved.credentials.activeKey(openAi)
                    }
            }
            every { context.dataStore } returns observing
            val manager = SettingsManager(context)
            val incoming = secrets(key(openAi, "second", "new-secret"))
            manager.restore(archive(mapOf(openAi to newUrl)), true, incoming, true)
            assertTrue(commits.size > 1)
            assertTrue(commits.all { it == (newUrl to "new-secret") })
            val revision = store.data.first()[PROVIDER_CREDENTIAL_REVISION]
            assertNotNull(revision)
            NativeBackupSecretsPolicy.restore(incoming, manager, true, providersHandledBySettings = true)
            assertEquals(revision, store.data.first()[PROVIDER_CREDENTIAL_REVISION])
            assertEquals(incoming.apiKeys, manager.providerCatalog.read().credentials.keys)
        }
    }

    @Test fun settingsAloneAndKeyMergeKeepLocalSecretsBoundIncludingWhenAnOverrideIsOmitted() = runTest {
        withFileSettings { manager, context ->
            val local = secrets(key(openAi), key(relay.name, "r"))
            context.seed(local, mapOf(openAi to oldUrl, relay.name to oldUrl, other to oldUrl), listOf(relay))
            val imported = archive(mapOf(openAi to newUrl, relay.name to newUrl), listOf(relay))
            for (replace in listOf(false, true)) {
                val warnings = manager.restore(imported, replace, secrets(key(openAi, "next", "new-secret")))
                assertTrue(warnings.any { "kept 2" in it })
                assertTrue(warnings.any { "ignored 1" in it })
                assertEquals(oldUrl, manager.providerCatalog.read().urls[openAi])
                assertEquals(oldUrl, manager.providerCatalog.read().urls[relay.name])
                assertEquals(local.apiKeys, manager.providerCatalog.read().credentials.keys)
            }
            manager.restore(JsonObject(emptyMap()), true)
            val saved = manager.providerCatalog.read()
            assertEquals(mapOf(openAi to oldUrl, relay.name to oldUrl), saved.urls)
            assertEquals(listOf(relay), saved.custom)
            assertEquals(local.activeApiKeyIds, saved.credentials.activeIds)
            manager.restore(JsonObject(emptyMap()), true, NativeBackupSecrets(), true)
            val cleared = manager.providerCatalog.read()
            assertTrue(cleared.custom.isEmpty())
            assertTrue(cleared.urls.isEmpty())
            assertEquals(ProviderCredentials(), cleared.credentials)
        }
    }

    @Test fun secretsOnlyCheckArchiveAddressAndStableIdentityWhenAvailableButAllowLegacyKeyOnlyFiles() = runTest {
        withFileSettings { manager, context ->
            context.seed(secrets(key(relay.name)), mapOf(relay.name to oldUrl), listOf(relay))
            val incoming = secrets(key(relay.name, value = "next-secret"))
            val otherIdentity = relay.copy(id = CustomProviderIdentityPolicy.newId())
            for (obj in listOf(
                archive(mapOf(relay.name to newUrl), listOf(relay)),
                archive(mapOf(relay.name to "$oldUrl/other"), listOf(relay)),
                archive(mapOf(relay.name to oldUrl), listOf(otherIdentity)),
            )) {
                val warnings = NativeBackupSecretsPolicy.restore(incoming, manager, true, archiveSettings = obj)
                assertTrue(warnings.any { "ignored 1 provider" in it })
                assertEquals("old-secret", manager.providerCatalog.read().credentials.activeKey(relay.name))
                assertEquals(oldUrl, manager.providerCatalog.read().urls[relay.name])
            }
            NativeBackupSecretsPolicy.restore(incoming, manager, false)
            assertEquals("next-secret", manager.providerCatalog.read().credentials.activeKey(relay.name))
        }
    }

    @Test fun stableCustomRenameRemapsUrlAndActiveKeyTogether() = runTest {
        withFileSettings { manager, context ->
            context.seed(secrets(), mapOf(relay.name to oldUrl), listOf(relay))
            val renamed = relay.copy(name = "Renamed")
            val archived = archive(mapOf(renamed.name to newUrl), listOf(renamed))
            manager.restore(archived, false, secrets(key(renamed.name)))
            val restored = manager.providerCatalog.read()
            assertEquals(relay.name, restored.custom.single().name)
            assertEquals(mapOf(relay.name to newUrl), restored.urls)
            assertEquals(relay.name, restored.credentials.keys.single().provider)
            assertEquals("old-secret", restored.credentials.activeKey(relay.name))
        }
    }

    @Test fun collidingIdsCannotReplaceAnotherProviderOrSelectAnExistingKeyViaAnUnrelatedPointer() = runTest {
        withFileSettings { manager, context ->
            context.seed()
            val incoming = secrets(key(other, value = "second")).copy(
                activeApiKeyIds = mapOf(other to "id", openAi to "id"),
            )
            val warnings = NativeBackupSecretsPolicy.restore(incoming, manager, false)
            val result = manager.providerCatalog.read().credentials
            assertEquals(2, result.keys.map { it.id }.distinct().size)
            assertEquals("old-secret", result.activeKey(openAi))
            assertEquals("second", result.activeKey(other))
            assertTrue(warnings.any { "ignored 1 active" in it })
            assertFalse(warnings.toString().contains("second"))
        }
    }

    @Test fun semanticDeduplicationCannotPointAtANewerValueWrittenLaterInTheArchive() = runTest {
        withFileSettings { manager, context ->
            for (reverse in listOf(false, true)) {
                context.seed()
                val first = key(openAi, "alias")
                val changed = key(openAi, value = "changed")
                val incoming = secrets(first, changed).copy(
                    apiKeys = if (reverse) listOf(changed, first) else listOf(first, changed),
                    activeApiKeyIds = mapOf(openAi to first.id),
                )
                NativeBackupSecretsPolicy.restore(incoming, manager, false)
                val result = manager.providerCatalog.read().credentials
                assertEquals("old-secret", result.activeKey(openAi))
                assertEquals("changed", result.keys.single { it.id == changed.id }.key)
            }
        }
    }

    @Test fun unknownAndAccountRecordsCannotCreateProviderBindings() = runTest {
        withFileSettings { manager, context ->
            context.seed()
            val names = listOf(
                "Unknown", Constants.PROVIDER_LOCAL, Constants.PROVIDER_CHATGPT,
                Constants.PROVIDER_DEEPSEEK_ACCOUNT, Constants.PROVIDER_OPENCODE_ACCOUNT,
            )
            val incoming = secrets(*names.map { key(it) }.toTypedArray())
            val warnings = manager.restore(archive(names.associateWith { newUrl }), false, incoming)
            val result = manager.providerCatalog.read()
            assertEquals(listOf(key(openAi)), result.credentials.keys)
            assertEquals(mapOf(openAi to oldUrl), result.urls)
            assertTrue(warnings.any { "ignored 5 provider credential" in it })
            assertTrue(warnings.any { "ignored 5 provider address" in it })
        }
    }

    @Test fun unreadableSourceAndFailedEncryptionRollbackEveryProviderFieldWithoutLeakingInput() = runTest {
        withFileSettings { manager, context ->
            context.seed()
            val archive = archive(mapOf(openAi to newUrl))
            val next = key(openAi, value = "new-secret")
            val previous = context.dataStore.data.first()
            val duplicate = runCatching { manager.restore(archive, true, secrets(next, next), true) }
            assertTrue(duplicate.exceptionOrNull() is IllegalArgumentException)
            assertEquals(previous, context.dataStore.data.first())
            val bad = json.parseToJsonElement("""{"providerBaseUrls":"sensitive-data"}""").jsonObject
            val malformed = runCatching { manager.restore(bad, true) }
            assertFalse(malformed.exceptionOrNull()!!.message.orEmpty().contains("sensitive-data"))
            assertEquals(previous, context.dataStore.data.first())
            every { SecretCrypto.encrypt(any()) } throws IllegalStateException("unavailable")
            val failed = runCatching { manager.restore(archive, true, secrets(next), true) }
            assertTrue(failed.isFailure)
            assertEquals(previous, context.dataStore.data.first())
            context.dataStore.edit { it[API_KEYS_JSON] = "malformed-secret" }
            val damaged = context.dataStore.data.first()
            val capture = runCatching { manager.providerCatalog.archive.capture() }
            assertFalse(capture.exceptionOrNull()!!.message.orEmpty().contains("malformed-secret"))
            assertTrue(runCatching { manager.restore(archive, true, secrets(next), true) }.isFailure)
            assertEquals(damaged, context.dataStore.data.first())
        }
    }

    @Test fun settingsOnlyExportAvoidsOpeningStoredSecretsExceptForLegacyMembership() = runTest {
        withFileSettings { manager, context ->
            context.seed()
            val archive = manager.providerCatalog.archive
            assertTrue(openAi in archive.captureSettings().listed)
            val legacy = context.dataStore.data.first().providerConnections(json, strict = true, includeCredentials = false)
            assertEquals(ProviderCredentials(), legacy.credentials)
            context.dataStore.edit {
                it[PROVIDER_LIST_JSON] = json.encodeToString(listOf(openAi))
                it[API_KEYS_JSON] = "sealed"
                it[ACTIVE_API_KEY_IDS_JSON] = "damaged"
            }
            every { SecretCrypto.decrypt("sealed") } throws AssertionError("Unexpected secret read")
            val payload = PortableSettingsArchive.toJsonObject(manager, false)
            assertTrue(payload.getValue("providerList").toString().contains(openAi))
            assertFalse(payload.toString().contains("sealed"))
        }
    }

    @Test fun inactiveKeyCannotBeSelectedByADanglingLocalReference() = runTest {
        withFileSettings { manager, context ->
            val dangling = secrets().copy(activeApiKeyIds = mapOf(openAi to "id"))
            context.seed(dangling)
            val inactive = secrets(key(openAi)).copy(activeApiKeyIds = emptyMap())
            NativeBackupSecretsPolicy.restore(inactive, manager, false)
            val restored = manager.providerCatalog.read().credentials
            assertEquals(listOf(key(openAi)), restored.keys)
            assertNull(restored.activeKey(openAi))
            assertFalse(openAi in restored.activeIds)
        }
    }

    @Test fun swappedCustomNamesCannotDisplaceOneOfTwoCredentialOwnersDuringSettingsOnlyReplacement() = runTest {
        withFileSettings { manager, context ->
            val second = CustomProviderConfig("Second", id = CustomProviderIdentityPolicy.newId())
            val local = secrets(key(relay.name), key(second.name, "two", "second-secret"))
            val urls = mapOf(relay.name to oldUrl, second.name to newUrl)
            context.seed(local, urls, listOf(relay, second))
            val swapped = listOf(relay.copy(name = second.name), second.copy(name = relay.name))
            val archive = archive(mapOf(relay.name to newUrl, second.name to oldUrl), swapped)
            val warnings = manager.restore(archive, true)
            assertTrue(warnings.any { "kept 2" in it })
            val result = manager.providerCatalog.read()
            assertEquals(listOf(relay, second), result.custom)
            assertEquals(urls, result.urls)
            assertEquals(local.apiKeys, result.credentials.keys)
            assertEquals(local.activeApiKeyIds, result.credentials.activeIds)
        }
    }

    @Test fun unrelatedMergeDoesNotAttemptToReadOrRepairDamagedKeys() = runTest {
        withFileSettings { manager, context ->
            context.dataStore.edit { it[API_KEYS_JSON] = "unreadable" }
            val settings = json.parseToJsonElement("""{"anthropicCacheTtl":"5m"}""").jsonObject
            manager.restore(settings, false)
            val current = context.dataStore.data.first()
            assertEquals("5m", current[ANTHROPIC_CACHE_TTL])
            assertEquals("unreadable", current[API_KEYS_JSON])
        }
    }
}

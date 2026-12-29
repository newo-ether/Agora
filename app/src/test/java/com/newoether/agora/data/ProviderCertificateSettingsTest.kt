package com.newoether.agora.data

import com.newoether.agora.viewmodel.ProviderDirectory
import com.newoether.agora.util.Constants
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test

class ProviderCertificateSettingsTest {
    private val url = "https://Gateway.Example:8443/v1"
    private val host = "gateway.example"

    @Test
    fun legacyGrantNeverExpandsToGlobalPermissionAndAnExplicitChoicePersists() = runTest {
        withFileSettings { manager, context ->
            context.dataStore.edit { it[PROVIDER_USER_CA_HOSTS] = """{"builtin:OpenAI":"gateway.example"}""" }
            manager.context.dataStore.seedAddress(Constants.PROVIDER_OPENAI, url)
            assertFalse(manager.providerCatalog.trustUserCertificates.first())
            assertTrue(manager.providerCatalog.read().approvals.isEmpty())
            manager.providerCatalog.saveTrustUserCertificates(true)
            val restored = SettingsManager(context)
            assertTrue(restored.providerCatalog.trustUserCertificates.first())
            assertNull(context.dataStore.data.first()[PROVIDER_USER_CA_HOSTS])
            val grants = restored.providerCatalog.read().approvals
            assertEquals(host, grants[Constants.PROVIDER_OPENAI]?.host)
            assertEquals("api.deepseek.com", grants[Constants.PROVIDER_DEEPSEEK]?.host)
            assertEquals("api.anthropic.com", grants[Constants.PROVIDER_ANTHROPIC]?.host)
            assertFalse(Constants.PROVIDER_CHATGPT in grants)
            assertFalse(Constants.PROVIDER_DEEPSEEK_ACCOUNT in grants)
            assertFalse(Constants.PROVIDER_OPENCODE_ACCOUNT in grants)
            for (other in listOf("http://gateway.example", "https://gateway.example@wrong.example", "gateway.example")) {
                assertNull(providerHttpsHost(other))
                manager.context.dataStore.seedAddress(Constants.PROVIDER_OPENAI, other)
                assertFalse(Constants.PROVIDER_OPENAI in manager.providerCatalog.read().approvals)
            }
        }
    }

    @Test
    fun sharedHostFollowsGlobalChoiceButHostChangesRevokeAnAdmittedRequest() = runTest {
        withFileSettings { manager, _ ->
            val draft = newProviderEditorDraft("1h").copy(name = "First", baseUrl = url)
            val editor = manager.providerEditorStore
            assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft))
            manager.providerCatalog.saveTrustUserCertificates(true)
            assertEquals(ProviderEditorCommitResult.SAVED, editor.create(draft.copy(name = "Second")))
            val grants = MutableStateFlow(manager.providerCatalog.read().approvals)
            suspend fun directory() = ProviderDirectory(manager.providerCatalog.read(), emptyMap(), grants)
            val approved = requireNotNull(directory().userCaFor("First"))
            val other = requireNotNull(directory().userCaFor("Second"))
            assertTrue(approved.permits(true, host))
            assertFalse(approved.permits(false, host))
            assertFalse(approved.permits(true, "sub.$host"))
            assertFalse(approved.permits(true, "$host.evil"))
            manager.context.dataStore.seedAddress("First", "https://other.example")
            grants.value = manager.providerCatalog.read().approvals
            assertFalse(approved.permits(true, host))
            assertTrue(requireNotNull(directory().userCaFor("First")).permits(true, "other.example"))
            assertTrue(other.permits(true, host))
            manager.providerCatalog.saveTrustUserCertificates(false)
            grants.value = manager.providerCatalog.read().approvals
            assertFalse(other.permits(true, host))
            assertTrue(grants.value.isEmpty())
        }
    }

    @Test
    fun portableDataCannotExportOrEnableTrust() = runTest {
        withFileSettings { manager, _ ->
            manager.providerCatalog.saveTrustUserCertificates(true)
            val archive = PortableSettingsArchive.toJsonObject(manager, false)
            assertFalse(archive.containsKey(TRUST_USER_CERTIFICATES.name))
            assertFalse(archive.containsKey(PROVIDER_USER_CA_HOSTS.name))
            val untrusted = Json.parseToJsonElement("""{"trust_user_certificates":true,"trustUserCertificates":true,
                "provider_user_ca_hosts":{"builtin:OpenAI":"gateway.example"}}""")
            val imported = JsonObject(archive + (untrusted as JsonObject))
            PortableSettingsArchive.restoreFromJsonObject(imported, manager, true, false, null) { it }
            assertTrue(manager.providerCatalog.read().approvals.isEmpty())
            assertFalse(manager.providerCatalog.trustUserCertificates.first())
        }
    }
}

package com.newoether.agora.viewmodel
import com.newoether.agora.data.repository.renameConfiguredProviderModelReferences

import com.newoether.agora.api.LlmProvider
import com.newoether.agora.api.OAuthBackedProvider
import com.newoether.agora.api.OAuthLogin
import com.newoether.agora.api.OAuthTokenSource
import com.newoether.agora.api.local.LocalProvider
import com.newoether.agora.util.Constants
import com.newoether.agora.data.ProviderCredentials
import com.newoether.agora.data.ProviderCatalogStore
import com.newoether.agora.data.SettingsModelPreferenceStore
import com.newoether.agora.data.ProviderListStore
import com.newoether.agora.data.repository.ProviderStartup
import com.newoether.agora.data.ProviderConnections
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.CustomProviderIdentityMigration
import com.newoether.agora.data.CustomProviderIdentityPolicy
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.SettingsRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ProviderRegistryLifecycleTest {
    @Test
    fun awaitInitialSyncStartsOrderedLifecycleAndRepeatedStartsAreIdempotent() = runTest {
        val fixture = Fixture(this)
        val loadGate = CompletableDeferred<Unit>()
        val migration = CustomProviderIdentityMigration("Relay X", fixture.providerId)
        coEvery { fixture.models.normalizeCustomProviderIdentities() } answers {
            fixture.events += "normalize"
            listOf(migration)
        }
        coEvery {
            fixture.conversations.renameConfiguredProviderModelReferences("Relay X", fixture.providerId)
        } answers {
            fixture.events += "migrate"
        }
        coEvery { fixture.models.clearLegacyCustomProviderNames(listOf(migration)) } answers {
            fixture.events += "clear"
        }
        coEvery { fixture.settings.awaitInitialLoad() } coAnswers {
            fixture.events += "settings-wait"
            loadGate.await()
            fixture.events += "settings-ready"
        }

        val waiting = async {
            fixture.registry.awaitInitialSync()
            fixture.events += "ready"
        }
        runCurrent()

        assertEquals(
            listOf("normalize", "migrate", "clear", "settings-wait"),
            fixture.events,
        )
        assertNull(fixture.registry.getInstanceOrNull("Relay X"))

        fixture.registry.ensureStarted()
        fixture.registry.ensureStarted()
        loadGate.complete(Unit)
        runCurrent()
        waiting.await()

        assertEquals(
            listOf(
                "normalize",
                "migrate",
                "clear",
                "settings-wait",
                "settings-ready",
                "base-urls",
                "ready",
            ),
            fixture.events,
        )
        assertNotNull(fixture.registry.getInstanceOrNull("Relay X"))
        coVerify(exactly = 1) { fixture.models.normalizeCustomProviderIdentities() }
        fixture.close()
    }

    @Test
    fun failedRoomMigrationClearsOnlyCompletedMarkersAndNeverPublishesLiveMap() = runTest {
        val fixture = Fixture(this, aliases = listOf("Relay A", "Relay B"))
        val first = CustomProviderIdentityMigration("Relay A", fixture.providerId)
        val second = CustomProviderIdentityMigration("Relay B", fixture.secondProviderId)
        var cleared = emptyList<CustomProviderIdentityMigration>()
        coEvery { fixture.models.normalizeCustomProviderIdentities() } returns listOf(first, second)
        coEvery {
            fixture.conversations.renameConfiguredProviderModelReferences("Relay A", fixture.providerId)
        } just Runs
        coEvery {
            fixture.conversations.renameConfiguredProviderModelReferences("Relay B", fixture.secondProviderId)
        } throws IllegalStateException("room migration failed")
        coEvery { fixture.models.clearLegacyCustomProviderNames(any()) } answers {
            cleared = firstArg()
        }

        val result = async { runCatching { fixture.registry.awaitInitialSync() } }
        runCurrent()

        assertEquals("room migration failed", result.await().exceptionOrNull()?.message)
        assertEquals(listOf(first), cleared)
        assertNull(fixture.registry.getInstanceOrNull("Relay A"))
        assertNull(fixture.registry.getInstanceOrNull("Relay B"))
        coVerify(exactly = 0) { fixture.settings.awaitInitialLoad() }
        assertFalse("base-urls" in fixture.events)
        assertTrue(fixture.uncaught.any { it.message == "room migration failed" })
        fixture.close()
    }

    @Test fun cancellationDuringMigrationStopsBeforeTheNextProviderOrMarkerCleanup() = runTest {
        val f = Fixture(this, aliases = listOf("Relay A", "Relay B"))
        val pending = listOf(
            CustomProviderIdentityMigration("Relay A", f.providerId),
            CustomProviderIdentityMigration("Relay B", f.secondProviderId),
        )
        val dao = mockk<com.newoether.agora.data.local.ChatDao>()
        every { f.conversations.chatDao } returns dao
        coEvery { f.models.normalizeCustomProviderIdentities() } returns pending
        coEvery {
            dao.renameConfiguredProviderModelReferences("Relay A", f.providerId)
        } throws kotlinx.coroutines.CancellationException("owner ended")
        coEvery {
            dao.renameConfiguredProviderModelReferences("Relay B", f.secondProviderId)
        } just Runs

        try {
            val result = async { runCatching { f.registry.awaitInitialSync() } }
            runCurrent()
            assertTrue(result.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
            coVerify(exactly = 0) {
                dao.renameConfiguredProviderModelReferences("Relay B", f.secondProviderId)
                f.models.clearLegacyCustomProviderNames(any())
                f.settings.awaitInitialLoad()
            }
        } finally {
            f.close()
        }
    }

    @Test fun alreadyCancelledRegistryNeverStrandsAStartupWaiter() = runTest {
        val f = Fixture(this)
        f.close()
        val result = async { runCatching { f.registry.awaitInitialSync() } }
        runCurrent()
        try {
            assertTrue(result.isCompleted)
            assertTrue(result.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
        } finally {
            result.cancel()
        }
    }

    @Test fun latestDiscoveryOwnsTheResultWhenFullAndSingleRefreshOverlap() = runTest {
        val f = Fixture(this)
        try {
            val first = CompletableDeferred<List<String>>()
            var attempts = 0
            coEvery { f.bound.fetchModels("", f.login.baseUrl, null) } coAnswers {
                if (++attempts == 1) first.await() else listOf("second")
            }
            val older = async { f.registry.fetchModelsForProvider(f.accountName) }
            runCurrent()
            val newer = f.registry.fetchModelsForProvider(f.accountName)
            first.complete(listOf("first"))
            assertEquals(listOf(f.accountName + ":second"), newer)
            assertEquals(emptyList<String>(), older.await())
            assertEquals(listOf(newer), f.publications)
        } finally { f.close() }
    }

    @Test fun staleAccountCannotPublishEvenIfAnotherLoginIsAlreadySignedIn() = runTest {
        val f = Fixture(this)
        try {
            val waiting = CompletableDeferred<List<String>>()
            coEvery { f.bound.fetchModels("", f.login.baseUrl, null) } coAnswers { waiting.await() }
            val pending = async { f.registry.fetchModelsForProvider(f.accountName) }
            runCurrent()
            every { (f.bound as OAuthBackedProvider).loginCurrent } returns false
            waiting.complete(listOf("prior"))
            assertTrue(pending.await().isEmpty())
            assertTrue(f.publications.isEmpty())
        } finally { f.close() }
    }

    @Test fun cancelledDiscoveryNeverRetriesOrClearsTheCatalog() = runTest {
        val f = Fixture(this)
        try {
            coEvery { f.bound.fetchModels("", f.login.baseUrl, null) } coAnswers { kotlinx.coroutines.awaitCancellation() }
            val pending = async { f.registry.fetchModelsForProvider(f.accountName) }
            runCurrent()
            pending.cancel()
            pending.join()
            assertTrue(f.publications.isEmpty())
            coEvery { f.bound.fetchModels("", f.login.baseUrl, null) } returns listOf("model")
            assertEquals(listOf(f.accountName + ":model"), f.registry.fetchModelsForProvider(f.accountName))
        } finally { f.close() }
    }

    private class Fixture(
        testScope: kotlinx.coroutines.test.TestScope,
        aliases: List<String> = listOf("Relay X"),
    ) {
        val providerId = CustomProviderIdentityPolicy.legacyId(aliases.first())
        val secondProviderId = CustomProviderIdentityPolicy.legacyId(aliases.last())
        val events = mutableListOf<String>()
        val uncaught = mutableListOf<Throwable>()
        val settings = mockk<SettingsRepository>()
        val conversations = mockk<ConversationRepository>()
        val models = mockk<SettingsModelPreferenceStore>()
        val list = mockk<ProviderListStore>()
        private val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        private val scope = CoroutineScope(
            SupervisorJob() + dispatcher + CoroutineExceptionHandler { _, error -> uncaught += error },
        )
        private val customProviders = MutableStateFlow(
            aliases.map { alias ->
                CustomProviderConfig(
                    name = alias,
                    id = CustomProviderIdentityPolicy.legacyId(alias),
                )
            },
        )
        val registry: ProviderRegistry
        val publications = mutableListOf<List<String>>()
        val accountName = Constants.PROVIDER_CHATGPT
        val login = OAuthLogin("https://account.invalid")
        val bound = mockk<LlmProvider>(moreInterfaces = arrayOf(OAuthBackedProvider::class))

        init {
            every { settings.providers.customProviders } returns customProviders
            val catalog = mockk<ProviderCatalogStore>()
            every { settings.providers.certificates } returns MutableStateFlow(emptyMap())
            val source = mockk<OAuthTokenSource>()
            val unbound = mockk<LlmProvider>(moreInterfaces = arrayOf(OAuthBackedProvider::class))
            every { (unbound as OAuthBackedProvider).bindLogin() } returns bound
            every { (bound as OAuthBackedProvider).tokenSource } returns source
            every { (bound as OAuthBackedProvider).loginCurrent } returns true
            every { source.login } returns login
            every { source.signedIn } returns true
            every { settings.application.developerOptionsEnabled.state } returns MutableStateFlow(false)
            coEvery { models.normalizeCustomProviderIdentities() } returns emptyList()
            coEvery { models.clearLegacyCustomProviderNames(any()) } just Runs
            coEvery { settings.awaitInitialLoad() } just Runs
            val connections = ProviderConnections(
                customProviders.value, mapOf("Relay X" to "https://relay.invalid/v1", accountName to "https://other.invalid"),
                ProviderCredentials(), emptyMap(), emptyMap(), aliases + accountName,
            )
            coEvery { catalog.read() } returns connections
            coEvery { catalog.publish(any(), any(), any(), any()) } answers {
                val accepted = arg<() -> Boolean>(3)()
                if (accepted) publications += arg<List<String>>(1)
                accepted
            }
            every { settings.providers.connections } answers {
                events += "base-urls"
                MutableStateFlow(connections)
            }
            coEvery { list.materialize() } just Runs
            registry = ProviderRegistry(
                settings = settings,
                startup = ProviderStartup(models, conversations, list, settings::awaitInitialLoad),
                catalog = catalog,
                localProvider = mockk<LocalProvider>(),
                accountProviders = mapOf(accountName to unbound),
                scope = scope,
            )
        }

        fun close() {
            scope.cancel()
        }
    }
}

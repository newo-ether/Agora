package com.newoether.agora.viewmodel
import com.newoether.agora.data.local.ChatDao

import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.ProviderEditorCommitResult
import com.newoether.agora.data.ProviderEditorStore
import com.newoether.agora.data.repository.ConversationRepository
import com.newoether.agora.data.repository.failOnMaintenance
import com.newoether.agora.data.SettingsModelPreferenceStore
import com.newoether.agora.data.repository.ProviderSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CustomModelConfigurationControllerTest {
    @Test
    fun `model replacement migrates settings then conversations before updating active projection`() =
        runTest {
            val settings = ModelFixture(setOf("Old:model"))
            val dao = mockk<ChatDao>(relaxed = true)
            val conversations = ConversationRepository(dao, null, scheduleMaintenance = failOnMaintenance)
            val callbacks = mutableListOf<Pair<String, String?>>()
            val controller = controller(
                conversations = conversations,
                settings = settings,
                onReplaced = { old, new -> callbacks += old to new },
            )

            controller.updateModel(
                oldModelId = "Old:model",
                provider = "  New  ",
                modelId = " model-v2 ",
                alias = "Alias",
                showProviderName = false,
            )
            runCurrent()

            coVerifyOrder {
                settings.modelStore.replaceCustomModel("Old:model", "New:model-v2", "Alias", false)
                dao.replaceConfiguredModelReferences("Old:model", "New:model-v2")
            }
            assertEquals(listOf("Old:model" to "New:model-v2"), callbacks)
        }

    @Test
    fun `missing duplicate and blank replacements are rejected before durable mutation`() =
        runTest {
            val settings = ModelFixture(setOf("Old:model", "New:duplicate"))
            val dao = mockk<ChatDao>(relaxed = true)
            val conversations = ConversationRepository(dao, null, scheduleMaintenance = failOnMaintenance)
            val callbacks = mutableListOf<Pair<String, String?>>()
            val controller = controller(
                conversations = conversations,
                settings = settings,
                onReplaced = { old, new -> callbacks += old to new },
            )

            controller.updateModel("Missing:model", "New", "value", "")
            controller.updateModel("Old:model", "New", "duplicate", "")
            controller.updateModel("Old:model", " ", "value", "")
            runCurrent()

            coVerify(exactly = 2) { settings.modelStore.replaceCustomModel(any(), any(), any()) }
            coVerify(exactly = 0) {
                dao.replaceConfiguredModelReferences(any(), any())
            }
            assertEquals(emptyList<Pair<String, String?>>(), callbacks)
        }

    @Test
    fun `custom model replacement uses provider stable identity`() = runTest {
        val oldModel = "custom-provider-00000000-0000-4000-8000-000000000001:old"
        val providerId = "custom-provider-00000000-0000-4000-8000-000000000001"
        val settings = ModelFixture(setOf(oldModel))
        every { settings.providers.stableReference("Relay X") } returns providerId
        val dao = mockk<ChatDao>(relaxed = true)
        val conversations = ConversationRepository(dao, null, scheduleMaintenance = failOnMaintenance)
        val controller = controller(
            conversations = conversations,
            settings = settings,
            onReplaced = { _, _ -> },
        )

        controller.updateModel(oldModel, "Relay X", "new", "")
        runCurrent()

        coVerify {
            settings.modelStore.replaceCustomModel(oldModel, "$providerId:new", "")
        }
    }

    @Test
    fun `provider rename keeps stable model identity and model delete preserves durable ordering`() = runTest {
        val providers = mockk<ProviderEditorStore>()
        val settings = ModelFixture(setOf("Custom:model"))
        val dao = mockk<ChatDao>(relaxed = true)
        val conversations = ConversationRepository(dao, null, scheduleMaintenance = failOnMaintenance)
        val original = CustomProviderConfig("Old")
        coEvery { providers.rename(original, "New") } returns ProviderEditorCommitResult.SAVED
        val callbacks = mutableListOf<Pair<String, String?>>()
        val controller = controller(
            providers = providers,
            conversations = conversations,
            settings = settings,
            onReplaced = { old, new -> callbacks += old to new },
        )

        assertEquals(ProviderEditorCommitResult.SAVED, controller.renameProvider(original, " New ").await())
        controller.deleteModel("Custom:model")
        runCurrent()

        coVerify(exactly = 0) {
            dao.renameConfiguredProviderModelReferences(any(), any())
        }
        coVerifyOrder {
            settings.modelStore.replaceCustomModel("Custom:model", null, "")
            dao.replaceConfiguredModelReferences("Custom:model", null)
        }
        assertEquals(listOf("Custom:model" to null), callbacks)
    }

    @Test
    fun rejectedDeletionAndInPlaceAliasEditsNeverChangeConversationGraph() = runTest {
        val settings = ModelFixture(setOf("Relay:saved"))
        val dao = mockk<ChatDao>(relaxed = true)
        val callbacks = mutableListOf<String>()
        val controller = controller(
            conversations = ConversationRepository(dao, null, scheduleMaintenance = failOnMaintenance),
            settings = settings,
            onReplaced = { old, _ -> callbacks += old },
        )
        controller.deleteModel("Relay:removed")
        controller.updateModel("Relay:saved", "Relay", "saved", "New alias")
        runCurrent()
        coVerify { settings.modelStore.replaceCustomModel("Relay:saved", "Relay:saved", "New alias") }
        coVerify(exactly = 0) { dao.replaceConfiguredModelReferences(any(), any()) }
        assertEquals(emptyList<String>(), callbacks)
    }

    private fun kotlinx.coroutines.test.TestScope.controller(
        providers: ProviderEditorStore = mockk(),
        conversations: ConversationRepository,
        settings: ModelFixture,
        onReplaced: (String, String?) -> Unit,
    ) = CustomModelConfigurationController(
        providers = providers,
        conversations = conversations,
        models = settings.modelStore,
        providerSettings = settings.providers,
        scope = this,
        onModelReferenceReplaced = onReplaced,
        ioDispatcher = StandardTestDispatcher(testScheduler),
    )

    private class ModelFixture(models: Set<String>) {
        val modelStore = mockk<SettingsModelPreferenceStore>()
        val providers = mockk<ProviderSettings>()

        init {
            every { providers.stableReference(any()) } answers { firstArg<String>().trim() }
            coEvery { modelStore.replaceCustomModel(any(), any(), any(), any(), any()) } answers {
                val old = firstArg<String>()
                val next = secondArg<String?>()
                old in models && (next == old || next !in models)
            }
        }
    }
}

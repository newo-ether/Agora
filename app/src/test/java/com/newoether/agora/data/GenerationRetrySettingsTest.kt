package com.newoether.agora.data

import com.newoether.agora.api.GenerationRetries
import com.newoether.agora.api.RetryCondition
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class GenerationRetrySettingsTest {
    @Test
    fun userChoicesPersistIncludingEmptySelectionAndOldArchivesOnlyResetOnReplace() = runTest {
        withImageQualityTestSettings { manager, context ->
            assertEquals(GenerationRetries(), manager.generationRetries.first())
            val custom = GenerationRetries(8, 2, setOf(RetryCondition.BAD_GATEWAY, RetryCondition.TIMEOUT))
            manager.editGenerationRetries { custom }
            assertEquals(custom, SettingsManager(context).generationRetries.first())
            val archive = PortableSettingsArchive.toJsonObject(manager, false)
            val empty = JsonObject(emptyMap())
            manager.editGenerationRetries { it.copy(count = 0, conditions = emptySet()) }
            PortableSettingsArchive.restoreFromJsonObject(empty, manager, false, false, null) { it }
            assertEquals(GenerationRetries(0, 2, emptySet()), manager.generationRetries.first())
            PortableSettingsArchive.restoreFromJsonObject(empty, manager, true, false, null) { it }
            assertEquals(GenerationRetries(), manager.generationRetries.first())
            PortableSettingsArchive.restoreFromJsonObject(archive, manager, true, false, null) { it }
            assertEquals(custom, manager.generationRetries.first())
        }
    }

    @Test
    fun boundedValuesAndUnknownConditionsAreSafe() = runTest {
        withImageQualityTestSettings { manager, _ ->
            manager.restoreGenerationRetries(Json.parseToJsonElement(
                """{"count":9999,"cooldownSeconds":-1,"conditions":["future","502","401",null]}""",
            ))
            assertEquals(GenerationRetries(conditions = setOf(RetryCondition.BAD_GATEWAY)), manager.generationRetries.first())
            manager.restoreGenerationRetries(Json.parseToJsonElement("""{"conditions":[]}"""))
            assertEquals(emptySet<RetryCondition>(), manager.generationRetries.first().conditions)
        }
    }
}

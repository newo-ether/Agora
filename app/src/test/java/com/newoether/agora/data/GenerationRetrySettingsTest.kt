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
    fun defaultSelectionKeepsTwelveOriginalConditionsAndOptInsRoundTrip() = runTest {
        withFileSettings { manager, _ ->
            val saved = manager.generation.retries.first()
            assertEquals(12, saved.conditions.size)
            assertEquals(RetryCondition.defaults, saved.conditions)
            val optIns = RetryCondition.all - RetryCondition.defaults
            assertEquals(8, optIns.size)
            manager.generation.editRetries { it.copy(conditions = optIns) }
            val updated = manager.generation.retries.first()
            assertEquals(optIns, updated.conditions)
            assertEquals(updated, saved.withArchivedOptions(updated.toSettingsJson()))
        }
    }

    @Test
    fun userChoicesPersistIncludingEmptySelectionAndOldArchivesOnlyResetOnReplace() = runTest {
        withFileSettings { manager, context ->
            assertEquals(GenerationRetries(), manager.generation.retries.first())
            val custom = GenerationRetries(8, 2, setOf(RetryCondition.BAD_GATEWAY, RetryCondition.TIMEOUT))
            manager.generation.editRetries { custom }
            assertEquals(custom, SettingsManager(context).generation.retries.first())
            val archive = PortableSettingsArchive.toJsonObject(manager, false)
            val empty = JsonObject(emptyMap())
            manager.generation.editRetries { it.copy(count = 0, conditions = emptySet()) }
            PortableSettingsArchive.restoreFromJsonObject(empty, manager, false, false, null) { it }
            assertEquals(GenerationRetries(0, 2, emptySet()), manager.generation.retries.first())
            PortableSettingsArchive.restoreFromJsonObject(empty, manager, true, false, null) { it }
            assertEquals(GenerationRetries(), manager.generation.retries.first())
            PortableSettingsArchive.restoreFromJsonObject(archive, manager, true, false, null) { it }
            assertEquals(custom, manager.generation.retries.first())
        }
    }

    @Test
    fun unlimitedRoundTripsSeparatelyFromDisabledAndMalformedValues() = runTest {
        withFileSettings { manager, _ ->
            manager.generation.editRetries { it.copy(count = GenerationRetries.UNLIMITED) }
            val saved = manager.generation.retries.first().toSettingsJson()
            manager.generation.editRetries { it.copy(count = 0) }
            manager.generation.restoreRetries(saved)
            assertEquals(GenerationRetries.UNLIMITED, manager.generation.retries.first().count)
            manager.generation.restoreRetries(Json.parseToJsonElement("""{"count":-2}"""))
            assertEquals(GenerationRetries.DEFAULT_COUNT, manager.generation.retries.first().count)
        }
    }

    @Test
    fun boundedValuesAndUnknownConditionsAreSafe() = runTest {
        withFileSettings { manager, _ ->
            manager.generation.restoreRetries(Json.parseToJsonElement(
                """{"count":9999,"cooldownSeconds":-1,"conditions":["future","502","401",null]}""",
            ))
            assertEquals(GenerationRetries(conditions = setOf(RetryCondition.BAD_GATEWAY)), manager.generation.retries.first())
            manager.generation.restoreRetries(Json.parseToJsonElement("""{"conditions":[]}"""))
            assertEquals(emptySet<RetryCondition>(), manager.generation.retries.first().conditions)
        }
    }
}

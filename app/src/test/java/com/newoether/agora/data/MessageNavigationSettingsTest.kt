package com.newoether.agora.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageNavigationSettingsTest {
    @Test
    fun buttonsStartHiddenAndRespectExplicitChoicesOnReloadAndRestore() = runTest {
        withImageQualityTestSettings { manager, context ->
            assertFalse(manager.messageNavigation.first())
            manager.saveMessageNavigation(true)
            assertTrue(SettingsManager(context).messageNavigation.first())
            val snapshot = PortableSettingsArchive.toJsonObject(manager, false)
            assertEquals(JsonPrimitive(true), snapshot["messageNavigation"])
            val legacy = JsonObject(emptyMap())
            PortableSettingsArchive.restoreFromJsonObject(legacy, manager, false, false, null) { it }
            assertTrue(manager.messageNavigation.first())
            PortableSettingsArchive.restoreFromJsonObject(legacy, manager, true, false, null) { it }
            assertFalse(manager.messageNavigation.first())
            PortableSettingsArchive.restoreFromJsonObject(snapshot, manager, false, false, null) { it }
            assertTrue(manager.messageNavigation.first())
            manager.saveMessageNavigation(false)
            assertFalse(SettingsManager(context).messageNavigation.first())
        }
    }
}

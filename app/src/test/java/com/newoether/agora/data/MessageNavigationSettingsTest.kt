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
        withFileSettings { manager, context ->
            assertFalse(manager.appearance.messageNavigation.first())
            manager.appearance.saveMessageNavigation(true)
            assertTrue(SettingsManager(context).appearance.messageNavigation.first())
            val snapshot = PortableSettingsArchive.toJsonObject(manager, false)
            assertEquals(JsonPrimitive(true), snapshot["messageNavigation"])
            val legacy = JsonObject(emptyMap())
            PortableSettingsArchive.restoreFromJsonObject(legacy, manager, false, false, null) { it }
            assertTrue(manager.appearance.messageNavigation.first())
            PortableSettingsArchive.restoreFromJsonObject(legacy, manager, true, false, null) { it }
            assertFalse(manager.appearance.messageNavigation.first())
            PortableSettingsArchive.restoreFromJsonObject(snapshot, manager, false, false, null) { it }
            assertTrue(manager.appearance.messageNavigation.first())
            manager.appearance.saveMessageNavigation(false)
            assertFalse(SettingsManager(context).appearance.messageNavigation.first())
        }
    }
}

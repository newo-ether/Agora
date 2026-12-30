package com.newoether.agora.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.preferencesOf
import java.io.IOException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BackupSettingsSnapshotTest {
    @Test
    fun configuredMigrationsPreserveLegacyPreferencesAndRunOnlyOnce() = runBlocking {
        var preferences = preferencesOf(
            AUTO_BACKUP_PERIOD_HOURS to 72, AUTO_DELETE_PERIOD_HOURS to 168,
            TOOL_CALL_DISPLAY_MODE to "compact", MODEL_ALIASES_JSON to """{"model":"alias"}""",
        )
        for (migration in settingsMigrations) {
            if (migration.shouldMigrate(preferences)) preferences = migration.migrate(preferences)
        }
        assertEquals(7, preferences[AUTO_BACKUP_MAX_COUNT])
        assertEquals(com.newoether.agora.model.ToolCallDisplayModes.GROUPED_TIMELINE, preferences[TOOL_CALL_DISPLAY_MODE])
        assertEquals("""{"model":false}""", preferences[MODEL_PROVIDER_NAMES_JSON])
        settingsMigrations.forEach { assertFalse(it.shouldMigrate(preferences)) }
    }

    @Test
    fun freshStoreKeepsThreeAndExistingCountsAreNeverReset() = runBlocking {
        var fresh = preferencesOf()
        for (migration in settingsMigrations) {
            if (migration.shouldMigrate(fresh)) fresh = migration.migrate(fresh)
        }
        assertEquals(3, fresh[AUTO_BACKUP_MAX_COUNT])
        assertFalse(AUTO_DELETE_ENABLED in fresh)
        val existing = preferencesOf(AUTO_BACKUP_MAX_COUNT to 5, AUTO_DELETE_PERIOD_HOURS to 168)
        assertEquals(existing, backupCountMigration.migrate(existing))
        val oldDefault = preferencesOf(LAST_BACKUP_TIMESTAMP to 1L)
        assertEquals(7, backupCountMigration.migrate(oldDefault)[AUTO_BACKUP_MAX_COUNT])
    }

    @Test
    fun migratesOnceRoundingUpAndKeepingTheCleanupChoice() = runBlocking {
        val migration = backupCountMigration
        assertEquals(7, migration.migrate(preferencesOf(AUTO_DELETE_PERIOD_HOURS to 168))[AUTO_BACKUP_MAX_COUNT])
        val legacy = preferencesOf(AUTO_BACKUP_PERIOD_HOURS to 120, AUTO_DELETE_PERIOD_HOURS to 336,
            AUTO_DELETE_ENABLED to false)
        val migrated = migration.migrate(legacy)
        assertEquals(3, migrated[AUTO_BACKUP_MAX_COUNT])
        assertEquals(false, migrated[AUTO_DELETE_ENABLED])
        assertFalse(AUTO_DELETE_PERIOD_HOURS in migrated)
        val rescheduled = migrated.toMutablePreferences().apply { this[AUTO_BACKUP_PERIOD_HOURS] = 24 }
        assertFalse(migration.shouldMigrate(rescheduled))
        assertEquals(3, migration.migrate(rescheduled)[AUTO_BACKUP_MAX_COUNT])
        val invalid = migration.migrate(preferencesOf(AUTO_BACKUP_PERIOD_HOURS to 0))
        assertEquals(false, invalid[AUTO_DELETE_ENABLED])
    }

    @Test
    fun explicitSelectionsSurviveAndRecoveryReviewRequiresAcknowledgement() = runBlocking {
        val state = kotlinx.coroutines.flow.MutableStateFlow(preferencesOf(AUTO_BACKUP_CATEGORIES to "settings"))
        val store = SettingsBackupPreferenceStore(object : DataStore<Preferences> {
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        })
        assertEquals("settings", store.snapshot().categories)
        store.updateRecoveryReview("", "paused")
        store.updateRecoveryReview("", "reviewed")
        assertEquals("paused", store.snapshot().review)
        store.updateRecoveryReview("paused", "reviewed")
        assertEquals("reviewed", store.snapshot().review)
        store.saveLastBackupTimestamp(55L, true)
        assertEquals("", store.snapshot().review)
        assertEquals(true, store.snapshot().hadHistory)
        assertEquals("settings", store.snapshot().categories)
    }

    @Test
    fun readErrorDoesNotGrantPermissionAndNextReadUsesOneSnapshot() = runBlocking {
        var reads = 0
        val store = SettingsBackupPreferenceStore(object : DataStore<Preferences> {
            override val data = flow {
                if (++reads == 1) throw IOException("unavailable")
                emit(preferencesOf(
                    AUTO_BACKUP_ENABLED to false, AUTO_DELETE_ENABLED to false,
                    AUTO_BACKUP_DIRECTORY to "custom", AUTO_BACKUP_CATEGORIES to "memories",
                ))
            }

            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                error("unexpected write")
        })
        assertEquals(IOException::class.java, runCatching { store.snapshot() }.exceptionOrNull()?.javaClass)
        val config = store.snapshot()
        assertFalse(config.due(Long.MAX_VALUE))
        assertFalse(config.deleteEnabled)
        assertEquals("custom", config.directory)
        assertEquals("memories", config.categories)
        assertEquals(2, reads)
    }
}

package com.newoether.agora.data

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val recoveryReview = androidx.datastore.preferences.core.stringPreferencesKey("backup_recovery_review")
private val previousHome = androidx.datastore.preferences.core.booleanPreferencesKey("backup_had_home_files")
private val previousHistory = androidx.datastore.preferences.core.booleanPreferencesKey("backup_had_history")

internal data class BackupSettingsSnapshot(
    val enabled: Boolean,
    val periodHours: Int,
    val categories: String,
    val directory: String,
    val deleteEnabled: Boolean,
    val maxCount: Int,
    val lastBackup: Long,
    val review: String = "",
    val hadHistory: Boolean? = null,
    val hadHome: Boolean = false,
) {
    fun due(now: Long) = enabled && now - lastBackup >= periodHours * 3600_000L
}

/**
 * Owns the scheduled-backup and retention preferences: whether the periodic backup runs, how often,
 * what it covers, where it writes, and when it last succeeded. The worker and the Data Control page
 * read the same store, so the schedule has a single owner instead of being spread across the
 * settings facade.
 */
internal class SettingsBackupPreferenceStore(private val dataStore: DataStore<Preferences>) {
    val state: Flow<BackupSettingsSnapshot> = dataStore.data.map { prefs ->
        BackupSettingsSnapshot(
            enabled = prefs[AUTO_BACKUP_ENABLED] ?: defaults.enabled,
            periodHours = prefs[AUTO_BACKUP_PERIOD_HOURS] ?: defaults.periodHours,
            categories = prefs[AUTO_BACKUP_CATEGORIES] ?: defaults.categories,
            directory = prefs[AUTO_BACKUP_DIRECTORY] ?: defaults.directory,
            deleteEnabled = prefs[AUTO_DELETE_ENABLED] ?: defaults.deleteEnabled,
            maxCount = prefs[AUTO_BACKUP_MAX_COUNT] ?: defaults.maxCount,
            lastBackup = prefs[LAST_BACKUP_TIMESTAMP] ?: defaults.lastBackup,
            review = prefs[recoveryReview].orEmpty(),
            hadHistory = prefs[previousHistory],
            hadHome = prefs[previousHome] == true,
        )
    }

    suspend fun snapshot(): BackupSettingsSnapshot = state.first()

    suspend fun saveAutoBackupEnabled(enabled: Boolean) {
        dataStore.edit { it[AUTO_BACKUP_ENABLED] = enabled }
    }

    suspend fun saveAutoBackupPeriodHours(hours: Int) {
        dataStore.edit { it[AUTO_BACKUP_PERIOD_HOURS] = hours }
    }

    suspend fun saveAutoBackupCategories(categories: String) {
        dataStore.edit { it[AUTO_BACKUP_CATEGORIES] = categories }
    }

    suspend fun saveAutoBackupDirectory(path: String) {
        dataStore.edit { it[AUTO_BACKUP_DIRECTORY] = path }
    }

    suspend fun saveAutoDeleteEnabled(enabled: Boolean) {
        dataStore.edit { it[AUTO_DELETE_ENABLED] = enabled }
    }

    suspend fun saveAutoBackupMaxCount(count: Int) {
        require(count > 0)
        dataStore.edit { it[AUTO_BACKUP_MAX_COUNT] = count }
    }

    suspend fun saveLastBackupTimestamp(timestamp: Long, hasHistory: Boolean? = null, homeFiles: Int? = null) {
        dataStore.edit {
            it[LAST_BACKUP_TIMESTAMP] = timestamp
            if (hasHistory != null) it[previousHistory] = hasHistory
            if (homeFiles != null) it[previousHome] = homeFiles > 0
            it.remove(recoveryReview)
        }
    }

    suspend fun updateRecoveryReview(expected: String, next: String) {
        dataStore.edit { if (it[recoveryReview].orEmpty() == expected) it[recoveryReview] = next }
    }

    companion object {
        const val DEFAULT_PERIOD_HOURS = 24
        const val DEFAULT_MAX_COUNT = 3
        const val DEFAULT_CATEGORIES = "conversations,memories,system_prompts,settings,sandbox_home"
        const val DEFAULT_DIRECTORY = "Download/Agora/Backup"
        val defaults = BackupSettingsSnapshot(
            enabled = true, periodHours = DEFAULT_PERIOD_HOURS, categories = DEFAULT_CATEGORIES,
            directory = DEFAULT_DIRECTORY, deleteEnabled = true, maxCount = DEFAULT_MAX_COUNT, lastBackup = 0L,
        )
    }
}

// Convert once, before the worker or the settings page can change the schedule.
internal val backupCountMigration = object : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences) = AUTO_BACKUP_MAX_COUNT !in currentData

    override suspend fun migrate(currentData: Preferences): Preferences {
        if (!shouldMigrate(currentData)) return currentData
        val interval = currentData[AUTO_BACKUP_PERIOD_HOURS] ?: SettingsBackupPreferenceStore.DEFAULT_PERIOD_HOURS
        val explicitRetention = currentData[AUTO_DELETE_PERIOD_HOURS]
        val weekHours = 7 * 24
        val retention = explicitRetention ?: weekHours
        return currentData.toMutablePreferences().apply {
            this[AUTO_BACKUP_MAX_COUNT] = when {
                currentData.asMap().isEmpty() -> SettingsBackupPreferenceStore.DEFAULT_MAX_COUNT
                explicitRetention == weekHours -> 7
                interval > 0 && retention > interval -> 1 + (retention - 1) / interval
                else -> SettingsBackupPreferenceStore.DEFAULT_MAX_COUNT
            }
            // The old worker refused cleanup for an invalid policy.
            if (interval <= 0 || retention <= interval) this[AUTO_DELETE_ENABLED] = false
            remove(AUTO_DELETE_PERIOD_HOURS)
        }
    }

    override suspend fun cleanUp() = Unit
}

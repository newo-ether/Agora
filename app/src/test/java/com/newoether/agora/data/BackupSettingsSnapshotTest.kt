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

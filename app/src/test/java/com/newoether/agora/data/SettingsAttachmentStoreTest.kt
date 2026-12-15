package com.newoether.agora.data

import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import com.newoether.agora.util.Constants
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SettingsAttachmentStoreTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun freshInstallAndLegacyToggleWithIndependentOverrides() = runBlocking {
        val job = SupervisorJob()
        val data = PreferenceDataStoreFactory.create(
            scope = CoroutineScope(job + Dispatchers.IO),
            storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                folder.root.resolve("delivery.preferences_pb").absolutePath.toPath()
            },
        )
        try {
            val store = SettingsAttachmentStore(data)
            data.edit { SettingsAttachmentStore.initializeFresh(it); it[FIRST_LAUNCH_TIME] = 1L }
            assertEquals(AttachmentModes(), store.modes.first())
            data.edit { it.clear(); it[FIRST_LAUNCH_TIME] = 1L }
            assertEquals(AttachmentModes(image = true), store.modes.first())
            data.edit { it[ATTACHMENT_MODE] = Constants.ATTACHMENT_MODE_INLINE }
            assertEquals(AttachmentModes(false, false, false, false), store.modes.first())
            store.save("video", true)
            store.save("file", true)
            assertEquals(AttachmentModes(false, true, false, true), store.modes.first())
            data.edit { it.clear(); it[ATTACHMENT_MODE] = Constants.ATTACHMENT_MODE_SANDBOX_LINK }
            store.save("pdf", false)
            assertEquals(AttachmentModes(true, true, false, true), store.modes.first())
        } finally {
            job.cancelAndJoin()
        }
    }
}

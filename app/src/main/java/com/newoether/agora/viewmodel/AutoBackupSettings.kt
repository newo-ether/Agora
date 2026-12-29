package com.newoether.agora.viewmodel

import android.app.Application
import com.newoether.agora.data.SettingsBackupPreferenceStore
import com.newoether.agora.service.AutoBackupWorker
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal interface AutoBackupSchedulePort {
    suspend fun schedule()
    suspend fun cancel()
}

internal class AndroidAutoBackupSchedulePort(
    private val application: Application,
) : AutoBackupSchedulePort {
    override suspend fun schedule() = AutoBackupWorker.schedule(application)
    override suspend fun cancel() = AutoBackupWorker.cancel(application)
}

/** Process-owned so replacing a window cannot abandon or reorder pending settings changes. */
class AutoBackupSettings internal constructor(
    private val store: SettingsBackupPreferenceStore,
    private val scheduler: AutoBackupSchedulePort,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val commands = Mutex()

    internal fun reconcile() = submit {
        applySchedule(snapshot().enabled)
    }

    fun setAutoBackupEnabled(enabled: Boolean) = submit {
        saveAutoBackupEnabled(enabled)
        applySchedule(enabled)
    }

    fun setAutoBackupPeriodHours(hours: Int) = submit { saveAutoBackupPeriodHours(hours) }
    fun setAutoBackupCategories(categories: String) = submit { saveAutoBackupCategories(categories) }
    fun setAutoBackupDirectory(path: String) = submit { saveAutoBackupDirectory(path) }
    fun setAutoDeleteEnabled(enabled: Boolean) = submit { saveAutoDeleteEnabled(enabled) }
    fun setAutoBackupMaxCount(count: Int) {
        if (count > 0) submit { saveAutoBackupMaxCount(count) }
    }

    private suspend fun applySchedule(enabled: Boolean) {
        try {
            if (enabled) scheduler.schedule() else scheduler.cancel()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // Keep the persisted choice. Startup reconciles both unique jobs from this value.
            DebugLog.e("AutoBackup", "WorkManager update failed (enabled=$enabled)", error)
        }
    }

    private fun submit(operation: suspend SettingsBackupPreferenceStore.() -> Unit) {
        // Enter the FIFO before dispatching to IO. No backup or network work holds this mutex.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            commands.withLock {
                try {
                    withContext(io) { store.operation() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    DebugLog.e("AutoBackup", "Backup preference access failed", error)
                }
            }
        }
    }
}

package com.newoether.agora.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.newoether.agora.AgoraApplication
import com.newoether.agora.util.DebugLog
import java.util.concurrent.TimeUnit

/**
 * The background entry point for folder sync. The app-open occurrence runs first, then the hourly
 * tick catches up; [com.newoether.agora.data.sync.ChatSyncManager] throttles both to its own
 * minimum interval.
 */
class ChatSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val manager = (applicationContext as AgoraApplication)
            .awaitContainer()
            ?.chatSyncManager
            ?: return Result.failure()

        return try {
            if (!manager.isEnabled()) return Result.success()
            // A pull decrypts and imports; a push exports. Both can outlive the background window.
            setForeground(AutomationForegroundInfo.forChatSync(applicationContext))
            manager.syncIfDue()
            Result.success()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            DebugLog.e("ChatSync", "Worker: unexpected error", error)
            Result.retry()
        }
    }

    companion object {
        private const val WORK_NAME = "chat_sync_periodic"
        private const val STARTUP_WORK = "chat_sync_startup"
        private const val TAG = "chat_sync"

        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                STARTUP_WORK,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<ChatSyncWorker>().addTag(TAG).build(),
            )
            val request = PeriodicWorkRequestBuilder<ChatSyncWorker>(1, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 60, TimeUnit.SECONDS)
                .addTag(TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(STARTUP_WORK)
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}

package com.newoether.agora.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.newoether.agora.AgoraApplication
import com.newoether.agora.automation.AutomationAlarmReceiver.Companion.EXTRA_LOOP_CYCLE
import com.newoether.agora.automation.AutomationAlarmReceiver.Companion.EXTRA_LOOP_REVISION
import com.newoether.agora.automation.LoopOccurrence
import com.newoether.agora.data.CustomProviderConfig
import com.newoether.agora.data.local.LoopEntity
import com.newoether.agora.data.replaceCustomProviderIdsForDisplay
import com.newoether.agora.util.DebugLog
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/** Runs one persisted Loop cycle under WorkManager foreground execution. */
class LoopWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    // Expedited work on API 26–30 asks for the notification before entering doWork.
    override suspend fun getForegroundInfo(): ForegroundInfo = AutomationForegroundInfo.forLoop(
        applicationContext, inputData.getString(KEY_CONVERSATION_ID).orEmpty(), id,
    )

    override suspend fun doWork(): Result {
        val conversationId = inputData.getString(KEY_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val scheduledAt = inputData.getLong(KEY_SCHEDULED_AT, 0L)
        val fields = inputData.keyValueMap
        val occurrence = if (EXTRA_LOOP_REVISION in fields || EXTRA_LOOP_CYCLE in fields) {
            if (scheduledAt <= 0L) return Result.failure()
            LoopOccurrence(
                fields[EXTRA_LOOP_REVISION] as? Long ?: return Result.failure(),
                fields[EXTRA_LOOP_CYCLE] as? Int ?: return Result.failure(),
            )
        } else null
        var customProviders = emptyList<CustomProviderConfig>()
        var observed: LoopEntity? = null

        return try {
            setForeground(getForegroundInfo())
            val container = (applicationContext as AgoraApplication)
                .awaitContainer()
                ?: return Result.failure(workDataOf(KEY_ERROR to "Database unavailable"))
            customProviders = container.settingsRepository.providers.customProviders.value
            // A model-level Failure is a completed attempt: LoopManager counts it and schedules
            // the next cycle. Retrying it here could append a duplicate turn to the conversation.
            val outcome = container.loopManager.executeByConversationId(conversationId, scheduledAt, occurrence) {
                observed = it
            }
            when (outcome) {
                is com.newoether.agora.automation.LoopManager.ExecutionResult.NotDue -> {
                    // An alarm should not normally fire early, but wall-clock changes can make it
                    // happen. The old one-shot has been consumed, so force a fresh arm.
                    observed?.let { container.automationScheduler.rearmEarlyLoop(it) }
                }
                else -> Unit
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DebugLog.e(
                "LoopWorker",
                "Infrastructure failure for loop=$conversationId attempt=$runAttemptCount",
                e,
            )
            if (shouldRetry(runAttemptCount)) {
                Result.retry()
            } else {
                try {
                    (applicationContext as AgoraApplication).awaitContainer()?.let { container ->
                        customProviders = container.settingsRepository.providers.customProviders.value
                        container.loopManager.deferAfterInfrastructureFailure(
                            conversationId, scheduledAt, observed, occurrence,
                        )
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (repairError: Exception) {
                    DebugLog.e("LoopWorker", "Failed to defer loop=$conversationId", repairError)
                }
                Result.failure(
                    workDataOf(
                        KEY_ERROR to replaceCustomProviderIdsForDisplay(
                            e.localizedMessage ?: e.javaClass.simpleName,
                            customProviders,
                        )
                    )
                )
            }
        }
    }

    companion object {
        private const val KEY_CONVERSATION_ID = "conversation_id"
        private const val KEY_SCHEDULED_AT = "scheduled_at"
        private const val KEY_ERROR = "error"
        internal const val MAX_RETRIES = 2

        internal fun shouldRetry(runAttemptCount: Int): Boolean = runAttemptCount < MAX_RETRIES

        internal fun enqueue(
            context: Context,
            conversationId: String,
            scheduledAt: Long = 0L,
            occurrence: LoopOccurrence? = null,
        ) {
            val name = if (occurrence == null) {
                "loop_${conversationId}_$scheduledAt"
            } else {
                "loop:${occurrence.revision}:${occurrence.cycleCount}:$scheduledAt:$conversationId"
            }
            val input = Data.Builder()
                .putString(KEY_CONVERSATION_ID, conversationId)
                .putLong(KEY_SCHEDULED_AT, scheduledAt)
            if (occurrence != null) {
                input.putLong(EXTRA_LOOP_REVISION, occurrence.revision)
                input.putInt(EXTRA_LOOP_CYCLE, occurrence.cycleCount)
            }
            val request = OneTimeWorkRequestBuilder<LoopWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setConstraints(AutomationForegroundInfo.executionConstraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .setInputData(input.build())
                .addTag(tag(conversationId))
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context, conversationId: String) {
            WorkManager.getInstance(context.applicationContext)
                .cancelAllWorkByTag(tag(conversationId))
        }

        private fun tag(conversationId: String): String = "loop_$conversationId"
    }
}

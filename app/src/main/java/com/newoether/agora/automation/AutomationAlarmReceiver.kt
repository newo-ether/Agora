package com.newoether.agora.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.newoether.agora.service.TaskWorker
import com.newoether.agora.service.LoopWorker
import com.newoether.agora.util.DebugLog

/**
 * Receives a scheduled task's alarm and hands execution off to [TaskWorker]. Kept trivial: the
 * receiver must return fast, so the actual LLM run happens in WorkManager (reliable, constraint-
 * aware) which in turn keeps a foreground service alive for the duration. The completed run
 * advances the task's nextRunAt, which re-drives [AutomationScheduler] to arm the next alarm.
 */
class AutomationAlarmReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION") // Bundle.get distinguishes an absent field from a mistyped zero.
    override fun onReceive(context: Context, intent: Intent) {
        val extras = intent.extras ?: return
        val hasTaskOwner = extras.containsKey(EXTRA_TASK_CREATED_AT)
        val hasLoopOwner = extras.containsKey(EXTRA_LOOP_REVISION) || extras.containsKey(EXTRA_LOOP_CYCLE)
        val scheduledAt = intent.getLongExtra(EXTRA_SCHEDULED_AT, 0L)
        if ((hasTaskOwner || hasLoopOwner) && scheduledAt <= 0L) return
        when (intent.action) {
            ACTION_FIRE_TASK -> {
                val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
                if (hasLoopOwner) return
                val createdAt = if (hasTaskOwner) extras[EXTRA_TASK_CREATED_AT] as? Long ?: return else null
                DebugLog.d("AutomationAlarmReceiver", "fired task=$taskId")
                TaskWorker.enqueue(context.applicationContext, taskId, scheduledAt, createdAt)
            }
            ACTION_FIRE_LOOP -> {
                val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID) ?: return
                if (hasTaskOwner) return
                val occurrence = if (hasLoopOwner) {
                    LoopOccurrence(
                        extras[EXTRA_LOOP_REVISION] as? Long ?: return,
                        extras[EXTRA_LOOP_CYCLE] as? Int ?: return,
                    )
                } else null
                DebugLog.d("AutomationAlarmReceiver", "fired loop=$conversationId")
                LoopWorker.enqueue(context.applicationContext, conversationId, scheduledAt, occurrence)
            }
        }
    }

    companion object {
        const val ACTION_FIRE_TASK = "com.newoether.agora.automation.TASK_FIRE"
        const val ACTION_FIRE_LOOP = "com.newoether.agora.automation.LOOP_FIRE"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        const val EXTRA_SCHEDULED_AT = "scheduled_at"
        const val EXTRA_TASK_CREATED_AT = "task_created_at"
        const val EXTRA_LOOP_REVISION = "loop_revision"
        const val EXTRA_LOOP_CYCLE = "loop_cycle"
    }
}

package com.newoether.agora.service

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.mockk.every
import io.mockk.mockk
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29], application = Application::class)
class AutomationForegroundPreflightTest {
    @Test
    fun expeditedWorkersSupplyTheirOwnNotificationsBeforeDoWork() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val workId = UUID.randomUUID()
        val params = mockk<WorkerParameters>(relaxed = true)
        every { params.id } returns workId
        every { params.workerContext } returns Dispatchers.Unconfined

        every { params.inputData } returns workDataOf("task_id" to "task", "execution_id" to "execution")
        val task = TaskWorker(context, params).getForegroundInfo()
        assertEquals(AutomationForegroundInfo.taskNotificationId("task", workId), task.notificationId)
        assertEquals(AutomationForegroundInfo.CHANNEL_ID, task.notification.channelId)

        every { params.inputData } returns workDataOf("conversation_id" to "chat")
        val loop = LoopWorker(context, params).getForegroundInfo()
        assertEquals(AutomationForegroundInfo.loopNotificationId("chat", workId), loop.notificationId)
        assertEquals(AutomationForegroundInfo.CHANNEL_ID, loop.notification.channelId)
    }
}

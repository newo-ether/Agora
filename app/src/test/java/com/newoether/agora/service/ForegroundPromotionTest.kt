package com.newoether.agora.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ForegroundPromotionTest {
    @Test
    @Config(sdk = [27, 28, 35])
    fun createsChannelAndPromotesBeforeCommandEvenWhenOwnerAlreadyLeft() {
        val controller = Robolectric.buildService(AgoraForegroundService::class.java).create()
        try {
            val service = controller.get()
            val shadow = shadowOf(service)
            val notification: Notification = checkNotNull(shadow.lastForegroundNotification)
            assertEquals(AgoraForegroundService.CHANNEL_ID, notification.channelId)
            assertNotNull(service.getSystemService(NotificationManager::class.java)
                .getNotificationChannel(notification.channelId))
            assertNotNull(notification.smallIcon)
            assertNotNull(notification.contentIntent)
            service.onStartCommand(null, 0, 41)
            assertTrue(shadow.isStoppedBySelf)
        } finally {
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

}

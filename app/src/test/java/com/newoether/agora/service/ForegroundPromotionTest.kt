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

    @Test
    @Config(sdk = [34, 35])
    fun deniedPromotionAfterRequestStopsDeliveredCommandWithoutRestarting() {
        val controller = Robolectric.buildService(AgoraForegroundService::class.java)
        val service = controller.get()
        val shadow = shadowOf(service)
        val owner = "denied-fixture"
        try {
            assertTrue(AgoraForegroundService.acquire(service, owner))
            shadow.setThrowInStartForeground(android.app.ForegroundServiceStartNotAllowedException("fixture"))
            controller.create()
            assertEquals(null, shadow.lastForegroundNotification)
            service.onStartCommand(null, 0, 23)
            assertEquals(23, shadow.stopSelfResultId)
        } finally {
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            AgoraForegroundService.release(owner)
        }
    }

    @Test
    @Config(sdk = [35])
    fun unrelatedSecurityFailureIsNotTreatedAsBackgroundDenial() {
        val controller = Robolectric.buildService(AgoraForegroundService::class.java)
        val failure = SecurityException("fixture")
        shadowOf(controller.get()).setThrowInStartForeground(failure)
        try {
            controller.create()
            org.junit.Assert.fail("Missing foreground service type permission must surface")
        } catch (error: RuntimeException) {
            assertTrue(generateSequence<Throwable>(error) { it.cause }.any { it === failure })
        } finally {
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    @Config(sdk = [35])
    fun dataSyncTimeoutStopsServiceSynchronouslyWithLiveOwner() {
        val controller = Robolectric.buildService(AgoraForegroundService::class.java)
        val service = controller.get()
        val owner = "timeout-fixture"
        try {
            assertTrue(AgoraForegroundService.acquire(service, owner))
            controller.create()
            service.onStartCommand(null, 0, 11)
            service.onTimeout(11, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            assertTrue(shadowOf(service).isStoppedBySelf)
        } finally {
            controller.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            AgoraForegroundService.release(owner)
        }
    }
}

package com.newoether.agora.util

import android.content.Context
import android.os.PowerManager

class GenerationWakeLock(context: Context) {
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private var partialWakeLock: PowerManager.WakeLock? = null
    private var screenWakeLock: PowerManager.WakeLock? = null

    fun acquirePartial() {
        if (partialWakeLock == null) {
            partialWakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "Agora:GenerationPartial"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    fun acquireScreen() {
        if (screenWakeLock == null) {
            screenWakeLock = powerManager.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "Agora:GenerationScreen"
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    fun releaseAll() {
        partialWakeLock?.let {
            if (it.isHeld) it.release()
            partialWakeLock = null
        }
        screenWakeLock?.let {
            if (it.isHeld) it.release()
            screenWakeLock = null
        }
    }
}

package com.newoether.agora.phone

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** Coordinates the two content-sized windows. Only capture changes platform opacity. */
internal class PhoneControlWindow(
    private val view: View,
    private val params: WindowManager.LayoutParams,
    private val manager: WindowManager,
    private val question: View,
    private val questionParams: WindowManager.LayoutParams,
) {
    var background = false
        set(value) {
            if (field == value || closed) return
            field = value
            publish()
        }
    private var avoidingGesture = false
    private var questionExiting = false

    fun questionDisposed() {
        if (!closed && questionExiting) {
            questionExiting = false
            publish()
        }
    }

    /** InputDispatcher picks a target at DOWN. A non-touchable opaque window still occludes it. */
    fun avoidGesture(x: Int, y: Int): Boolean {
        if (!readyToOperate) throw PhoneFailure("overlay_unavailable")
        if (background || avoidingGesture) return false
        val origin = IntArray(2)
        view.getLocationOnScreen(origin)
        val frame = Rect(origin[0], origin[1], origin[0] + view.width, origin[1] + view.height)
        // A label animation can request layout on every frame. The committed hit rectangle
        // remains valid until the next layout, even while another measurement is pending.
        if (!frame.isEmpty && !frame.contains(x, y)) return false
        avoidingGesture = true
        publish()
        return true
    }

    private val operationReady = MutableStateFlow(false)
    private val captureReady = MutableStateFlow(false)
    private val userPriority = MutableStateFlow(false)
    private var operating = false
    private var closed = false
    private var capturing = false
    private var animator: ValueAnimator? = null
    private var alphaTarget = params.alpha
    var touchable = true
        private set
    val readyToOperate: Boolean get() = !closed && operationReady.value

    suspend fun beforeOperation() {
        if (closed) throw PhoneFailure("overlay_unavailable")
        if (!operating) {
            operating = true
            publish()
        }
        awaitOperation()
    }

    suspend fun awaitOperation() {
        if (closed || !operating) throw PhoneFailure("overlay_unavailable")
        operationReady.first { it }
        if (closed) throw PhoneFailure("overlay_unavailable")
    }

    fun afterGesture() {
        if (closed || !avoidingGesture) return
        avoidingGesture = false
        publish()
    }

    fun afterOperation() {
        operating = false
        avoidingGesture = false
        if (!closed) publish()
    }

    fun showForUser(show: Boolean) {
        if (closed || userPriority.value == show) return
        questionExiting = !show
        userPriority.value = show
        publish()
    }

    suspend fun beforeCapture() {
        if (closed) throw PhoneFailure("overlay_unavailable")
        userPriority.first { !it }
        if (closed) throw PhoneFailure("overlay_unavailable")
        capture(true)
    }

    fun capture(active: Boolean) {
        if (closed) return
        capturing = active
        refresh()
    }

    suspend fun awaitCaptureHidden() {
        captureReady.first { it }
        if (closed || !capturing || params.alpha != 0f) throw PhoneFailure("overlay_unavailable")
    }

    fun close() {
        if (closed) return
        closed = true
        cancelAnimation()
        publish()
        // Wake an old waiter so it fails instead of waiting on a removed window.
        operationReady.value = true
        captureReady.value = true
        userPriority.value = false
    }

    private fun refresh() {
        val target = if (capturing) 0f else 1f
        if (animator != null && alphaTarget == target) return
        cancelAnimation()
        alphaTarget = target
        if (params.alpha == target || !ValueAnimator.areAnimatorsEnabled()) {
            params.alpha = target
            publish()
            return
        }
        publish()
        val next = ValueAnimator.ofFloat(params.alpha, target).apply {
            duration = 180L
            interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
            addUpdateListener {
                params.alpha = it.animatedValue as Float
                publish()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    params.alpha = target
                    publish()
                }
            })
        }
        animator = next
        next.start()
    }

    private fun cancelAnimation() {
        animator?.let {
            it.removeAllUpdateListeners()
            it.removeAllListeners()
            it.cancel()
        }
        animator = null
    }

    private fun publish() {
        val admitted = operating && !userPriority.value && !capturing && !closed
        val hidden = background || (avoidingGesture && !userPriority.value)
        view.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        touchable = !hidden && !closed && !capturing
        update(view, params, touchable)
        if (admitted) questionExiting = false
        val showing = !background && (userPriority.value || questionExiting)
        question.visibility = if (showing) View.VISIBLE else View.INVISIBLE
        questionParams.alpha = params.alpha
        update(question, questionParams, showing && userPriority.value && !closed && !capturing)
        captureReady.value = !closed && capturing && params.alpha == 0f && animator == null
        operationReady.value = admitted
    }

    private fun update(target: View, layout: WindowManager.LayoutParams, enabled: Boolean) {
        layout.flags = if (enabled) layout.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else layout.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        manager.updateViewLayout(target, layout)
    }
}

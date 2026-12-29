package com.newoether.agora.phone

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.view.Choreographer
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.newoether.agora.util.withAppLocale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.ceil
import kotlin.math.floor

/** Only the non-interactive effect spans the display. Each control owns its own window frame. */
internal class PhoneOverlay(
    private val context: Context,
    private val runtime: PhoneUseRuntime,
    val epoch: Long,
) : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore = ViewModelStore()
    private val savedState = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
    private var manager: WindowManager? = null
    private var mainContext: Context? = null
    private var effect: ComposeView? = null
    private var effectManager: WindowManager? = null
    private var effectType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private var effectAlpha = 1f
    /** The background display the effect window draws on; INVALID_DISPLAY while it is on the phone. */
    var effectDisplayId: Int = Display.INVALID_DISPLAY
        private set
    private var control: ComposeView? = null
    private var question: ComposeView? = null
    private var questionParams: WindowManager.LayoutParams? = null
    private val controlScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controlWindow: PhoneControlWindow? = null
    private val touchBounds = mutableMapOf<String, Rect>()
    private var removed = false
    val capturing = androidx.compose.runtime.mutableStateOf(false)
    val visible = androidx.compose.runtime.mutableStateOf(true)
    /** True while phone use runs on the background screen: no strip on the phone, touches pass through. */
    private var backgroundMode = false
    private var questionWaiting = false

    init {
        savedState.performAttach()
        savedState.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    private fun composeView(viewContext: Context) = ComposeView(viewContext).apply {
        setViewTreeLifecycleOwner(this@PhoneOverlay)
        setViewTreeSavedStateRegistryOwner(this@PhoneOverlay)
        setViewTreeViewModelStoreOwner(this@PhoneOverlay)
    }

    private fun addEffect(windows: WindowManager, viewContext: Context, keepScreenOn: Boolean) {
        val effectView = composeView(viewContext)
        effectView.setContent { PhoneOverlayTheme(runtime.settings) {
            // Border and cursor only. The background small window mirrors this display, so a status
            // strip drawn here would look like content the phone itself rendered; the full-screen
            // view carries its own top bar with the same status.
            PhoneEffect(runtime, this)
        } }
        val effectParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, effectType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                (if (keepScreenOn) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0) or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        )
        // Even a non-touchable application overlay must stay below the obscuring threshold.
        effectParams.alpha = effectAlpha
        if (Build.VERSION.SDK_INT >= 30) effectParams.setFitInsetsTypes(0)
        if (Build.VERSION.SDK_INT >= 28) effectParams.layoutInDisplayCutoutMode =
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        try { windows.addView(effectView, effectParams) }
        catch (error: Exception) { effectView.disposeComposition(); throw error }
        effect = effectView
        effectManager = windows
    }

    private fun removeEffect() {
        val view = effect ?: return
        runCatching { (effectManager ?: manager)?.removeViewImmediate(view) }
        view.disposeComposition()
        effect = null
        effectManager = null
    }

    /**
     * Main only. Moves the border and cursor onto [display], the background screen, so they appear
     * where the AI acts. Returns false after falling back to the phone's own screen.
     */
    fun attachEffect(display: Display?): Boolean {
        if (removed) return false
        removeEffect()
        effectDisplayId = Display.INVALID_DISPLAY
        if (display != null) {
            val placed = runCatching {
                val displayContext = context.createDisplayContext(display)
                val windowContext = if (Build.VERSION.SDK_INT >= 30) {
                    displayContext.createWindowContext(effectType, null)
                } else displayContext
                addEffect(windowContext.getSystemService(WindowManager::class.java),
                    windowContext.withAppLocale(runtime.settings.application.appLanguage.value),
                    keepScreenOn = false)
            }.isSuccess
            if (placed) {
                effectDisplayId = display.displayId
                setBackgroundMode(true)
                return true
            }
        }
        setBackgroundMode(false)
        val windows = manager ?: return false
        runCatching { addEffect(windows, mainContext ?: context, keepScreenOn = true) }
        return false
    }

    /** Use the phone display even when this view has just been measured to a single capsule. */
    @Composable
    private fun displayFrame(): IntSize = remember(LocalConfiguration.current) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= 30) {
            val metrics = app.getSystemService(WindowManager::class.java).currentWindowMetrics
            val insets = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            IntSize(
                metrics.bounds.width() - insets.left - insets.right,
                metrics.bounds.height() - insets.top - insets.bottom,
            )
        } else {
            val metrics = app.resources.displayMetrics
            IntSize(metrics.widthPixels, metrics.heightPixels)
        }
    }

    /** @param effectOnPhone false when [attachEffect] will place the effect on the background screen. */
    fun show(mode: String, effectOnPhone: Boolean = true) {
        val windowContext = if (mode == "accessibility") PhoneAccessibilityService.instance
            ?: throw PhoneFailure("permission_lost:accessibility_unavailable") else context
        val windows = windowContext.getSystemService(WindowManager::class.java)
        val localizedContext = windowContext.withAppLocale(runtime.settings.application.appLanguage.value)
        manager = windows
        mainContext = localizedContext
        val type = if (mode == "accessibility") WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        effectType = type
        val windowAlpha = if (Build.VERSION.SDK_INT >= 31 && mode != "accessibility") {
            phoneOverlayWindowAlpha(context.getSystemService(android.hardware.input.InputManager::class.java)
                .maximumObscuringOpacityForTouch)
        } else 1f
        effectAlpha = windowAlpha
        // Background mode answers in chat, so the phone's own window carries no strip.
        backgroundMode = !effectOnPhone
        val controls = composeView(localizedContext).also { control = it }
        val card = composeView(localizedContext).also { question = it }
        val stripHeight = androidx.compose.runtime.mutableIntStateOf(0)
        fun layout(gravity: Int) = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            this.gravity = Gravity.TOP or gravity
            if (Build.VERSION.SDK_INT >= 34) setCanPlayMoveAnimation(false)
        }
        val params = layout(Gravity.LEFT)
        val askParams = layout(Gravity.CENTER_HORIZONTAL).apply {
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        questionParams = askParams
        fun place(view: View, layout: WindowManager.LayoutParams, x: Int, y: Int) {
            if (removed || !visible.value || (layout.x == x && layout.y == y)) return
            layout.x = x
            layout.y = y
            windows.updateViewLayout(view, layout)
        }
        controls.setContent { PhoneOverlayTheme(runtime.settings) {
            PhoneControls(runtime, epoch, {}, { _, _ -> }, visible = visible.value,
                strip = true, stripHeight = stripHeight, displayFrame = displayFrame(),
                place = { x, y -> place(controls, params, x, y) })
        } }
        card.setContent { PhoneOverlayTheme(runtime.settings) {
            PhoneControls(runtime, epoch, ::focusable, ::bounds, visible = visible.value,
                strip = false, stripHeight = stripHeight, displayFrame = displayFrame(),
                place = { _, y -> place(card, askParams, 0, y) })
        } }
        card.visibility = View.INVISIBLE
        if (!effectOnPhone) controls.visibility = View.INVISIBLE
        card.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN && touchBounds.any { (key, rect) ->
                    key.startsWith("text-") && rect.contains(event.x.toInt(), event.y.toInt())
                }) focusable(true)
            false
        }
        try {
            if (effectOnPhone) addEffect(windows, localizedContext, keepScreenOn = true)
            windows.addView(controls, params)
            windows.addView(card, askParams)
            controlWindow = PhoneControlWindow(controls, params, windows, card, askParams)
                .also { it.background = backgroundMode }
            controlScope.launch {
                combine(runtime.lease.held.map { it?.takeIf { current -> current.epoch == epoch }?.owner }
                    .distinctUntilChanged(), runtime.askUser.requests) { owner, requests ->
                    owner != null && requests.any {
                        it.conversationId == owner.conversationId && it.runId == owner.runId
                    }
                }.collect { waiting ->
                    questionWaiting = waiting
                    updateQuestionPriority()
                }
            }
            lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        } catch (error: Exception) { remove(); throw error }
    }

    /** In background mode the phone belongs to the user, so the control window lets touches through. */
    private fun setBackgroundMode(background: Boolean) {
        backgroundMode = background
        controlWindow?.background = background
        updateQuestionPriority()
    }

    /** Background mode answers in chat; a question must never make the phone's window opaque or touchable. */
    private fun updateQuestionPriority() {
        controlWindow?.showForUser(questionWaiting && !backgroundMode)
    }

    private fun bounds(key: String, value: ComposeRect?) {
        if (value == null) touchBounds.remove(key)
        else touchBounds[key] = Rect(floor(value.left).toInt(), floor(value.top).toInt(),
            ceil(value.right).toInt(), ceil(value.bottom).toInt())
        if (key == "ask" && value == null) controlWindow?.questionDisposed()
    }

    private fun focusable(focused: Boolean) {
        if (!visible.value || removed) return
        val params = questionParams ?: return
        params.flags = if (visible.value && focused && controlWindow?.touchable == true && !capturing.value)
            params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        question?.let { runCatching { manager?.updateViewLayout(it, params) } }
    }

    suspend fun beforeOperation() = withContext(Dispatchers.Main.immediate) {
        val window = controlWindow ?: throw PhoneFailure("overlay_unavailable")
        window.beforeOperation()
    }

    /** Restore an occluded strip at pointer-up, before the optional post-action screenshot. */
    suspend fun gesture(x: Int, y: Int, inject: suspend () -> Unit) {
        try {
            beforeGesture(x, y)
            inject()
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) { controlWindow?.afterGesture() }
        }
    }

    private suspend fun beforeGesture(x: Int, y: Int) = withContext(Dispatchers.Main.immediate) {
        val window = controlWindow ?: throw PhoneFailure("overlay_unavailable")
        do {
            window.awaitOperation()
            // Let pending size and position changes settle before checking the physical frame.
            frame()
            frame()
            if (!window.readyToOperate) continue
            if (!window.avoidGesture(x, y)) return@withContext
            frame()
            frame()
        } while (!window.readyToOperate)
    }

    fun afterOperation() { controlWindow?.afterOperation() }
    suspend fun capture(block: suspend () -> android.graphics.Bitmap): android.graphics.Bitmap =
        withContext(Dispatchers.Main.immediate) {
            val window = controlWindow ?: throw PhoneFailure("overlay_unavailable")
            try {
                window.beforeCapture()
                capturing.value = true
                window.awaitCaptureHidden()
                frame()
                frame()
                if (!visible.value || removed) throw PhoneFailure("overlay_unavailable")
                block()
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    capturing.value = false
                    window.capture(false)
                }
            }
        }

    /**
     * Capture for the background screen while the effect draws on it. The border stays; the cursor is
     * hidden and a newer frame is awaited so the model never sees it.
     */
    suspend fun captureOnDisplay(
        screen: PhoneVirtualScreen,
        cursorShown: Boolean,
        block: suspend () -> android.graphics.Bitmap,
    ): android.graphics.Bitmap = withContext(Dispatchers.Main.immediate) {
        if (removed) throw PhoneFailure("overlay_unavailable")
        try {
            val before = screen.frames.value
            capturing.value = true
            if (cursorShown || backgroundMode) {
                frame()
                frame()
                screen.awaitFrameAfter(before, CURSOR_FRAME_TIMEOUT_MS)
            }
            block()
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) { capturing.value = false }
        }
    }

    suspend fun hide() {
        visible.value = false
        controlWindow?.close()
        kotlinx.coroutines.delay(280)
        remove()
    }

    fun remove() {
        if (removed) return
        removed = true
        controlWindow?.close()
        controlScope.cancel()
        controlWindow = null
        removeEffect()
        listOfNotNull(control, question).forEach { view ->
            runCatching { manager?.removeViewImmediate(view) }
            view.disposeComposition()
        }
        control = null
        question = null
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }

    private companion object {
        const val CURSOR_FRAME_TIMEOUT_MS = 400L
    }

    private suspend fun frame() = suspendCancellableCoroutine<Unit> { continuation ->
        val callback = Choreographer.FrameCallback { if (continuation.isActive) continuation.resume(Unit) }
        Choreographer.getInstance().postFrameCallback(callback)
        continuation.invokeOnCancellation { Choreographer.getInstance().removeFrameCallback(callback) }
    }
}

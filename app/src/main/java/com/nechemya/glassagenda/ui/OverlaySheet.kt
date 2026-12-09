package com.nechemya.glassagenda.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.launch
import androidx.glance.appwidget.updateAll
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * Sesame-style: draws the glass sheet in an overlay window straight over the home screen
 * (needs "Display over other apps"). Closes on back, on tapping above it, or when focus
 * leaves (home gesture, opening an event).
 */
object OverlaySheet {
    private var root: View? = null
    private var owner: OverlayOwner? = null

    fun canShow(context: Context) = Settings.canDrawOverlays(context)

    @SuppressLint("ClickableViewAccessibility")
    fun show(context: Context) {
        if (root != null) return
        val app = context.applicationContext
        val wm = app.getSystemService(WindowManager::class.java) ?: return
        val owner = OverlayOwner().also { it.create() }
        val closeSignal = mutableIntStateOf(0)

        val frame = BackFrame(app) { closeSignal.intValue++ }
        frame.setViewTreeLifecycleOwner(owner)
        frame.setViewTreeSavedStateRegistryOwner(owner)

        val compose = ComposeView(app).apply {
            setContent {
                GlassSheet(
                    closeSignal = closeSignal.intValue,
                    onClosed = { hide(app) },
                    onProgress = { setBlur(app, it) },
                ) { p ->
                    AgendaContent(
                        p = p,
                        reloadKey = 0,
                        onAllowCalendar = { openApp(app) },
                        overlayGranted = true,
                        onRequestOverlay = {
                            com.nechemya.glassagenda.data.Prefs.setOverlayWanted(app, false)
                            kotlinx.coroutines.MainScope().launch {
                                com.nechemya.glassagenda.widget.AgendaWidget().updateAll(app)
                            }
                            hide(app)
                        },
                    )
                }
            }
        }
        frame.addView(compose, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Hardware acceleration must be asked for explicitly on windows added outside an Activity.
            // No FLAG_LAYOUT_IN_SCREEN: it made the window ignore the fit-insets rule below and cover the
            // gesture bar, so swipe-home / recents landed on our window instead of the system.
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // Stay clear of the gesture bar so swipe-home / recents still reach the system.
            setFitInsetsTypes(
                android.view.WindowInsets.Type.navigationBars() or android.view.WindowInsets.Type.mandatorySystemGestures()
            )
            setFitInsetsSides(android.view.WindowInsets.Side.BOTTOM)
            gravity = android.view.Gravity.TOP
        }
        if (wm.isCrossWindowBlurEnabled) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = 0
        }
        params = lp
        wm.addView(frame, lp)
        owner.resume()
        root = frame
        this.owner = owner
    }

    private var params: WindowManager.LayoutParams? = null
    private var lastBlur = -1

    /** Blur grows with the sheet (0 → 28dp) and fades as it closes; skipped if the system has blur off. */
    private fun setBlur(context: Context, progress: Float) {
        val v = root ?: return
        val lp = params ?: return
        val wm = context.getSystemService(WindowManager::class.java) ?: return
        if (!wm.isCrossWindowBlurEnabled) return
        val px = (28 * context.resources.displayMetrics.density * progress).toInt()
        if (kotlin.math.abs(px - lastBlur) < 6 && px != 0) return
        lastBlur = px
        lp.blurBehindRadius = px
        runCatching { wm.updateViewLayout(v, lp) }
    }

    fun hide(context: Context) {
        params = null
        lastBlur = -1
        val v = root ?: return
        root = null
        val wm = context.applicationContext.getSystemService(WindowManager::class.java)
        runCatching { wm?.removeViewImmediate(v) }.onFailure { runCatching { wm?.removeView(v) } }
        owner?.destroy()
        owner = null
    }

    private fun openApp(app: Context) {
        hide(app)
        app.startActivity(Intent(app, AgendaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Catches back presses and closes the sheet when the user leaves (home, recents, another app). */
private class BackFrame(context: Context, private val onClose: () -> Unit) : FrameLayout(context) {
    private var hadFocus = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) onClose()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) hadFocus = true
        else if (hadFocus) onClose()
    }
}

/** Minimal lifecycle + saved-state owner so Compose can run outside an Activity. */
private class OverlayOwner : SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

    fun create() {
        controller.performAttach()
        controller.performRestore(null)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    fun resume() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    fun destroy() {
        registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        registry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
}

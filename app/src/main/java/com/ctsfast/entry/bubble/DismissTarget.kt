// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.ctsfast.trigger.TAG
import kotlin.math.roundToInt

/**
 * The "drop here to turn off" target shown near the bottom of the screen while the floating button
 * is dragged, like Messenger chat heads: a round X that grows and turns red when the button is
 * pulled onto it.
 *
 * It has its own overlay window, added *before* the button's so the button is drawn on top of it
 * (a window added mid-drag would cover the button, and re-adding the button would cancel the drag).
 * Between drags its content is GONE, so the window has no surface and costs nothing. It is never
 * touchable, and its window alpha stays at the 0.8 limit of Android 12+ untrusted-touch rules so
 * taps on apps beneath are not blocked while it fades out.
 *
 * Kept cheap to show while dragging: the window only just fits the circle (a full-width translucent
 * window made the system compositor the bottleneck and the drag stutter), and the fade/scale-in only
 * changes view properties of a GPU layer drawn once, so nothing is redrawn per frame.
 */
class DismissTarget(context: Context, private val wm: WindowManager) {
    private val density = context.resources.displayMetrics.density
    private val view = TargetView(context)
    private val params = WindowManager.LayoutParams(
        0, 0,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        alpha = MAX_WINDOW_ALPHA
        title = "CTSFastDismiss"
    }
    private var revealAnim: ValueAnimator? = null

    /** False if the window could not be added; the button then simply cannot be dropped to close. */
    var attached = false
        private set
    private var shown = false

    /** Target centre in screen coordinates (the button's coordinate space), set by [show]. */
    var centerX = 0f
        private set
    var centerY = 0f
        private set

    /** Circle diameter in px while the button is held on it (fully grown). */
    val activeDiameter: Float get() = 2 * RADIUS_DP * density * (1f + MAGNET_GROW)

    /** 0 = idle, 1 = the button is held on the target (bigger, red). */
    var magnet: Float
        get() = view.magnet
        set(value) {
            view.magnet = value
        }

    /** Call before adding the button's window, so the button stays above this one. */
    fun attach() {
        view.visibility = View.GONE
        try {
            wm.addView(view, params)
            attached = true
        } catch (e: Exception) {
            Log.w(TAG, "dismiss target unavailable: ${e.javaClass.simpleName}")
        }
    }

    fun detach() {
        revealAnim?.cancel()
        if (attached) runCatching { wm.removeView(view) }
        attached = false
    }

    /** Places the target for the current [screen] size and fades it in. */
    fun show(screen: Point) {
        if (!attached) return
        centerX = screen.x / 2f
        centerY = screen.y - (CENTER_FROM_BOTTOM_DP * density + navBarInset())
        val size = (WINDOW_DP * density).roundToInt()
        params.width = size
        params.height = size
        params.x = (centerX - size / 2f).roundToInt()
        params.y = (centerY - size / 2f).roundToInt()
        runCatching { wm.updateViewLayout(view, params) }
        shown = true
        // Drawn once into a GPU layer: the fade/scale then only blends that layer, no redraw per frame.
        view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        view.visibility = View.VISIBLE
        animateReveal(1f, SHOW_MS)
    }

    /** Fades the target out, then drops its surface. */
    fun hide() {
        if (!attached || !shown) return
        shown = false
        animateReveal(0f, HIDE_MS)
    }

    private fun animateReveal(to: Float, durationMs: Long) {
        revealAnim?.cancel()
        revealAnim = ValueAnimator.ofFloat(view.reveal, to).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                view.reveal = it.animatedValue as Float
                if (!shown && view.reveal == 0f) {
                    view.visibility = View.GONE
                    view.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            }
            start()
        }
    }

    private fun navBarInset(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        wm.currentWindowMetrics.windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom
    } else {
        0
    }

    @SuppressLint("ViewConstructor")
    private class TargetView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private val radius = RADIUS_DP * density
        private val argb = ArgbEvaluator()

        /**
         * 0 = hidden, 1 = fully shown: fades the target in and scales it up a little. Only view
         * properties change, so no redraw (the content sits in a GPU layer while shown).
         */
        var reveal = 0f
            set(value) {
                field = value
                alpha = value
                val scale = REVEAL_SCALE + (1f - REVEAL_SCALE) * value
                scaleX = scale
                scaleY = scale
            }
        var magnet = 0f
            set(value) {
                field = value
                invalidate()
            }

        private val circle = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = 0x8CFFFFFF.toInt()
        }
        /** The X: a light stroke, slightly see-through, so it does not look heavy on the light circle. */
        private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.75f * density
            strokeCap = Paint.Cap.ROUND
            color = 0xD9FFFFFF.toInt()
        }

        override fun onDraw(canvas: Canvas) {
            val r = radius * (1f + MAGNET_GROW * magnet)
            val cx = width / 2f
            val cy = height / 2f
            circle.color = argb.evaluate(magnet, IDLE_COLOR, ACTIVE_COLOR) as Int
            circle.setShadowLayer(r * 0.15f, 0f, r * 0.06f, 0x26000000)
            canvas.drawCircle(cx, cy, r, circle)
            canvas.drawCircle(cx, cy, r, ring)
            val arm = r * 0.28f
            canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, cross)
            canvas.drawLine(cx - arm, cy + arm, cx + arm, cy - arm, cross)
        }
    }

    companion object {
        /** Highest window alpha that still lets touches through to other apps (Android 12+). */
        private const val MAX_WINDOW_ALPHA = 0.8f
        private const val RADIUS_DP = 24
        /** Target centre above the bottom edge (plus the navigation bar). */
        private const val CENTER_FROM_BOTTOM_DP = 80
        /** Square window around the target: the grown circle (about 62 dp) plus its shadow. */
        private const val WINDOW_DP = 84
        private const val MAGNET_GROW = 0.3f
        /** The target scales up from this while fading in. */
        private const val REVEAL_SCALE = 0.7f
        private const val SHOW_MS = 180L
        private const val HIDE_MS = 150L
        /** Idle circle: a light, see-through grey (like Messenger), not a heavy dark disc. */
        private const val IDLE_COLOR = 0x263C4043
        private const val ACTIVE_COLOR = 0xFFEA4335.toInt()

        /** Button centre closer than this to the target centre snaps onto it... */
        const val ENTER_RADIUS_DP = 52
        /** ...and must be pulled further than this to come off again (no jitter at the edge). */
        const val EXIT_RADIUS_DP = 80
        /** Held on the target, the button is scaled so its height is this share of [activeDiameter]. */
        const val HELD_BUTTON_FILL = 0.8f
        /** ...and faded to this opacity, so the X shows it is about to go. */
        const val HELD_BUTTON_ALPHA = 0.7f
        /** Fling to dismiss: minimum downward speed (dp/s), a deliberate throw rather than a quick drag... */
        const val FLING_MIN_VELOCITY_DP = 2000
        /** ...and how far off-centre the throw may cross the target's height (about the X's own width). */
        const val FLING_HALF_WIDTH_DP = 48
    }
}

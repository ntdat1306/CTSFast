// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.Gravity
import android.view.SurfaceControl
import android.view.View
import android.view.WindowManager
import com.ctsfast.trigger.TAG
import java.util.concurrent.Executor
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The orb's full halo as the design draws it ("Quầng khuếch tán" and the milk shell's shadow,
 * [BubblePainter.drawDesignHalo]), in its own overlay window under the button's.
 *
 * The halo spreads about 1.2 diameters round the orb, but the button's window takes every touch on
 * it: sized for the halo, it would swallow taps all round the bubble. This window is never
 * touchable, and its window alpha stays at the 0.8 limit of Android 12+ untrusted-touch rules (the
 * halo is drawn 1 / 0.8 stronger to make up for it), so taps on it still reach the app beneath.
 *
 * It is drawn once per size, then only moved: the service places it with the button and copies the
 * button's opacity and scale onto it (view properties, no redraw).
 */
class HaloWindow(context: Context, private val wm: WindowManager) {
    private val view = HaloView(context)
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
        title = "CTSFastHalo"
    }

    /** False if the window could not be added; the button then draws its own smaller halo. */
    var attached = false
        private set
    /** There is an orb to put a halo round (the round style). */
    private var shown = false
    /** Size or visibility changed since the last layout. */
    private var dirty = false

    /** Call before adding the button's window, so the button stays above this one. */
    fun attach() {
        view.visibility = View.GONE
        try {
            wm.addView(view, params)
            attached = true
        } catch (e: Exception) {
            Log.w(TAG, "halo window unavailable: ${e.javaClass.simpleName}")
        }
    }

    fun detach() {
        if (attached) runCatching { wm.removeView(view) }
        attached = false
    }

    /** Tints the halo with the button's [color] ([BubblePainter.setHaloTint]); one redraw when it changes. */
    fun setTint(color: Int) {
        if (view.painter.setHaloTint(color)) view.invalidate()
    }

    /** Sizes the halo for an orb [diameter] px across, or removes it (null: the edge style). */
    fun setDiameter(diameter: Float?) {
        if (!attached) return
        if (diameter == null) {
            shown = false
            view.visibility = View.GONE
            return
        }
        shown = true
        val size = ceil(2f * BubblePainter.DESIGN_HALO_EXTENT * diameter).toInt()
        if (params.width != size) {
            params.width = size
            params.height = size
            dirty = true
        }
        if (view.diameter != diameter) {
            view.diameter = diameter
            view.invalidate()
        }
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
            dirty = true
        }
    }

    /**
     * Centres the halo on the orb at ([cx], [cy]) in screen coordinates and gives it the button's
     * [alpha] and scale. Only a move or resize goes through the window manager.
     */
    fun follow(cx: Float, cy: Float, alpha: Float, scaleX: Float, scaleY: Float) {
        if (!attached || !shown) return
        view.alpha = alpha
        view.scaleX = scaleX
        view.scaleY = scaleY
        val x = (cx - params.width / 2f).roundToInt()
        val y = (cy - params.height / 2f).roundToInt()
        if (dirty || x != params.x || y != params.y) {
            params.x = x
            params.y = y
            dirty = false
            runCatching { wm.updateViewLayout(view, params) }
        }
    }

    /**
     * Hides the halo before CTS takes its screenshot: window alpha 0 and an empty frame. Returns true
     * if [onGone] will be called (on [executor]) once SurfaceFlinger has applied that frame; false if
     * there is nothing to wait for (no halo shown, or Android 12 and older, where the caller waits a
     * few frames anyway).
     */
    fun hideForCapture(executor: Executor, onGone: () -> Unit): Boolean {
        if (!attached || !shown) return false
        view.contentHidden = true
        params.alpha = 0f
        runCatching { wm.updateViewLayout(view, params) }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val surface = view.rootSurfaceControl ?: return false
        val t = SurfaceControl.Transaction()
        t.addTransactionCommittedListener(executor) { onGone() }
        surface.applyTransactionOnDraw(t)
        return true
    }

    /** Shows the halo again after [hideForCapture]. */
    fun restoreAfterCapture() {
        if (!attached || !view.contentHidden) return
        view.contentHidden = false
        params.alpha = MAX_WINDOW_ALPHA
        runCatching { wm.updateViewLayout(view, params) }
    }

    @SuppressLint("ViewConstructor")
    private class HaloView(context: Context) : View(context) {
        val painter = BubblePainter(context)
        var diameter = 0f
        var contentHidden = false
            set(value) {
                field = value
                invalidate()
            }

        override fun onDraw(canvas: Canvas) {
            if (contentHidden || diameter <= 0f) return
            painter.drawDesignHalo(canvas, width / 2f, height / 2f, diameter, alphaScale = 1f / MAX_WINDOW_ALPHA)
        }
    }

    private companion object {
        /** Highest window alpha that still lets touches through to other apps (Android 12+). */
        const val MAX_WINDOW_ALPHA = 0.8f
    }
}

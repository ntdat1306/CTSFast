// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import com.ctsfast.trigger.TAG
import kotlin.math.roundToInt

/**
 * The "drop here to turn off" target shown near the bottom of the screen while the floating button
 * is dragged, like Messenger chat heads: a dark round X labelled "Kéo vào đây để tắt" that grows
 * into a red circle with a soft red ring when the button is pulled onto it ("Thả để tắt nút nổi").
 *
 * It has its own overlay window, added *before* the button's so the button is drawn on top of it
 * (a window added mid-drag would cover the button, and re-adding the button would cancel the drag).
 * Between drags its content is GONE, so the window has no surface and costs nothing. It is never
 * touchable, and its window alpha stays at the 0.8 limit of Android 12+ untrusted-touch rules so
 * taps on apps beneath are not blocked while it fades out.
 *
 * Kept cheap to show while dragging: the window only just fits the circle and its label (a
 * full-width translucent window, such as the design's dark scrim along the bottom, made the system
 * compositor the bottleneck and the drag stutter, so the label sits on its own small dark pill
 * instead), and the fade/scale-in only changes view properties of a GPU layer drawn once, so
 * nothing is redrawn per frame. With "Hiện chữ hướng dẫn" off there is no label, only the circle.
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

    /** Places the target for the current [screen] size and fades it in, with its [label] or without. */
    fun show(screen: Point, label: Boolean = true) {
        if (!attached) return
        centerX = screen.x / 2f
        centerY = screen.y - (CENTER_FROM_BOTTOM_DP * density + navBarInset())
        view.showLabel = label
        // At least the circle and its ring; wider and taller as the label grows with the font size.
        params.width = maxOf((WINDOW_WIDTH_DP * density).roundToInt(), if (label) view.labelWidth() else 0)
        params.height = view.neededHeight()
        params.x = (centerX - params.width / 2f).roundToInt()
        params.y = (centerY - CIRCLE_TOP_DP * density).roundToInt()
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
        private val circleTop = CIRCLE_TOP_DP * density
        private val argb = ArgbEvaluator()

        init {
            // Reveal scales around the circle, not the middle of the window (the label hangs below it).
            pivotY = circleTop
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            pivotX = w / 2f
            pivotY = circleTop
        }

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

        /** The "Kéo vào đây để tắt" / "Thả để tắt nút nổi" pill under the circle ("Hiện chữ hướng dẫn"). */
        var showLabel = true
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }

        private val circle = Paint(Paint.ANTI_ALIAS_FLAG)
        private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
        /** The X: 22 dp, white, round ends. */
        private val cross = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
            strokeCap = Paint.Cap.ROUND
        }
        private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = IDLE_COLOR }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 13f, resources.displayMetrics)
            typeface = Typeface.create(Typeface.DEFAULT, 600, false)
            textAlign = Paint.Align.CENTER
        }

        override fun onDraw(canvas: Canvas) {
            val m = magnet
            val r = radius * (1f + MAGNET_GROW * m)
            val cx = width / 2f
            val cy = circleTop
            if (m > 0f) {
                halo.color = withAlpha(ACTIVE_COLOR, (HALO_ALPHA * m).roundToInt())
                canvas.drawCircle(cx, cy, r + HALO_RING_DP * density * m, halo)
            }
            circle.color = argb.evaluate(m, IDLE_COLOR, ACTIVE_COLOR) as Int
            canvas.drawCircle(cx, cy, r, circle)
            ring.color = withAlpha(Color.WHITE, (RING_ALPHA * (1f - m)).roundToInt())
            canvas.drawCircle(cx, cy, r - ring.strokeWidth / 2f, ring)
            // The X gives way to the button that comes to sit in the circle.
            cross.color = withAlpha(Color.WHITE, (255 * (1f - m)).roundToInt())
            val arm = CROSS_ARM_DP * density
            canvas.drawLine(cx - arm, cy - arm, cx + arm, cy + arm, cross)
            canvas.drawLine(cx - arm, cy + arm, cx + arm, cy - arm, cross)
            if (!showLabel) return

            val label = if (m < 0.5f) IDLE_LABEL else HELD_LABEL
            val h = pillHeight()
            val top = cy + r + LABEL_GAP_DP * density
            val half = text.measureText(label) / 2f + PILL_PAD_DP * density
            canvas.drawRoundRect(cx - half, top, cx + half, top + h, h / 2f, h / 2f, pill)
            val fm = text.fontMetrics
            canvas.drawText(label, cx, top + h / 2f - (fm.ascent + fm.descent) / 2f, text)
        }

        /** The label's pill: 24 dp, or taller with a large font size. */
        private fun pillHeight(): Float {
            val fm = text.fontMetrics
            return maxOf(24f * density, fm.descent - fm.ascent + 6f * density)
        }

        /** Width the longer label's pill needs, plus a small margin, in px. */
        fun labelWidth(): Int =
            (maxOf(text.measureText(IDLE_LABEL), text.measureText(HELD_LABEL)) + 2 * PILL_PAD_DP * density + 8 * density)
                .roundToInt()

        /** Height from the window top to below the label (if shown) under the grown circle, in px. */
        fun neededHeight(): Int {
            val grownR = radius * (1f + MAGNET_GROW)
            val label = if (showLabel) LABEL_GAP_DP * density + pillHeight() else HALO_RING_DP * density
            return (circleTop + grownR + label + 4 * density).roundToInt()
        }

        private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)
    }

    companion object {
        /** Highest window alpha that still lets touches through to other apps (Android 12+). */
        private const val MAX_WINDOW_ALPHA = 0.8f
        /** Idle circle 56 dp; held, it grows to 76 dp ([MAGNET_GROW]) with an 8 dp red ring round it. */
        private const val RADIUS_DP = 28
        private const val MAGNET_GROW = 76f / 56f - 1f
        private const val HALO_RING_DP = 8
        private const val CROSS_ARM_DP = 5.5f
        /** Target centre above the bottom edge (plus the navigation bar). */
        private const val CENTER_FROM_BOTTOM_DP = 80
        /**
         * Window: the grown circle and its ring (46 dp each side of the centre, placed [CIRCLE_TOP_DP]
         * down), the label pill below it, and at least this width (more if the label needs it).
         */
        private const val WINDOW_WIDTH_DP = 168
        private const val CIRCLE_TOP_DP = 50
        private const val LABEL_GAP_DP = 10
        private const val PILL_PAD_DP = 10
        private const val IDLE_LABEL = "Kéo vào đây để tắt"
        private const val HELD_LABEL = "Thả để tắt nút nổi"
        /** The target scales up from this while fading in. */
        private const val REVEAL_SCALE = 0.7f
        private const val SHOW_MS = 180L
        private const val HIDE_MS = 150L
        /** Idle: ink at 72% (the label pill too); held: the danger red. */
        private const val IDLE_COLOR = 0xB812141A.toInt()
        private const val ACTIVE_COLOR = 0xFFC4302B.toInt()
        /** White ring of the idle circle (40%) and the red ring of the held one (28%). */
        private const val RING_ALPHA = 0x66
        private const val HALO_ALPHA = 0x47

        /** Button centre closer than this to the target centre snaps onto it... */
        const val ENTER_RADIUS_DP = 96
        /** ...and must be pulled further than this to come off again (no jitter at the edge). */
        const val EXIT_RADIUS_DP = 128
        /** Held on the target, the button is scaled so its height is this share of [activeDiameter] (56 of 76 dp)... */
        const val HELD_BUTTON_FILL = 56f / 76f
        /** ...at this opacity. */
        const val HELD_BUTTON_ALPHA = 1f
        /** Fling to dismiss: minimum downward speed (dp/s), a deliberate throw rather than a quick drag... */
        const val FLING_MIN_VELOCITY_DP = 2000
        /** ...and how far off-centre the throw may cross the target's height (about the X's own width). */
        const val FLING_HALF_WIDTH_DP = 48
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.animation.AccelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import com.ctsfast.R
import com.ctsfast.settings.Appearance
import com.ctsfast.trigger.TAG
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * "Menu nhanh": a tap on the floating button fans its actions out round it, as AssistiveTouch does
 * on iPhone. Each action is a round tile with its icon, on an arc that opens
 * towards the middle of the screen (turned up or down when the button is near the top or the bottom);
 * the button itself turns into a close disc. A touch beside the tiles, on the close disc, or Back
 * closes it.
 *
 * Its own full-screen overlay window, added on opening and removed on closing, so nothing is left on
 * the screen while the menu is shut. Above the button's window: the screen is dimmed round it.
 */
class QuickMenu(
    private val context: Context,
    private val wm: WindowManager,
    /** An action was picked; the menu is already off the screen (see [MenuView.pick]). */
    private val onPick: (Int) -> Unit,
    /** The menu is gone (picked or closed). */
    private val onGone: () -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private var view: MenuView? = null

    val isOpen: Boolean get() = view != null

    /**
     * Opens the menu with [actions] (ACTION_*, top to bottom) round the button's centre ([cx], [cy],
     * screen px), whose orb is [buttonDiameter] across. [top] and [bottom]: the band between the
     * status and navigation bars the tiles must stay in; [screenW] x [screenH]: the screen.
     */
    fun open(
        actions: List<Int>, cx: Float, cy: Float, buttonDiameter: Float, top: Int, bottom: Int, screenW: Int, screenH: Int,
        /** The tiles' distance from the button's centre, in dp ("Khoảng cách tới nút", see [distanceDp]). */
        distanceDp: Float = RADIUS_DP,
        /** How big the tiles are, in dp ("Cỡ ô"). */
        tileDp: Float = TILE_DP,
    ) {
        if (view != null || actions.isEmpty()) return
        val v = MenuView(context, actions, buttonDiameter, distanceDp, tileDp)
        v.place(cx, cy, top.toFloat(), bottom.toFloat(), screenW.toFloat())
        val params = WindowManager.LayoutParams(
            screenW, screenH,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Focusable so Back closes it (the menu is open for a moment, the app beneath gets its
            // focus back right after).
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            title = "CTSFastMenu"
        }
        try {
            wm.addView(v, params)
        } catch (e: Exception) {
            Log.w(TAG, "quick menu unavailable: ${e.javaClass.simpleName}")
            return
        }
        view = v
        v.reveal(open = true)
    }

    /** Closes the menu, animated (a touch beside it, Back) or at once ([animated] false). */
    fun close(animated: Boolean = true) {
        val v = view ?: return
        if (animated) {
            v.reveal(open = false)
        } else {
            remove(v)
        }
    }

    private fun remove(v: MenuView) {
        v.stopAnimation()
        runCatching { wm.removeView(v) }
        if (view === v) {
            view = null
            onGone()
        }
    }

    /**
     * Shows an empty frame, waits until the screen really has it (so a screenshot taken next, by
     * Circle to Search, has no menu in it), then removes the window and runs [then].
     */
    private fun vanishThen(v: MenuView, then: () -> Unit) {
        var done = false
        val go = Runnable {
            if (done) return@Runnable
            done = true
            remove(v)
            then()
        }
        v.blank = true
        v.invalidate()
        val surface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) v.rootSurfaceControl else null
        if (surface != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val t = SurfaceControl.Transaction()
            t.addTransactionCommittedListener(context.mainExecutor) { go.run() }
            surface.applyTransactionOnDraw(t)
            v.postDelayed(go, VANISH_TIMEOUT_MS)
        } else {
            val choreographer = Choreographer.getInstance()
            choreographer.postFrameCallback { choreographer.postFrameCallback { choreographer.postFrameCallback { go.run() } } }
        }
    }

    /** One action of the menu: the way out from the button, and where its tile is once open. */
    private class Item(val action: Int, val icon: Drawable?) {
        var dirX = 0f
        var dirY = 0f
        /** From the button's centre to the tile's: the arc's radius, unless the tile had to be pushed in. */
        var dist = 0f
        var x = 0f
        var y = 0f
    }

    @SuppressLint("ViewConstructor")
    private inner class MenuView(context: Context, actions: List<Int>, buttonDiameter: Float, distanceDp: Float, tileDp: Float) : View(context) {
        private val dark: Boolean = run {
            Appearance.ensureLoaded(context)
            val system = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            Appearance.isDark(system)
        }
        private val surface = if (dark) 0xFF20242D.toInt() else Color.WHITE
        private val ink2 = if (dark) 0xFFB9BFCC.toInt() else 0xFF545B6B.toInt()
        private val scrimAlpha = if (dark) 0.55f else 0.38f

        private val items = actions.map { action ->
            Item(action, runCatching { context.getDrawable(iconOf(action)) }.getOrNull()?.mutate())
        }
        private val tile = tileDp * density
        private val closeRadius = max(CLOSE_MIN_DP * density, buttonDiameter / 2f)
        private val baseRadius = max(distanceDp, minDistanceDp(actions.size, buttonDiameter / density, tileDp)) * density
        private var cx = 0f
        private var cy = 0f

        /** 0 shut, 1 open; per tile it runs a little behind the one before ([STAGGER]). */
        private var t = 0f
        private var opening = true
        private var anim: ValueAnimator? = null
        /** Drawing nothing: on its way off the screen before Circle to Search looks at it. */
        var blank = false
        private var pressed = -1
        private var picked = false

        private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surface }
        private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = surface }
        private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink2
            style = Paint.Style.STROKE
            strokeWidth = 2.2f * density
            strokeCap = Paint.Cap.ROUND
        }
        private val overshoot = OvershootInterpolator(1.5f)

        init {
            isFocusable = true
            isFocusableInTouchMode = true
            // Soft shadows under the tiles (drawn on the GPU since Android 9).
            shadowPaint.setShadowLayer(10f * density, 0f, 3f * density, Color.argb(if (dark) 120 else 60, 0, 0, 0))
            contentDescription = "Menu nhanh"
        }

        /**
         * Lays the tiles out on an arc round ([x], [y]) that opens away from the nearest side edge.
         * Near the top or the bottom it is turned (as little as needed), and if that is not enough
         * its tiles close up on a wider arc, so every tile stays between [top] and [bottom].
         */
        fun place(x: Float, y: Float, top: Float, bottom: Float, width: Float) {
            // Right where the button is; only moved in as far as it takes to be whole on the screen.
            cx = x.coerceIn(closeRadius, width - closeRadius)
            cy = y
            val n = items.size
            val inward = if (cx > width / 2f) PI.toFloat() else 0f
            // Left of the button (pointing at π), angles grow upwards on the screen; on the right,
            // downwards: either way the first action is the top one.
            val sign = if (inward == 0f) 1f else -1f
            val baseStep = rad(if (n <= 2) STEP_FEW_DEG else STEP_DEG)
            var best = Triple(baseStep, 0f, baseRadius)
            var bestOver = Float.MAX_VALUE
            search@ for (scale in STEP_SCALES) {
                val step = baseStep * scale
                // Neighbours keep the same distance between them on the tighter arc.
                val r = if (n == 1) baseRadius else baseRadius * sin(baseStep / 2f) / sin(step / 2f)
                for (k in 0..(MAX_TURN_DEG / TURN_STEP_DEG)) {
                    for (s in if (k == 0) intArrayOf(1) else intArrayOf(1, -1)) {
                        val turn = rad(s * k * TURN_STEP_DEG.toFloat())
                        layout(inward, sign, step, turn, r)
                        val over = overflow(top, bottom, width)
                        if (over < bestOver - 0.5f) {
                            bestOver = over
                            best = Triple(step, turn, r)
                        }
                        if (over <= 0f) break@search
                    }
                }
            }

            layout(inward, sign, best.first, best.second, best.third)
            // Nothing fitted (a tight corner, a short screen): tiles past the margin are pushed in.
            if (bestOver > 0f) pushInside(top, bottom, width)
        }

        private fun rad(deg: Float) = deg * PI.toFloat() / 180f

        /** Puts the tiles on the arc: [step] apart, [turn] off the way in, [r] out. */
        private fun layout(inward: Float, sign: Float, step: Float, turn: Float, r: Float) {
            val n = items.size
            items.forEachIndexed { i, item ->
                val a = inward + sign * ((i - (n - 1) / 2f) * step) + turn
                item.dirX = cos(a)
                item.dirY = sin(a)
                item.dist = r
                item.x = cx + item.dirX * r
                item.y = cy + item.dirY * r
            }
        }

        /** Moves each tile that reaches past the margin back inside it, on the way out to its new place. */
        private fun pushInside(top: Float, bottom: Float, width: Float) {
            val m = EDGE_GAP_DP * density
            val half = tile / 2f
            items.forEach { item ->
                item.x = item.x.coerceIn(m + half, max(m + half, width - m - half))
                item.y = item.y.coerceIn(top + m + half, max(top + m + half, bottom - m - half))
                val dx = item.x - cx
                val dy = item.y - cy
                item.dist = hypot(dx, dy)
                if (item.dist > 0f) {
                    item.dirX = dx / item.dist
                    item.dirY = dy / item.dist
                }
            }
        }

        /** How far the tiles reach past the band they must stay in, all added up (px). */
        private fun overflow(top: Float, bottom: Float, width: Float): Float {
            val m = EDGE_GAP_DP * density
            val half = tile / 2f
            var over = 0f
            items.forEach { item ->
                over += max(0f, top + m - (item.y - half))
                over += max(0f, (item.y + half) - (bottom - m))
                over += max(0f, m - (item.x - half))
                over += max(0f, (item.x + half) - (width - m))
            }
            return over
        }

        fun reveal(open: Boolean) {
            if (!open && !opening) return
            opening = open
            anim?.cancel()
            anim = ValueAnimator.ofFloat(t, if (open) 1f else 0f).apply {
                duration = if (open) OPEN_MS else CLOSE_MS
                interpolator = if (open) LinearInterpolator() else AccelerateInterpolator(1.4f)
                addUpdateListener {
                    t = it.animatedValue as Float
                    invalidate()
                }
                if (!open) {
                    addListener(object : AnimatorListenerAdapter() {
                        private var cancelled = false
                        override fun onAnimationCancel(animation: Animator) {
                            cancelled = true
                        }
                        override fun onAnimationEnd(animation: Animator) {
                            if (!cancelled) remove(this@MenuView)
                        }
                    })
                }
                start()
            }
            if (open) {
                requestFocus()
                sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            }
        }

        fun stopAnimation() {
            anim?.removeAllListeners()
            anim?.cancel()
        }

        /** How far tile [i] is out, 0..~1.1 (overshooting a little as it lands while opening). */
        private fun progress(i: Int): Float {
            if (!opening) return t
            val span = 1f + STAGGER * (items.size - 1)
            val local = ((t * span - i * STAGGER)).coerceIn(0f, 1f)
            return overshoot.getInterpolation(local)
        }

        override fun onDraw(canvas: Canvas) {
            if (blank) return
            val fade = if (opening) min(1f, t * 1.6f) else t
            canvas.drawColor(Color.argb((scrimAlpha * fade * 255).toInt(), 0, 0, 0))

            // The button, turned into a close disc: an X that turns as it comes.
            canvas.save()
            canvas.translate(cx, cy)
            canvas.rotate(-90f * (1f - fade))
            tilePaint.alpha = (255 * fade).toInt()
            shadowPaint.alpha = (255 * fade).toInt()
            canvas.drawCircle(0f, 0f, closeRadius, shadowPaint)
            canvas.drawCircle(0f, 0f, closeRadius, tilePaint)
            val arm = closeRadius * 0.32f
            crossPaint.alpha = (255 * fade).toInt()
            canvas.drawLine(-arm, -arm, arm, arm, crossPaint)
            canvas.drawLine(-arm, arm, arm, -arm, crossPaint)
            canvas.restore()

            items.forEachIndexed { i, item ->
                val p = progress(i)
                if (p <= 0f) return@forEachIndexed
                val alpha = (255 * min(1f, p * 1.8f).coerceAtMost(1f)).toInt()
                val x = cx + item.dirX * item.dist * p
                val y = cy + item.dirY * item.dist * p
                val scale = (0.35f + 0.65f * p) * if (i == pressed) PRESSED_SCALE else 1f
                val r = tile / 2f * scale
                shadowPaint.alpha = alpha
                tilePaint.alpha = alpha
                canvas.drawCircle(x, y, r, shadowPaint)
                canvas.drawCircle(x, y, r, tilePaint)
                item.icon?.let { d ->
                    val half = tile * (ICON_DP / TILE_DP) / 2f * scale
                    d.setBounds((x - half).toInt(), (y - half).toInt(), (x + half).toInt(), (y + half).toInt())
                    d.alpha = alpha
                    d.draw(canvas)
                }
            }
        }

        /** The tile under ([x], [y]), with a little room round it, or -1. */
        private fun hit(x: Float, y: Float): Int {
            val reach = tile / 2f + HIT_SLOP_DP * density
            items.forEachIndexed { i, item ->
                if (hypot(x - item.x, y - item.y) <= reach) return i
            }
            return -1
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (picked) return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressed = if (opening) hit(e.x, e.y) else -1
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val now = hit(e.x, e.y)
                    if (now != pressed && pressed != -1) {
                        pressed = -1
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val i = pressed
                    pressed = -1
                    if (i >= 0 && hit(e.x, e.y) == i) pick(items[i].action) else reveal(open = false)
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressed = -1
                    invalidate()
                }
            }
            return true
        }

        /** An action picked: the menu leaves the screen first, then the action runs. */
        private fun pick(action: Int) {
            picked = true
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            stopAnimation()
            vanishThen(this) { onPick(action) }
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP && !picked) reveal(open = false)
                return true
            }
            return super.dispatchKeyEvent(event)
        }
    }

    companion object {
        /** The actions the menu offers, in Settings' order (all but "Không làm gì"). */
        val CHOICES: List<Int> = listOf(
            BubbleSettings.ACTION_CTS,
            BubbleSettings.ACTION_TEXT,
            BubbleSettings.ACTION_GEMINI,
            BubbleSettings.ACTION_SETTINGS,
        )

        fun labelOf(action: Int): String = when (action) {
            BubbleSettings.ACTION_CTS -> "Circle to Search"
            BubbleSettings.ACTION_TEXT -> "Dịch câu"
            BubbleSettings.ACTION_GEMINI -> "Gemini"
            else -> "Cài đặt"
        }

        /**
         * The closest the tiles ([tileDp] across) may sit to the button's centre (dp), [count] of them
         * round a button [buttonDiameterDp] across: [TILE_GAP_DP] clear of each other and of the close disc.
         */
        fun minDistanceDp(count: Int, buttonDiameterDp: Float, tileDp: Float = TILE_DP): Float {
            val disc = max(CLOSE_MIN_DP, buttonDiameterDp / 2f) + tileDp / 2f + TILE_GAP_DP
            if (count < 2) return disc
            val step = (if (count <= 2) STEP_FEW_DEG else STEP_DEG) * PI.toFloat() / 180f
            return max(disc, (tileDp + TILE_GAP_DP) / (2f * sin(step / 2f)))
        }

        /**
         * "Khoảng cách tới nút" ([distancePct]) in dp, for tiles [tilePct] of the standard size: the arc
         * grows with the tiles, so a given % leaves the same room between them at any size.
         */
        fun distanceDp(distancePct: Float, tilePct: Float): Float = RADIUS_DP * distancePct / 100f * tilePct / 100f

        fun iconOf(action: Int): Int = when (action) {
            BubbleSettings.ACTION_CTS -> R.drawable.ic_action_cts
            BubbleSettings.ACTION_TEXT -> R.drawable.ic_action_text
            BubbleSettings.ACTION_GEMINI -> R.drawable.ic_provider_gemini
            else -> R.drawable.ic_action_settings
        }

        /**
         * Tiles at 100 %: 56 dp, as the round button at 100 % ([BubbleSettings.CIRCLE_DIAMETER_DP]), so
         * the same % in "Cỡ ô" and "Kích thước" is the same size. Their icons 28, on an arc 104 dp from
         * the button's centre at 100 % distance.
         */
        const val TILE_DP = BubbleSettings.CIRCLE_DIAMETER_DP.toFloat()
        const val ICON_DP = 28f
        const val RADIUS_DP = 104f
        /** Between neighbouring tiles on the arc; two tiles sit a little closer. */
        const val STEP_DEG = 50f
        const val STEP_FEW_DEG = 46f
        /** Tighter arcs tried, as shares of the step, when the menu does not fit by turning alone. */
        private val STEP_SCALES = floatArrayOf(1f, 0.85f, 0.72f, 0.6f, 0.5f, 0.42f)
        private const val CLOSE_MIN_DP = 22f
        /** The least room between two tiles, and between a tile and the close disc, at any distance. */
        private const val TILE_GAP_DP = 4f
        private const val EDGE_GAP_DP = 8f
        private const val MAX_TURN_DEG = 60
        private const val TURN_STEP_DEG = 5
        private const val HIT_SLOP_DP = 8f
        private const val PRESSED_SCALE = 0.9f
        /** Each tile starts this share of the opening after the one before it. */
        private const val STAGGER = 0.12f
        private const val OPEN_MS = 380L
        private const val CLOSE_MS = 170L
        private const val VANISH_TIMEOUT_MS = 200L
    }
}

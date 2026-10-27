// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig

/** Floating edge button settings. Stored in the same prefs file as [TriggerConfig]. */
data class BubbleSettings(
    /** [STYLE_EDGE] slim edge handle or [STYLE_CIRCLE] Messenger-style round bubble. */
    val style: Int,
    /** ARGB colour, or [COLOR_SYSTEM] for the system accent colour. Resolve with [resolveColor]. */
    val color: Int,
    /** 0 = left edge, 1 = right edge. */
    val side: Int,
    /** Vertical position as a fraction of the free screen height, so it survives rotation. */
    val yFraction: Float,
    val sizePct: Int,
    val idleOpacityPct: Int,
    /** Hide the button (window alpha 0) for a couple of frames before triggering so CTS doesn't capture it. */
    val hideFromCapture: Boolean,
    /** How long the button stays hidden after a tap. */
    val restoreMs: Int,
    /** Bring the button back when CTS closes instead of after [restoreMs]; needs Usage access. */
    val restoreOnCtsClose: Boolean,
    val startOnBoot: Boolean,
    /**
     * Circle style only: position relative to the screen edge, in % of the bubble's diameter (same on
     * left and right): positive pushes it past the edge, negative moves it in. See [circleEdgeShift].
     */
    val edgeHidePct: Int,
    /** Dragging shows an X at the bottom; dropping or flinging the button onto it turns it off. */
    val dragToDismiss: Boolean,
    /** Draw the colour as a gradient (see [gradientFor]) instead of a flat fill. */
    val gradient: Boolean,
    /** Circle style only: "liquid glass" bubble; off, a plain filled circle. */
    val glass: Boolean,
) {
    companion object {
        const val KEY_ENABLED = "bubble_enabled"
        const val KEY_STYLE = "bubble_style"
        const val KEY_COLOR = "bubble_color"
        const val KEY_SIDE = "bubble_side"
        const val KEY_Y = "bubble_y_fraction"
        const val KEY_SIZE = "bubble_size_pct"
        const val KEY_OPACITY = "bubble_opacity_pct"
        const val KEY_HIDE_CAPTURE = "bubble_hide_capture"
        const val KEY_RESTORE_MS = "bubble_restore_ms"
        const val KEY_RESTORE_ON_CTS_CLOSE = "bubble_restore_on_cts_close"
        const val KEY_START_ON_BOOT = "bubble_start_on_boot"
        const val KEY_EDGE_HIDE = "bubble_edge_hide_pct"
        const val KEY_DRAG_DISMISS = "bubble_drag_dismiss"
        const val KEY_GRADIENT = "bubble_gradient"
        const val KEY_GLASS = "bubble_glass"

        const val STYLE_EDGE = 0
        const val STYLE_CIRCLE = 1
        const val DEFAULT_STYLE = STYLE_EDGE

        /** Sentinel (fully transparent, never a real choice) meaning "follow the system accent". */
        const val COLOR_SYSTEM = 0
        /** Sentinel (fully transparent, never a real choice) meaning "Google logo colours". */
        const val COLOR_GOOGLE = 1
        const val DEFAULT_COLOR = 0xFF1A73E8.toInt()

        // Official Google logo colours.
        const val GOOGLE_BLUE = 0xFF4285F4.toInt()
        const val GOOGLE_RED = 0xFFEA4335.toInt()
        const val GOOGLE_YELLOW = 0xFFFBBC05.toInt()
        const val GOOGLE_GREEN = 0xFF34A853.toInt()
        /**
         * Circle style: colours around the centre, clockwise from 3 o'clock (sweep gradient), laid out
         * like the gradient "G" icon: blue right, green bottom, yellow left, red top.
         */
        val GOOGLE_SWEEP = intArrayOf(GOOGLE_BLUE, GOOGLE_GREEN, GOOGLE_YELLOW, GOOGLE_RED, GOOGLE_BLUE)
        /** Edge style: the same colours top to bottom along the pill. */
        val GOOGLE_LINEAR = intArrayOf(GOOGLE_RED, GOOGLE_YELLOW, GOOGLE_GREEN, GOOGLE_BLUE)

        /**
         * Gradient off: the same four colours as solid blocks with hard edges (repeated colour at the
         * same position), each centred where the gradient puts it. Circle: quarter segments around
         * the centre, blue centred at 3 o'clock.
         */
        val GOOGLE_SEGMENT_COLORS = intArrayOf(
            GOOGLE_BLUE, GOOGLE_BLUE, GOOGLE_GREEN, GOOGLE_GREEN, GOOGLE_YELLOW, GOOGLE_YELLOW,
            GOOGLE_RED, GOOGLE_RED, GOOGLE_BLUE, GOOGLE_BLUE,
        )
        val GOOGLE_SEGMENT_STOPS = floatArrayOf(0f, 0.125f, 0.125f, 0.375f, 0.375f, 0.625f, 0.625f, 0.875f, 0.875f, 1f)
        /** Edge style, gradient off: four equal bands top to bottom, in [GOOGLE_LINEAR] order. */
        val GOOGLE_BAND_COLORS = intArrayOf(
            GOOGLE_RED, GOOGLE_RED, GOOGLE_YELLOW, GOOGLE_YELLOW, GOOGLE_GREEN, GOOGLE_GREEN, GOOGLE_BLUE, GOOGLE_BLUE,
        )
        val GOOGLE_BAND_STOPS = floatArrayOf(0f, 0.25f, 0.25f, 0.5f, 0.5f, 0.75f, 0.75f, 1f)

        /** Colours offered in Settings, in display order. [COLOR_SYSTEM] is offered separately. */
        val PALETTE: List<Pair<Int, String>> = listOf(
            COLOR_GOOGLE to "Google",
            DEFAULT_COLOR to "Xanh Google",
            0xFF202124.toInt() to "Đen",
            0xFFFFFFFF.toInt() to "Trắng",
            0xFFEA4335.toInt() to "Đỏ",
            0xFFF5A00F.toInt() to "Cam",
            0xFF34A853.toInt() to "Xanh lá",
            0xFF14A3B8.toInt() to "Xanh ngọc",
            0xFF8E59D9.toInt() to "Tím",
            0xFFE91E63.toInt() to "Hồng",
        )

        val systemColorAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        /**
         * The fill colour to draw. [COLOR_SYSTEM] reads the current Material You accent each time, so
         * a wallpaper/theme change is picked up on the next layout (the service re-lays out on
         * configuration changes). Falls back to [DEFAULT_COLOR] below Android 12. [COLOR_GOOGLE] is always
         * drawn in the four logo colours ([gradientFor]); this returns its blue, which sets the
         * glyph/outline contrast.
         */
        fun resolveColor(context: Context, choice: Int): Int = when {
            choice == COLOR_GOOGLE -> GOOGLE_BLUE
            choice != COLOR_SYSTEM -> choice
            systemColorAvailable -> context.getColor(android.R.color.system_accent1_500)
            else -> DEFAULT_COLOR
        }

        const val GRADIENT_NONE = 0
        /** Light-to-dark shade of the colour itself ([shadeColors]). */
        const val GRADIENT_SHADE = 1
        /** Google's four logo colours blending into each other ([GOOGLE_SWEEP] / [GOOGLE_LINEAR]). */
        const val GRADIENT_GOOGLE = 2
        /** Google's four logo colours as solid blocks, for the Google colour with the gradient off. */
        const val GRADIENT_GOOGLE_BLOCKS = 3

        /** How to fill a button of colour [choice] with the gradient switch [enabled]. */
        fun gradientFor(choice: Int, enabled: Boolean): Int = when {
            choice == COLOR_GOOGLE -> if (enabled) GRADIENT_GOOGLE else GRADIENT_GOOGLE_BLOCKS
            !enabled -> GRADIENT_NONE
            else -> GRADIENT_SHADE
        }

        /** [GRADIENT_SHADE] stops: a lighter tint to a deeper shade of [fill] (top-left to bottom-right). */
        fun shadeColors(fill: Int): IntArray = intArrayOf(mix(fill, Color.WHITE, 0.3f), mix(fill, Color.BLACK, 0.22f))

        /**
         * The four colours of the fluid bubble's glow ([BubblePainter.drawBubble]), in order around the
         * centre: right, bottom, left, top.
         * - Google: the logo colours where the "G" icon has them (blue, green, yellow, red);
         * - gradient on: the colour and three neighbouring hues, e.g. blue gives pink, cyan, blue and
         *   violet like the reference design;
         * - gradient off: light and deep shades of the one colour.
         */
        fun fluidPalette(choice: Int, fill: Int, gradientOn: Boolean): IntArray = when {
            choice == COLOR_GOOGLE -> intArrayOf(GOOGLE_BLUE, GOOGLE_GREEN, GOOGLE_YELLOW, GOOGLE_RED)
            gradientOn -> intArrayOf(shiftHue(fill, 90f), shiftHue(fill, -45f), fill, shiftHue(fill, 45f))
            else -> intArrayOf(
                mix(fill, Color.WHITE, 0.4f), mix(fill, Color.BLACK, 0.2f), fill, mix(fill, Color.WHITE, 0.2f),
            )
        }

        private fun shiftHue(color: Int, degrees: Float): Int {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            hsv[0] = (hsv[0] + degrees + 360f) % 360f
            return Color.HSVToColor(Color.alpha(color), hsv)
        }

        private fun mix(a: Int, b: Int, t: Float): Int {
            fun ch(shift: Int) = ((a shr shift and 0xFF) * (1 - t) + (b shr shift and 0xFF) * t).toInt()
            return (a and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        /** White glyph on dark fills, dark glyph on light fills (e.g. the white bubble). */
        fun glyphColorFor(fill: Int): Int =
            if (Color.luminance(fill) > 0.6f) 0xFF202124.toInt() else 0xFFFFFFFF.toInt()

        // Geometry at 100% size, shared by the overlay and the Settings preview.
        /** Edge style ("edge lighting"): a thin glowing line along the screen edge. */
        const val PILL_WIDTH_DP = 3
        const val PILL_HEIGHT_DP = 48
        /** Touch window around the line: much wider than it so it is easy to hit, room for its glow. */
        const val EDGE_WINDOW_WIDTH_DP = 28
        const val EDGE_WINDOW_HEIGHT_DP = 68
        const val CIRCLE_DIAMETER_DP = 44
        /** Room around the circle for its shadow (pushed past the screen edge when docked). */
        const val CIRCLE_PADDING_DP = 6

        const val SIDE_LEFT = 0
        const val SIDE_RIGHT = 1
        const val DEFAULT_SIDE = SIDE_RIGHT
        const val DEFAULT_Y = 0.35f
        const val DEFAULT_SIZE = 100
        const val DEFAULT_OPACITY = 60
        const val DEFAULT_HIDE_CAPTURE = true
        const val DEFAULT_RESTORE_MS = 3000
        /** On by default; without Usage access the button simply keeps using [restoreMs]. */
        const val DEFAULT_RESTORE_ON_CTS_CLOSE = true
        const val DEFAULT_START_ON_BOOT = true
        const val DEFAULT_EDGE_HIDE = 0
        const val DEFAULT_DRAG_DISMISS = true
        const val DEFAULT_GRADIENT = false
        const val DEFAULT_GLASS = true

        val SIZE_RANGE = 60..180
        val OPACITY_RANGE = 15..100
        val RESTORE_RANGE = 300..15000
        /**
         * "Vị trí so với mép": negative moves the bubble in from the edge, positive hides it into the
         * edge. Older versions allowed 0..60%; saved values outside the range load clamped.
         */
        val EDGE_HIDE_RANGE = -50..50

        /** At 0%, the gap between the bubble and the screen edge (none: it sits right against it). */
        const val CIRCLE_EDGE_GAP_DP = 0

        /**
         * How far the bubble's window (a [diameter] bubble plus [padding] all round for its shadow)
         * lies past the screen edge when docked, in px (negative: the window sits that far in).
         * At 0% the bubble sits [gap] away from the edge (its shadow side pushed off); each percent of
         * [edgeHidePct] then moves it 1% of its diameter, into the edge (positive: with no gap, 50%
         * hides exactly half of it) or towards the middle (negative, bringing its shadow into view).
         */
        fun circleEdgeShift(diameter: Float, padding: Float, gap: Float, edgeHidePct: Int): Float =
            padding - gap + diameter * edgeHidePct / 100f

        /** Keys whose change must reload settings in a running button. */
        val LIVE_KEYS = setOf(
            KEY_STYLE, KEY_COLOR, KEY_SIDE, KEY_Y, KEY_SIZE, KEY_OPACITY, KEY_HIDE_CAPTURE, KEY_RESTORE_MS,
            KEY_RESTORE_ON_CTS_CLOSE, KEY_EDGE_HIDE, KEY_DRAG_DISMISS,
            KEY_GRADIENT, KEY_GLASS,
        )

        fun load(context: Context): BubbleSettings {
            val p = TriggerConfig.prefs(context)
            return BubbleSettings(
                style = p.getInt(KEY_STYLE, DEFAULT_STYLE).takeIf { it == STYLE_EDGE || it == STYLE_CIRCLE } ?: DEFAULT_STYLE,
                color = p.getInt(KEY_COLOR, DEFAULT_COLOR),
                side = p.getInt(KEY_SIDE, DEFAULT_SIDE),
                yFraction = p.getFloat(KEY_Y, DEFAULT_Y).coerceIn(0f, 1f),
                sizePct = p.getInt(KEY_SIZE, DEFAULT_SIZE).coerceIn(SIZE_RANGE),
                idleOpacityPct = p.getInt(KEY_OPACITY, DEFAULT_OPACITY).coerceIn(OPACITY_RANGE),
                hideFromCapture = p.getBoolean(KEY_HIDE_CAPTURE, DEFAULT_HIDE_CAPTURE),
                restoreMs = p.getInt(KEY_RESTORE_MS, DEFAULT_RESTORE_MS).coerceIn(RESTORE_RANGE),
                restoreOnCtsClose = p.getBoolean(KEY_RESTORE_ON_CTS_CLOSE, DEFAULT_RESTORE_ON_CTS_CLOSE),
                startOnBoot = p.getBoolean(KEY_START_ON_BOOT, DEFAULT_START_ON_BOOT),
                edgeHidePct = p.getInt(KEY_EDGE_HIDE, DEFAULT_EDGE_HIDE).coerceIn(EDGE_HIDE_RANGE),
                dragToDismiss = p.getBoolean(KEY_DRAG_DISMISS, DEFAULT_DRAG_DISMISS),
                gradient = p.getBoolean(KEY_GRADIENT, DEFAULT_GRADIENT),
                glass = p.getBoolean(KEY_GLASS, DEFAULT_GLASS),
            )
        }
    }
}

/** Starting/stopping the floating button. [isEnabled] is the user's wish and survives reboots. */
object Bubble {
    val isRunning: Boolean get() = FloatingButtonService.running

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isEnabled(context: Context): Boolean =
        TriggerConfig.prefs(context).getBoolean(BubbleSettings.KEY_ENABLED, false)

    /** Must be called from a context allowed to start a foreground service (activity, boot receiver). */
    fun start(context: Context): Boolean {
        if (!canDrawOverlays(context)) return false
        TriggerConfig.prefs(context).edit().putBoolean(BubbleSettings.KEY_ENABLED, true).apply()
        return try {
            context.startForegroundService(Intent(context, FloatingButtonService::class.java))
            true
        } catch (e: Exception) {
            // Typically ForegroundServiceStartNotAllowedException from a background context (e.g. the
            // BOOT_COMPLETED that Android 15 re-sends when a force-stopped app is started again).
            // Not fatal: restoreIfKilled() brings the button back next time the app is in front.
            Log.w(TAG, "cannot start floating button now: ${e.javaClass.simpleName}")
            false
        }
    }

    /**
     * The user left the button on but the system killed it (force-stop, OriginOS cleanup): start it
     * again. Call only from a foreground context, after the latency-critical work is done.
     */
    fun restoreIfKilled(context: Context) {
        if (!isRunning && isEnabled(context)) start(context)
    }

    fun stop(context: Context) {
        TriggerConfig.prefs(context).edit().putBoolean(BubbleSettings.KEY_ENABLED, false).apply()
        // Stopping a service started with startForegroundService() before it has called
        // startForeground() makes Android kill the whole app (ForegroundServiceDidNotStartInTimeException),
        // e.g. a toggle right after an app update while the button is still starting. Such a service
        // sees the switch off and stops itself as soon as it is in the foreground instead.
        if (FloatingButtonService.inForeground) {
            context.stopService(Intent(context, FloatingButtonService::class.java))
        }
    }
}

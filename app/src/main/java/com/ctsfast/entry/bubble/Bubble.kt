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
    /** Circle style only: corner radius as % of half the size (100 = circle, 0 = square). */
    val cornerPct: Int,
    /** Circle style only: % of the bubble width pushed past the screen edge (same on left and right). */
    val edgeHidePct: Int,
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
        const val KEY_CORNER = "bubble_corner_pct"
        const val KEY_EDGE_HIDE = "bubble_edge_hide_pct"

        const val STYLE_EDGE = 0
        const val STYLE_CIRCLE = 1
        const val DEFAULT_STYLE = STYLE_EDGE

        /** Sentinel (fully transparent, never a real choice) meaning "follow the system accent". */
        const val COLOR_SYSTEM = 0
        const val DEFAULT_COLOR = 0xFF1A73E8.toInt()

        /** Colours offered in Settings, in display order. [COLOR_SYSTEM] is offered separately. */
        val PALETTE: List<Pair<Int, String>> = listOf(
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
         * configuration changes). Falls back to [DEFAULT_COLOR] below Android 12.
         */
        fun resolveColor(context: Context, choice: Int): Int = when {
            choice != COLOR_SYSTEM -> choice
            systemColorAvailable -> context.getColor(android.R.color.system_accent1_500)
            else -> DEFAULT_COLOR
        }

        /** White glyph on dark fills, dark glyph on light fills (e.g. the white bubble). */
        fun glyphColorFor(fill: Int): Int =
            if (Color.luminance(fill) > 0.6f) 0xFF202124.toInt() else 0xFFFFFFFF.toInt()

        // Geometry at 100% size, shared by the overlay and the Settings preview.
        const val PILL_WIDTH_DP = 6
        const val PILL_HEIGHT_DP = 56
        const val EDGE_WINDOW_WIDTH_DP = 28
        const val EDGE_WINDOW_HEIGHT_DP = 76
        const val CIRCLE_DIAMETER_DP = 52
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
        const val DEFAULT_CORNER = 100
        const val DEFAULT_EDGE_HIDE = 0

        val SIZE_RANGE = 60..180
        val OPACITY_RANGE = 15..100
        val RESTORE_RANGE = 300..15000
        val CORNER_RANGE = 0..100
        val EDGE_HIDE_RANGE = 0..60

        /** Keys whose change must reload settings in a running button. */
        val LIVE_KEYS = setOf(
            KEY_STYLE, KEY_COLOR, KEY_SIDE, KEY_Y, KEY_SIZE, KEY_OPACITY, KEY_HIDE_CAPTURE, KEY_RESTORE_MS,
            KEY_RESTORE_ON_CTS_CLOSE, KEY_CORNER, KEY_EDGE_HIDE,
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
                cornerPct = p.getInt(KEY_CORNER, DEFAULT_CORNER).coerceIn(CORNER_RANGE),
                edgeHidePct = p.getInt(KEY_EDGE_HIDE, DEFAULT_EDGE_HIDE).coerceIn(EDGE_HIDE_RANGE),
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

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * One soft blob of colour in the orb's core, as a CSS `radial-gradient(circle at x y, color, transparent reach)`:
 * centred at ([x], [y]) as shares of the core's box, fading out at [reach] of the distance from there
 * to the box's farthest corner.
 */
data class Blob(val x: Float, val y: Float, val color: Int, val reach: Float)

/** Floating edge button settings. Stored in the same prefs file as [TriggerConfig]. */
data class BubbleSettings(
    /** [STYLE_EDGE] slim edge handle, [STYLE_CIRCLE] Messenger-style round bubble, or [STYLE_SPARK] four-point star. */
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
    /** "Hiệu ứng kính", both styles: frosted glass (the orb, the frosted bar); off, plain with crisp colour. */
    val glass: Boolean,
    /** Circle style only: the lavender halo round the bubble ("Quầng sáng"); off, only a light shadow. */
    val halo: Boolean,
    /** The four colours of [COLOR_RANDOM] ("Ngẫu nhiên"), rolled by [rollPalette] and kept until the next roll. */
    val randomPalette: IntArray,
    /** What a tap on the button does: one of the ACTION_* ([ACTIONS]). */
    val tapAction: Int,
    /** What a long press of the button does: one of the ACTION_* ([ACTIONS]). */
    val longPress: Int,
    /**
     * What a double tap does: one of the ACTION_* ([ACTIONS]). [ACTION_NONE] (the default) keeps a
     * tap instant; anything else makes a tap wait for a second one ([ViewConfiguration.getDoubleTapTimeout]).
     */
    val doubleTap: Int,
    /** Round style only: how the bubble is drawn, one of [DESIGNS] ("Mẫu bong bóng"). */
    val design: Int,
    /** Edge style only: how the bar is drawn, one of [TAB_DESIGNS] ("Mẫu thanh mép"). */
    val tabDesign: Int,
    /**
     * "Hiện chữ hướng dẫn": the labels under the drag-to-dismiss X and the "Đã bật/tắt nút nổi" toasts.
     * Error messages show either way.
     */
    val showHints: Boolean,
    /** "Độ bo góc" of the bubble designs: corner radius in % of the half-width (100: round). */
    val cornerPct: Int = DEFAULT_CORNER,
    /** "Độ bo góc" of the star's square ([STYLE_SPARK]). */
    val sparkCornerPct: Int = DEFAULT_SPARK_CORNER,
    /** "Menu nhanh": a tap fans [menuActions] out round the button ([QuickMenu]) instead of doing [tapAction]. */
    val menu: Boolean = DEFAULT_MENU,
    /** The actions in the quick menu, in [menuOrder]; never empty. */
    val menuActions: List<Int> = DEFAULT_MENU_ACTIONS,
    /** Every action the menu can offer, in the order the user dragged them to (the first at the top of the arc). */
    val menuOrder: List<Int> = QuickMenu.CHOICES,
    /** How far the quick menu's tiles sit from the button, in % of [QuickMenu.RADIUS_DP]. */
    val menuDistancePct: Int = DEFAULT_MENU_DISTANCE,
    /** The quick menu's tiles, in % of [QuickMenu.TILE_DP]; their distance grows with them. */
    val menuTilePct: Int = DEFAULT_MENU_TILE,
) {
    /** Field-by-field equality (the data class compares [randomPalette] by reference). */
    fun sameAs(other: BubbleSettings): Boolean =
        copy(randomPalette = other.randomPalette) == other && randomPalette.contentEquals(other.randomPalette)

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
        /** See [OverlayNoticeHider]. */
        const val KEY_HIDE_OVERLAY_NOTICE = "bubble_hide_overlay_notice"
        const val KEY_EDGE_HIDE = "bubble_edge_hide_pct"
        const val KEY_DRAG_DISMISS = "bubble_drag_dismiss"
        const val KEY_GRADIENT = "bubble_gradient"
        const val KEY_GLASS = "bubble_glass"
        const val KEY_HALO = "bubble_halo"
        /** "Độ bo góc" of the bubble designs, and of the star's square ([STYLE_SPARK]), each its own. */
        const val KEY_CORNER = "bubble_corner_pct"
        const val KEY_SPARK_CORNER = "bubble_spark_corner_pct"
        const val KEY_RANDOM_PALETTE = "bubble_random_palette"
        const val KEY_LONG_PRESS = "bubble_long_press"
        const val KEY_TAP_ACTION = "bubble_tap_action"
        const val KEY_DOUBLE_TAP = "bubble_double_tap"
        const val KEY_DESIGN = "bubble_design"
        const val KEY_MENU = "bubble_menu"
        const val KEY_MENU_ACTIONS = "bubble_menu_actions"
        const val KEY_MENU_ORDER = "bubble_menu_order"
        const val DEFAULT_MENU = false
        const val KEY_MENU_DISTANCE = "bubble_menu_distance_pct"
        /** In % of the button at 100 % ([QuickMenu.TILE_DP]), as "Kích thước" is. */
        const val KEY_MENU_TILE = "bubble_menu_tile"
        /** 1.46 kept "Cỡ ô" in % of 52 dp: read once to carry it over, removed on the next save. */
        const val LEGACY_KEY_MENU_TILE_52 = "bubble_menu_tile_pct"
        const val DEFAULT_MENU_TILE = 100
        /** 75 % (42 dp) and up: still easy to hit, with the touch slop round each tile. 120 %: 67 dp. */
        val MENU_TILE_RANGE = 75..120

        /** The saved "Cỡ ô": as saved, or the 1.46 value at the same size on the new scale. */
        fun menuTilePct(p: SharedPreferences): Int {
            val pct = when {
                p.contains(KEY_MENU_TILE) -> p.getInt(KEY_MENU_TILE, DEFAULT_MENU_TILE)
                p.contains(LEGACY_KEY_MENU_TILE_52) ->
                    (p.getInt(LEGACY_KEY_MENU_TILE_52, DEFAULT_MENU_TILE) * 52f / QuickMenu.TILE_DP / 5f).roundToInt() * 5
                else -> DEFAULT_MENU_TILE
            }
            return pct.coerceIn(MENU_TILE_RANGE)
        }
        const val DEFAULT_MENU_DISTANCE = 100
        /**
         * 70 %: the closest the tiles come without overlapping, whatever the menu (2 tiles 46° apart
         * touch at 69 %, 3 or more 50° apart at 64 %; the close disc of the largest button, 140 %, at
         * 65 % with tiles at 100 %).
         * It is of the distance for the tiles' size ([QuickMenu.distanceDp]), so it holds at any
         * "Cỡ ô". [QuickMenu.minDistanceDp] keeps a little gap on top of that.
         */
        val MENU_DISTANCE_RANGE = 70..100
        val DEFAULT_MENU_ACTIONS: List<Int> get() = QuickMenu.CHOICES

        /** The saved order of the quick menu's actions: the known ones as saved, any others after them. */
        fun menuOrder(p: SharedPreferences): List<Int> {
            val saved = p.getString(KEY_MENU_ORDER, null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() }.orEmpty()
            val known = saved.filter { it in QuickMenu.CHOICES }.distinct()
            return known + QuickMenu.CHOICES.filter { it !in known }
        }

        /** The saved quick-menu actions: known ones, in [menuOrder]; all of them when none is left. */
        fun menuActions(p: SharedPreferences): List<Int> {
            val order = menuOrder(p)
            val saved = p.getString(KEY_MENU_ACTIONS, null)?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.toSet()
                ?: return order
            return order.filter { it in saved }.ifEmpty { order }
        }

        fun saveMenuOrder(context: Context, order: List<Int>) {
            TriggerConfig.prefs(context).edit().putString(KEY_MENU_ORDER, order.joinToString(",")).apply()
        }

        fun saveMenuActions(context: Context, actions: Collection<Int>) {
            TriggerConfig.prefs(context).edit().putString(KEY_MENU_ACTIONS, actions.joinToString(",")).apply()
        }

        /** "Kiểu 1 · Quả cầu": the milky orb with colour deep inside, the sparkle on top (the original). */
        const val DESIGN_ORB = 0
        /**
         * "Kiểu 2 · Vòng sáng": a glowing ring of the colour on the shell, a coloured sparkle inside.
         * Stored as 2: 1 and 3 were designs since removed, which now load as [DEFAULT_DESIGN].
         */
        const val DESIGN_RING = 2
        /** "Kiểu 3 · Đĩa lõm": a neumorphic disc with a well pressed into it, one sparkle of the colour at its bottom. */
        const val DESIGN_DISH = 4
        const val DEFAULT_DESIGN = DESIGN_ORB
        /** The designs in Settings order, with their names (shown as "Kiểu n · name"). */
        val DESIGNS: List<Pair<Int, String>> = listOf(
            DESIGN_ORB to "Quả cầu",
            DESIGN_RING to "Vòng sáng",
            DESIGN_DISH to "Đĩa lõm",
        )

        const val KEY_TAB_DESIGN = "bubble_tab_design"
        const val KEY_SHOW_HINTS = "bubble_show_hints"

        /** "Kiểu 1 · Thanh kính": the frosted bar with a slim line of the colour (the original). */
        const val TAB_GLASS = 0
        /** "Kiểu 2 · Vạch sáng": no bar, only a glowing line of the colour close to the edge. */
        const val TAB_LINE = 1
        /**
         * "Kiểu 3 · Rãnh lõm", the edge's "Đĩa lõm": a raised neumorphic bar with a slot pressed into it,
         * a line of the colour at its bottom. Stored as 4: 2 and 3 were designs since removed.
         */
        const val TAB_DISH = 4
        const val DEFAULT_TAB_DESIGN = TAB_GLASS
        /** The edge designs in Settings order, with their names (shown as "Kiểu n · name"). */
        val TAB_DESIGNS: List<Pair<Int, String>> = listOf(
            TAB_GLASS to "Thanh kính",
            TAB_LINE to "Vạch sáng",
            TAB_DISH to "Rãnh lõm",
        )

        // What a tap or a long press does. Long presses were stored as 0..2 before taps had a choice:
        // the values stay, so saved choices keep their meaning.
        /** Opens this app's Settings (the Bubble page). */
        const val ACTION_SETTINGS = 0
        /** Opens the Gemini panel ("Ask Gemini"), as a long press of the power key does. */
        const val ACTION_GEMINI = 1
        // 2 was "Dịch AI" (the screen translated with AI), since removed: a saved one reads as the default.
        /** Opens Circle to Search (hiding the button from its screenshot first, if set). */
        const val ACTION_CTS = 3
        /** Opens "Dịch câu": a typed sentence translated with AI into a chosen language. */
        const val ACTION_TEXT = 4
        /** Nothing ("Không làm gì"). */
        const val ACTION_NONE = 5
        const val DEFAULT_TAP_ACTION = ACTION_CTS
        const val DEFAULT_LONG_PRESS = ACTION_GEMINI
        const val DEFAULT_DOUBLE_TAP = ACTION_NONE
        /** The actions in Settings order, with their short names. */
        val ACTIONS: List<Pair<Int, String>> = listOf(
            ACTION_CTS to "CTS",
            ACTION_TEXT to "Dịch câu",
            ACTION_GEMINI to "Gemini",
            ACTION_SETTINGS to "Cài đặt",
            ACTION_NONE to "Không làm gì",
        )

        /** What [action] does, in a few words, for summaries ("Chạm: mở CTS"). */
        fun actionVerb(action: Int): String = when (action) {
            ACTION_CTS -> "mở CTS"
            ACTION_TEXT -> "dịch câu"
            ACTION_GEMINI -> "Gemini"
            ACTION_NONE -> "không làm gì"
            else -> "cài đặt"
        }

        private fun validAction(value: Int, default: Int) = if (ACTIONS.any { it.first == value }) value else default

        const val STYLE_EDGE = 0
        const val STYLE_CIRCLE = 1
        /**
         * "Tia sáng": a four-point star with concave sides, in the button's colour (Google: blue with
         * red, yellow and green towards its tips). Sized, placed and moved like the bubble.
         */
        const val STYLE_SPARK = 2
        const val DEFAULT_STYLE = STYLE_SPARK

        /** [style] is laid out like the bubble (round window, edge position, squash): all but the edge bar. */
        fun isRound(style: Int): Boolean = style != STYLE_EDGE

        /** Sentinel (fully transparent, never a real choice) meaning "follow the system accent". */
        const val COLOR_SYSTEM = 0
        /** Sentinel (fully transparent, never a real choice) meaning "Google logo colours". */
        const val COLOR_GOOGLE = 1
        /**
         * Retired sentinel: "Cực quang", the four-hue aurora, offered up to 1.24. A saved value loads as
         * [DEFAULT_COLOR] ([colorChoice]); the aurora's colours live on as the "Ngẫu nhiên" fallback palette.
         */
        private const val COLOR_AURORA = 2
        /** Sentinel (fully transparent, never a real choice) meaning "Ngẫu nhiên", the rolled [randomPalette]. */
        const val COLOR_RANDOM = 3
        const val RANDOM_COLOR_LABEL = "Ngẫu nhiên"
        const val DEFAULT_COLOR = COLOR_GOOGLE
        /** "Theo hình nền" below Android 12, where there is no system accent to follow. */
        private const val FALLBACK_ACCENT = 0xFF5B7CF0.toInt()

        // Aurora: cyan, periwinkle, orchid and pink. The design's palette, now only the "Ngẫu nhiên"
        // palette before the first roll (and the painter's starting colours).
        const val AURORA_CYAN = 0xFF7ED6E4.toInt()
        const val AURORA_PERIWINKLE = 0xFF8C98F4.toInt()
        const val AURORA_ORCHID = 0xFFEE7BE6.toInt()
        const val AURORA_PINK = 0xFFF59AAE.toInt()
        val AURORA_LINEAR = intArrayOf(AURORA_CYAN, AURORA_PERIWINKLE, AURORA_ORCHID, AURORA_PINK)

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

        /** "Trắng sữa": the orb's own milky white. */
        const val MILK = 0xFFF3F3FA.toInt()

        /**
         * Colours offered in Settings, in display order, after [COLOR_SYSTEM] ("Theo hình nền"), which
         * goes first where available. Colours saved by older versions that are not listed still draw as saved.
         */
        val PALETTE: List<Pair<Int, String>> = listOf(
            COLOR_GOOGLE to "Google",
            0xFF5B7CF0.toInt() to "Xanh dương",
            0xFF9A7BF2.toInt() to "Tím",
            0xFFEE7BB8.toInt() to "Hồng",
            0xFFF5A25C.toInt() to "Cam",
            0xFF4FBF8A.toInt() to "Xanh lá",
            0xFF3FB8C8.toInt() to "Xanh ngọc",
            0xFF4A4F62.toInt() to "Than chì",
            MILK to "Trắng sữa",
        )
        const val SYSTEM_COLOR_LABEL = "Theo hình nền"

        val systemColorAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

        /** The saved colour choice; the retired [COLOR_AURORA] reads as [DEFAULT_COLOR]. */
        fun colorChoice(p: SharedPreferences): Int =
            p.getInt(KEY_COLOR, DEFAULT_COLOR).takeIf { it != COLOR_AURORA } ?: DEFAULT_COLOR

        /**
         * The fill colour to draw. [COLOR_SYSTEM] reads the current Material You accent each time, so
         * a wallpaper/theme change is picked up on the next layout (the service re-lays out on
         * configuration changes). Falls back to [FALLBACK_ACCENT] below Android 12. [COLOR_GOOGLE] is
         * always drawn in its four colours ([gradientFor], [orbCore]); this returns one of them, which
         * sets the glyph/outline contrast.
         */
        fun resolveColor(context: Context, choice: Int, random: IntArray = AURORA_LINEAR): Int = when {
            choice == COLOR_GOOGLE -> GOOGLE_BLUE
            choice == COLOR_RANDOM -> darkestOf(random)
            choice != COLOR_SYSTEM -> choice
            systemColorAvailable -> context.getColor(android.R.color.system_accent1_500)
            else -> FALLBACK_ACCENT
        }

        const val GRADIENT_NONE = 0
        /** Light-to-dark shade of the colour itself ([shadeColors]). */
        const val GRADIENT_SHADE = 1
        /** Google's four logo colours blending into each other ([GOOGLE_SWEEP] / [GOOGLE_LINEAR]). */
        const val GRADIENT_GOOGLE = 2
        /** Google's four logo colours as solid blocks, for the Google colour with the gradient off. */
        const val GRADIENT_GOOGLE_BLOCKS = 3
        /** The four colours of a palette (the rolled [randomPalette]) blending into each other... */
        const val GRADIENT_QUAD = 5
        /** ...or as four solid bands, with the gradient off (like [GRADIENT_GOOGLE_BLOCKS]). */
        const val GRADIENT_QUAD_BLOCKS = 6

        /** How to fill a button of colour [choice] with the gradient switch [enabled]. */
        fun gradientFor(choice: Int, enabled: Boolean): Int = when {
            choice == COLOR_RANDOM -> if (enabled) GRADIENT_QUAD else GRADIENT_QUAD_BLOCKS
            choice == COLOR_GOOGLE -> if (enabled) GRADIENT_GOOGLE else GRADIENT_GOOGLE_BLOCKS
            !enabled -> GRADIENT_NONE
            else -> GRADIENT_SHADE
        }

        /** [GRADIENT_SHADE] stops: a lighter tint to a deeper shade of [fill] (top-left to bottom-right). */
        fun shadeColors(fill: Int): IntArray = intArrayOf(mix(fill, Color.WHITE, 0.3f), mix(fill, Color.BLACK, 0.22f))

        /**
         * Four colours placed in the orb's core like the design's aurora: the first low left, the
         * second in the middle, the third and fourth to the right (bottom blob first).
         */
        private fun auroraLayout(colors: IntArray): Array<Blob> = arrayOf(
            Blob(0.78f, 0.60f, colors[3], 0.42f),
            Blob(0.70f, 0.42f, colors[2], 0.40f),
            Blob(0.44f, 0.46f, colors[1], 0.52f),
            Blob(0.26f, 0.66f, colors[0], 0.42f),
        )

        /**
         * A new "Ngẫu nhiên" palette: four bright, soft colours that go together, like the aurora. A
         * random base hue, then three neighbours at growing steps round the colour wheel (in either
         * direction), all in the aurora's pastel range of saturation and brightness. Yellow and green
         * pastels are very light: the darkest colour is deepened until it is as dark as the aurora's
         * periwinkle, so the white sparkle and the outline always show.
         */
        fun rollPalette(random: Random = Random.Default): IntArray {
            val base = random.nextFloat() * 360f
            val direction = if (random.nextBoolean()) 1f else -1f
            val steps = floatArrayOf(0f, 35f + random.nextFloat() * 15f, 75f + random.nextFloat() * 25f, 120f + random.nextFloat() * 40f)
            val hsv = Array(4) {
                floatArrayOf(
                    ((base + direction * steps[it]) % 360f + 360f) % 360f,
                    0.38f + random.nextFloat() * 0.2f,
                    0.92f + random.nextFloat() * 0.06f,
                )
            }
            val colors = IntArray(4) { Color.HSVToColor(hsv[it]) }
            val darkest = colors.indices.minBy { Color.luminance(colors[it]) }
            while (Color.luminance(colors[darkest]) > RANDOM_MAX_LUMINANCE && hsv[darkest][1] < 0.9f) {
                hsv[darkest][1] += 0.05f
                hsv[darkest][2] = (hsv[darkest][2] - 0.02f).coerceAtLeast(0.7f)
                colors[darkest] = Color.HSVToColor(hsv[darkest])
            }
            return colors
        }

        /** The darkest of a palette's colours: the one its sparkle and outline contrast is set from. */
        fun darkestOf(colors: IntArray): Int = colors.minBy { Color.luminance(it) }

        /** A "Ngẫu nhiên" palette's darkest colour is made no lighter than this (the aurora's periwinkle is 0.33). */
        private const val RANDOM_MAX_LUMINANCE = 0.4f

        /** [GRADIENT_QUAD_BLOCKS] along a bar: four equal bands of [colors], hard-edged. */
        fun quadBands(colors: IntArray): IntArray = IntArray(8) { colors[it / 2] }

        private fun encodePalette(colors: IntArray): String = colors.joinToString(",") { Integer.toHexString(it) }

        private fun decodePalette(text: String?): IntArray? = text?.split(",")
            ?.mapNotNull { it.toLongOrNull(16)?.toInt() }
            ?.takeIf { it.size == 4 }
            ?.toIntArray()

        /** Saves [colors] as the "Ngẫu nhiên" palette and picks it as the button's colour. */
        fun saveRandomPalette(context: Context, colors: IntArray) {
            TriggerConfig.prefs(context).edit()
                .putString(KEY_RANDOM_PALETTE, encodePalette(colors))
                .putInt(KEY_COLOR, COLOR_RANDOM)
                .apply()
        }

        /**
         * The soft blobs of colour in the orb's core ([BubblePainter.drawBubble]), bottom one first,
         * placed like the design's CSS radial gradients (see [Blob]):
         * - Google: blue top left, red top right, yellow bottom right, green bottom left;
         * - Ngẫu nhiên: the four [random] colours laid out like the design's aurora (first low left,
         *   second in the middle, third and fourth to the right);
         * - a light colour (Trắng sữa): none, the orb is all milk;
         * - any other colour, gradient on: a lighter blob left of centre melting into a deeper one
         *   lower right; gradient off: one even blob in the middle.
         */
        fun orbCore(choice: Int, fill: Int, gradientOn: Boolean, random: IntArray = AURORA_LINEAR): Array<Blob> = when {
            choice == COLOR_RANDOM -> auroraLayout(random)
            choice == COLOR_GOOGLE -> arrayOf(
                Blob(0.30f, 0.70f, GOOGLE_GREEN, 0.44f),
                Blob(0.70f, 0.70f, GOOGLE_YELLOW, 0.42f),
                Blob(0.70f, 0.32f, GOOGLE_RED, 0.42f),
                Blob(0.30f, 0.34f, GOOGLE_BLUE, 0.46f),
            )
            glyphColorFor(fill) != Color.WHITE -> emptyArray()
            gradientOn -> arrayOf(
                Blob(0.66f, 0.58f, mix(fill, Color.BLACK, 0.15f), 0.44f),
                Blob(0.42f, 0.46f, mix(fill, Color.WHITE, 0.2f), 0.58f),
            )
            else -> arrayOf(Blob(0.45f, 0.50f, fill, 0.58f))
        }

        fun mix(a: Int, b: Int, t: Float): Int {
            fun ch(shift: Int) = ((a shr shift and 0xFF) * (1 - t) + (b shr shift and 0xFF) * t).toInt()
            return (a and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }

        /** White glyph on dark fills, dark glyph on light fills (e.g. the white bubble). */
        fun glyphColorFor(fill: Int): Int =
            if (Color.luminance(fill) > 0.6f) 0xFF202124.toInt() else 0xFFFFFFFF.toInt()

        // Geometry at 100% size, shared by the overlay and the Settings preview.
        /** Edge style: a frosted bar against the screen edge, rounded on the inside. */
        const val PILL_WIDTH_DP = 12
        const val PILL_HEIGHT_DP = 56
        /** Touch window around the bar: wider than it so it is easy to hit, room for its shadow. */
        const val EDGE_WINDOW_WIDTH_DP = 32
        const val EDGE_WINDOW_HEIGHT_DP = 72
        const val CIRCLE_DIAMETER_DP = 56
        /**
         * Room around the orb for its halo and shadow (pushed past the screen edge when docked). The
         * whole window takes touches, so it is kept small and the halo is fitted inside it.
         */
        const val CIRCLE_PADDING_DP = 10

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
        /** Off: it needs Notification access. */
        const val DEFAULT_HIDE_OVERLAY_NOTICE = false
        const val DEFAULT_EDGE_HIDE = -5
        const val DEFAULT_DRAG_DISMISS = true
        const val DEFAULT_SHOW_HINTS = false
        const val DEFAULT_GRADIENT = true
        const val DEFAULT_GLASS = true
        const val DEFAULT_HALO = true
        /** % of the half-width: 100 a circle (the bubble), 55 the star's app-icon square. */
        const val DEFAULT_CORNER = 100
        const val DEFAULT_SPARK_CORNER = 55
        val CORNER_RANGE = 0..100

        /** "Độ bo góc" of [s]'s style. */
        fun cornerFor(s: BubbleSettings): Int = if (s.style == STYLE_SPARK) s.sparkCornerPct else s.cornerPct

        /** 140% of the 56 dp orb is about the old 180% of 44 dp; larger saved values load clamped. */
        val SIZE_RANGE = 60..140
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
            KEY_GRADIENT, KEY_GLASS, KEY_HALO, KEY_RANDOM_PALETTE, KEY_LONG_PRESS, KEY_TAP_ACTION, KEY_DOUBLE_TAP, KEY_DESIGN,
            KEY_TAB_DESIGN, KEY_SHOW_HINTS, KEY_CORNER, KEY_SPARK_CORNER, KEY_MENU, KEY_MENU_ACTIONS, KEY_MENU_ORDER, KEY_MENU_DISTANCE, KEY_MENU_TILE, LEGACY_KEY_MENU_TILE_52,
        )

        /** [showHints] alone, for the toasts shown outside the running button. */
        fun showHints(context: Context): Boolean =
            TriggerConfig.prefs(context).getBoolean(KEY_SHOW_HINTS, DEFAULT_SHOW_HINTS)

        fun load(context: Context): BubbleSettings {
            val p = TriggerConfig.prefs(context)
            return BubbleSettings(
                style = p.getInt(KEY_STYLE, DEFAULT_STYLE).takeIf { it == STYLE_EDGE || it == STYLE_CIRCLE || it == STYLE_SPARK } ?: DEFAULT_STYLE,
                color = colorChoice(p),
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
                // "Màu chuyển" is no longer a setting (1.40): the colour is always a gradient, whatever was saved.
                gradient = DEFAULT_GRADIENT,
                glass = p.getBoolean(KEY_GLASS, DEFAULT_GLASS),
                halo = p.getBoolean(KEY_HALO, DEFAULT_HALO),
                randomPalette = decodePalette(p.getString(KEY_RANDOM_PALETTE, null)) ?: AURORA_LINEAR,
                tapAction = validAction(p.getInt(KEY_TAP_ACTION, DEFAULT_TAP_ACTION), DEFAULT_TAP_ACTION),
                longPress = validAction(p.getInt(KEY_LONG_PRESS, DEFAULT_LONG_PRESS), DEFAULT_LONG_PRESS),
                doubleTap = validAction(p.getInt(KEY_DOUBLE_TAP, DEFAULT_DOUBLE_TAP), DEFAULT_DOUBLE_TAP),
                design = p.getInt(KEY_DESIGN, DEFAULT_DESIGN).takeIf { d -> DESIGNS.any { it.first == d } } ?: DEFAULT_DESIGN,
                tabDesign = p.getInt(KEY_TAB_DESIGN, DEFAULT_TAB_DESIGN)
                    .takeIf { d -> TAB_DESIGNS.any { it.first == d } } ?: DEFAULT_TAB_DESIGN,
                showHints = showHints(context),
                cornerPct = p.getInt(KEY_CORNER, DEFAULT_CORNER).coerceIn(CORNER_RANGE),
                sparkCornerPct = p.getInt(KEY_SPARK_CORNER, DEFAULT_SPARK_CORNER).coerceIn(CORNER_RANGE),
                menu = p.getBoolean(KEY_MENU, DEFAULT_MENU),
                menuActions = menuActions(p),
                menuOrder = menuOrder(p),
                menuDistancePct = p.getInt(KEY_MENU_DISTANCE, DEFAULT_MENU_DISTANCE).coerceIn(MENU_DISTANCE_RANGE),
                menuTilePct = menuTilePct(p),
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
     * The user left the button on but the system killed it (force-stop, the phone's background cleanup): start it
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

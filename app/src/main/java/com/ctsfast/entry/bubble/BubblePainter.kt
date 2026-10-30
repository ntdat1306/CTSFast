// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Draws the floating button on a plain [Canvas], so the overlay ([BubbleView]) and the Settings
 * preview share one drawing and always look the same:
 * - [drawBubble]: the round style, the "orb": a milky shell with soft colour in its core, a frosted
 *   rim that turns whiter towards the edge, a pink sheen on top, the sparkle, and a lavender halo
 *   and shadow instead of a dark one (it stays clean on any wallpaper);
 * - [drawTab]: the edge style, a frosted bar against the screen edge with the colour glowing inside;
 * - [drawSwatch]: a small flat orb for the colour choices in Settings.
 *
 * The layers follow the design's CSS (see the design canvas, "Quả cầu · cấu tạo"), sized by the
 * diameter. Only allocates when drawing (rare: the button is a static overlay), never per frame.
 */
class BubblePainter(context: Context) {
    private val resources = context.resources
    private val density = resources.displayMetrics.density

    /**
     * What the button is made of, one value shared by the round and the edge style so they always
     * match: picked in [setColors] from the "Hiệu ứng kính" switch and the system theme.
     */
    private var material = GLASS_LIGHT
    /** Frosted glass (colour blurred inside, frost, a light rim); false: plain, with crisp colour. */
    private val glass: Boolean get() = material.glass
    /** The system is in its dark theme. */
    private val dark: Boolean get() = material.dark
    /** Background of every style: the orb's shell, the plain bubble, the edge bar. */
    private val shell: Int get() = material.shell

    /** [shell] at [alpha] (0..255): for fades towards it, which must not pass through grey. */
    private fun shellAlpha(alpha: Int) = (shell and 0x00FFFFFF) or (alpha shl 24)

    /** Main colour: the bar and the plain bubble's fill, and the glyph contrast. */
    private var main = BubbleSettings.AURORA_PERIWINKLE
    /** GRADIENT_* kind for the bar and the plain bubble. */
    private var gradient = BubbleSettings.GRADIENT_QUAD
    /** The orb's core ([BubbleSettings.orbCore]), bottom blob first. */
    private var core: Array<Blob> = emptyArray()
    /** The four colours of a [BubbleSettings.GRADIENT_QUAD] palette ("Ngẫu nhiên"), top to bottom. */
    private var quad: IntArray = BubbleSettings.AURORA_LINEAR

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Shader layers. Its colour stays opaque: a paint's alpha also fades whatever shader it draws. */
    private val layer = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val barShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BAR_SHADOW }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sparkle = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Strokes of the other designs (the ring, the glass rim's light), which may carry a blur. */
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val oval = RectF()
    private val matrix = Matrix()
    private val path = Path()
    private val band = Path()
    private val rect = RectF()
    private val strip = RectF()
    private val radii = FloatArray(8)
    /** Light colours (e.g. Trắng sữa) get a dark sparkle and outline, which would vanish otherwise. */
    private var lightFill = false

    /**
     * [gradient] (a GRADIENT_* kind) fills the bar, and the bubble's sparkle when [glass] is off;
     * [core] is the orb's colour. [glass] ("Hiệu ứng kính") applies to both styles alike. Returns
     * whether anything the drawing depends on changed, so callers can skip a needless redraw.
     */
    fun setColors(mainColor: Int, gradient: Int, core: Array<Blob>, glass: Boolean, quad: IntArray = BubbleSettings.AURORA_LINEAR): Boolean {
        // The theme is read on every colour change: the overlay re-lays out (and so calls this) when
        // the system theme changes, so the button follows it with one redraw and nothing running meanwhile.
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val material = when {
            glass && dark -> GLASS_DARK
            glass -> GLASS_LIGHT
            dark -> PLAIN_DARK
            else -> PLAIN_LIGHT
        }
        if (material === this.material && mainColor == main && gradient == this.gradient &&
            core.contentEquals(this.core) && quad.contentEquals(this.quad)
        ) {
            return false
        }
        this.material = material
        main = mainColor
        this.gradient = gradient
        this.core = core
        this.quad = quad
        lightFill = BubbleSettings.glyphColorFor(mainColor) != Color.WHITE
        setHaloTint(mainColor)
        return true
    }

    /** Colour (rgb) of the halo round the orb and of its shadow: see [setHaloTint]. */
    private var haloRgb = HALO_RGB
    private var shadowRgb = SHADOW_RGB

    /**
     * Tints the halo and shadow ([drawDesignHalo], the fitted halo) with the button's [color]: the
     * glow in the colour itself, the shadow a deeper shade of it, like the design's lavender pair.
     * A light colour (Trắng sữa) keeps the design's lavender, as its own glow would vanish on a
     * light screen. Returns whether the tint changed.
     */
    fun setHaloTint(color: Int): Boolean {
        val light = BubbleSettings.glyphColorFor(color) != Color.WHITE
        val halo = if (light) HALO_RGB else color and 0x00FFFFFF
        val shadow = if (light) SHADOW_RGB else BubbleSettings.mix(color, Color.BLACK, SHADOW_DEEPEN) and 0x00FFFFFF
        if (halo == haloRgb && shadow == shadowRgb) return false
        haloRgb = halo
        shadowRgb = shadow
        return true
    }

    /** One of the four materials (glass or plain, light or dark theme); see [material]. */
    private class Material(
        val glass: Boolean,
        val dark: Boolean,
        /** Background of every style. */
        val shell: Int,
        /** Light rim just inside the edge: the orb's 1 px rim, the bar's highlight (glass only). */
        val rim: Int,
        /** Hairline outside the edge, so the shape holds on any screen. */
        val hairline: Int,
    )

    // ---- Edge style ------------------------------------------------------------------------------

    /**
     * Edge style: a frosted bar [width] x [height] px, vertically centred on [cy], rounded on the
     * side facing the screen, with a slim line of the colour down its middle, softly blurred (glass)
     * or crisp (plain, "Hiệu ứng kính" off), on the same [shell] as the bubble. [attachedSide] is
     * the screen edge it lies against (at [cx]); null draws it free-floating, rounded all round
     * (while it is dragged), centred on [cx].
     */
    fun drawTab(
        canvas: Canvas, cx: Float, cy: Float, width: Float, height: Float, attachedSide: Int?,
        design: Int = BubbleSettings.TAB_GLASS,
    ) {
        // The bar is PILL_WIDTH_DP x PILL_HEIGHT_DP at 100%: its px measures scale with the bar.
        val u = width / 12f
        val v = height / BubbleSettings.PILL_HEIGHT_DP
        // Every design stays inside the bar's touch window (EDGE_WINDOW_*: 32 x 72 dp at 100%).
        when (design) {
            BubbleSettings.TAB_LINE -> return drawLineTab(canvas, cx, cy, u, v, attachedSide)
            BubbleSettings.TAB_FILLED -> return drawFilledTab(canvas, cx, cy, width, height, u, v, attachedSide)
            BubbleSettings.TAB_GEM -> return drawGemTab(canvas, cx, cy, u, v, attachedSide)
        }
        tabShape(cx, cy, width, height, attachedSide)
        // The colour: a slim line down the middle of the bar, well short of its ends.
        val half = STRIP_WIDTH / 2f * u
        strip.set(rect.centerX() - half, rect.top + STRIP_INSET * v, rect.centerX() + half, rect.bottom - STRIP_INSET * v)
        drawTabShadow(canvas, u, v, BAR_SHADOW)

        // The [material]'s shell: the same as the bubble's, glass or plain, light or dark.
        fill.shader = null
        fill.color = shell
        canvas.drawPath(path, fill)

        val save = canvas.save()
        canvas.clipPath(path)
        // A light colour shows as a pale grey on the milk and as true milk on the dark shell (flat,
        // whatever the gradient); a very dark one is lifted on the dark shell.
        val base = when {
            lightFill -> if (dark) BubbleSettings.MILK else LIGHT_STRIP
            dark && Color.luminance(main) < DARK_STAR_LUMINANCE -> lift(main)
            else -> main
        }
        fill.color = base
        fill.shader = if (lightFill) {
            null
        } else {
            colourShader(0f, strip.top, 0f, strip.bottom, strip.centerX(), strip.centerY(), sweep = false, base)
        }
        if (glass) {
            // Glass: the line softly blurred into the frost, a glowing thread, and a 1 px highlight
            // just inside the rounded side (the CSS inset shadow `1px 0 0 white`).
            fill.maskFilter = BlurMaskFilter(STRIP_GLASS_BLUR * u, BlurMaskFilter.Blur.NORMAL)
            val r = strip.width() / 2f
            canvas.drawRoundRect(strip, r, r, fill)
            fill.maskFilter = null
            fill.shader = null
            val shift = if (attachedSide == BubbleSettings.SIDE_LEFT) -u else u
            band.set(path)
            band.offset(shift, 0f)
            // The bar minus itself shifted inwards: a 1 px band along the rounded side.
            band.op(path, Path.Op.REVERSE_DIFFERENCE)
            fill.color = material.rim
            canvas.drawPath(band, fill)
        } else {
            // Plain, like the plain bubble's sparkle: a crisp, rounded line of the colour.
            val r = strip.width() / 2f
            canvas.drawRoundRect(strip, r, r, fill)
            fill.shader = null
        }
        canvas.restoreToCount(save)

        line.color = material.hairline
        line.strokeWidth = 0.5f * density * u.coerceAtMost(1.5f)
        canvas.drawPath(path, line)
    }

    /**
     * Sets [rect], [radii] and [path] to a bar [w] x [h] centred on [cy]: against the screen edge at
     * [cx] on [attachedSide], rounded (radius [w], at most half its height) on the side facing the
     * screen; or free-floating, centred on [cx], rounded all round (null side, while dragged).
     */
    private fun tabShape(cx: Float, cy: Float, w: Float, h: Float, attachedSide: Int?) {
        val top = cy - h / 2f
        val round = minOf(w, h / 2f)
        radii.fill(0f)
        when (attachedSide) {
            BubbleSettings.SIDE_RIGHT -> {
                rect.set(cx - w, top, cx, top + h)
                setCorners(0, round)
                setCorners(3, round)
            }
            BubbleSettings.SIDE_LEFT -> {
                rect.set(cx, top, cx + w, top + h)
                setCorners(1, round)
                setCorners(2, round)
            }
            else -> {
                rect.set(cx - w / 2f, top, cx + w / 2f, top + h)
                radii.fill(w / 2f)
            }
        }
        path.reset()
        path.addRoundRect(rect, radii, Path.Direction.CW)
    }

    /** The bar's soft shadow under [path], in [color], a little below it (fitted into the touch window). */
    private fun drawTabShadow(canvas: Canvas, u: Float, v: Float, color: Int) {
        barShadow.color = color
        barShadow.maskFilter = BlurMaskFilter(6.5f * u, BlurMaskFilter.Blur.NORMAL)
        canvas.save()
        canvas.translate(0f, 2.5f * v)
        canvas.drawPath(path, barShadow)
        canvas.restore()
    }

    /** The edge designs' colours along the bar, top to bottom; light colours get [lightTones]. */
    private fun tabTones(lightTones: IntArray): IntArray = when {
        !lightFill || multiColour -> tones(onDarkShell = dark)
        gradient == BubbleSettings.GRADIENT_NONE -> intArrayOf(lightTones[lightTones.size / 2])
        else -> lightTones
    }

    /**
     * "Kiểu 2 · Vạch sáng": no bar, only a rounded line of the colour 4.5 x 36 dp (at 100%), 4 dp in
     * from the screen edge, glowing softly in its own colour; run through Google's or the "Ngẫu nhiên"
     * colours or the colour's shades top to bottom. Trắng sữa is silver on light screens, milk on dark.
     */
    private fun drawLineTab(canvas: Canvas, cx: Float, cy: Float, u: Float, v: Float, attachedSide: Int?) {
        val lw = 4.5f * u
        val lh = 36f * v
        val gap = 4f * u
        val x = when (attachedSide) {
            BubbleSettings.SIDE_RIGHT -> cx - gap - lw / 2f
            BubbleSettings.SIDE_LEFT -> cx + gap + lw / 2f
            else -> cx
        }
        val t = tabTones(if (dark) intArrayOf(BubbleSettings.MILK, BubbleSettings.MILK, 0xFFDCE0F2.toInt()) else SILVER_RING)
        strip.set(x - lw / 2f, cy - lh / 2f, x + lw / 2f, cy + lh / 2f)
        fill.shader = spread(0f, strip.top, 0f, strip.bottom, t)
        fill.color = Color.BLACK
        // Glow: the same line wider and blurred, at 60%.
        fill.alpha = 0x99
        fill.maskFilter = BlurMaskFilter(4.5f * u, BlurMaskFilter.Blur.NORMAL)
        oval.set(strip.left - 0.6f * lw, strip.top - lw, strip.right + 0.6f * lw, strip.bottom + lw)
        canvas.drawRoundRect(oval, oval.width() / 2f, oval.width() / 2f, fill)
        fill.maskFilter = null
        fill.alpha = 0xFF
        canvas.drawRoundRect(strip, lw / 2f, lw / 2f, fill)
        fill.shader = null
    }

    /**
     * "Kiểu 3 · Viên màu": the bar itself in the colour, running along its length (Google's or the
     * "Ngẫu nhiên" colours, or the colour light to deep), glossy towards its rounded side, with a
     * coloured shadow and the white sparkle in its middle. Trắng sữa makes a pearl bar.
     */
    private fun drawFilledTab(
        canvas: Canvas, cx: Float, cy: Float, width: Float, height: Float, u: Float, v: Float, attachedSide: Int?,
    ) {
        val clamp = Shader.TileMode.CLAMP
        tabShape(cx, cy, width, height, attachedSide)
        drawTabShadow(canvas, u, v, withAlpha(shadowRgb, 0x5C))
        val t = tabTones(PEARL)
        layer.shader = spread(0f, rect.top, 0f, rect.bottom, t)
        layer.color = Color.BLACK
        canvas.drawPath(path, layer)
        val save = canvas.save()
        canvas.clipPath(path)
        // Gloss: light along the rounded (screen-facing) side, fading across the bar...
        val inner = when (attachedSide) {
            BubbleSettings.SIDE_RIGHT -> rect.left
            BubbleSettings.SIDE_LEFT -> rect.right
            else -> rect.left
        }
        val outer = if (inner == rect.left) rect.right else rect.left
        layer.shader = LinearGradient(inner, 0f, outer, 0f, intArrayOf(0x8CFFFFFF.toInt(), 0x1FFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.45f, 1f), clamp)
        canvas.drawRect(rect, layer)
        // ...and a soft highlight near the top.
        layer.shader = RadialGradient(
            rect.centerX(), rect.top + 0.18f * rect.height(), 0.6f * rect.width(),
            intArrayOf(0x99FFFFFF.toInt(), 0x00FFFFFF), null, clamp,
        )
        canvas.drawRect(rect, layer)
        layer.shader = null
        canvas.restoreToCount(save)
        line.shader = null
        line.color = if (dark) HAIRLINE_ON_DARK else HAIRLINE
        line.strokeWidth = 0.5f * density * u.coerceAtMost(1.5f)
        canvas.drawPath(path, line)
        drawSparkle(canvas, rect.centerX(), cy, rect.width(), width = 0.85f, onColour = true)
    }

    /**
     * "Kiểu 4 · Nửa ngọc": half of the bubble's "Viên ngọc" rising from the edge, 18 x 40 dp (at 100%),
     * rounded into a D: a glossy sphere of the colour, lit from the top, deeper towards the edge
     * and the bottom, with a soft highlight and the white sparkle. A whole rounded jewel while dragged.
     */
    private fun drawGemTab(canvas: Canvas, cx: Float, cy: Float, u: Float, v: Float, attachedSide: Int?) {
        val clamp = Shader.TileMode.CLAMP
        val w = 18f * u
        val h = 40f * v
        tabShape(cx, cy, w, h, attachedSide)
        drawTabShadow(canvas, u, v, withAlpha(shadowRgb, 0x5C))
        val t = tabTones(PEARL)
        // The sphere's centre: on the screen edge (half of it is behind the edge), or the middle.
        val sx = when (attachedSide) {
            BubbleSettings.SIDE_RIGHT -> rect.right
            BubbleSettings.SIDE_LEFT -> rect.left
            else -> rect.centerX()
        }
        val save = canvas.save()
        canvas.clipPath(path)
        val toward = if (attachedSide == BubbleSettings.SIDE_LEFT) 1f else -1f
        layer.shader = when {
            t.size == 1 -> null
            multiColour -> spread(rect.left, rect.top, rect.right, rect.bottom, t)
            else -> RadialGradient(sx + toward * 0.45f * w, cy - 0.28f * h, 1.1f * h, t, floatArrayOf(0f, 0.42f, 1f), clamp)
        }
        layer.color = if (t.size == 1) t[0] else Color.BLACK
        canvas.drawRect(rect, layer)
        layer.color = Color.BLACK
        // Roundness: deeper towards the outline...
        layer.shader = RadialGradient(
            sx + toward * 0.25f * w, cy - 0.1f * h, 0.75f * h,
            intArrayOf(0, 0, if (lightFill) 0x262A3060 else 0x4D10121C), floatArrayOf(0f, 0.5f, 1f), clamp,
        )
        canvas.drawRect(rect, layer)
        // ...and a soft highlight at the top, towards the screen.
        oval.set(
            sx + toward * 0.75f * w - 0.28f * w, cy - 0.36f * h,
            sx + toward * 0.75f * w + 0.18f * w, cy - 0.14f * h,
        )
        if (attachedSide == null) oval.offset(rect.centerX() - 0.1f * w - oval.centerX(), 0f)
        layer.shader = RadialGradient(
            oval.centerX(), oval.centerY(), 0.3f * w,
            intArrayOf(0xCCFFFFFF.toInt(), 0x40FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), clamp,
        )
        canvas.drawOval(oval, layer)
        layer.shader = null
        canvas.restoreToCount(save)
        line.shader = null
        line.color = 0x66FFFFFF
        line.strokeWidth = max(1f, u)
        canvas.drawPath(path, line)
        line.color = material.hairline
        line.strokeWidth = 0.5f * density * u.coerceAtMost(1.5f)
        canvas.drawPath(path, line)
        drawSparkle(canvas, rect.centerX(), cy, w, width = 0.55f, onColour = true)
    }

    /** Sets corner [index] (0 top-left, 1 top-right, 2 bottom-right, 3 bottom-left) to radius [r]. */
    private fun setCorners(index: Int, r: Float) {
        radii[index * 2] = r
        radii[index * 2 + 1] = r
    }

    /**
     * The colour's gradient as a shader for a paint whose colour is [base], or null for the flat
     * colour itself. Gradients run from ([x0], [y0]) to ([x1], [y1]); Google's four colours go round
     * ([cx], [cy]) with [sweep] (the sparkle), else along that same line (the bar). [base] stands in
     * for the main colour in the light-to-dark shade.
     */
    private fun colourShader(
        x0: Float, y0: Float, x1: Float, y1: Float, cx: Float, cy: Float, sweep: Boolean, base: Int = main,
    ): Shader? {
        val clamp = Shader.TileMode.CLAMP
        // Centre nudged off the pixel grid: with it exactly on a row of pixel centres, that row gets
        // a bad angle and shows a 1 px line from the centre to the right.
        val sx = cx + SWEEP_NUDGE
        val sy = cy + SWEEP_NUDGE
        return when (gradient) {
            BubbleSettings.GRADIENT_GOOGLE -> if (sweep) {
                SweepGradient(sx, sy, BubbleSettings.GOOGLE_SWEEP, null)
            } else {
                LinearGradient(x0, y0, x1, y1, BubbleSettings.GOOGLE_LINEAR, null, clamp)
            }
            BubbleSettings.GRADIENT_GOOGLE_BLOCKS -> if (sweep) {
                SweepGradient(sx, sy, BubbleSettings.GOOGLE_SEGMENT_COLORS, BubbleSettings.GOOGLE_SEGMENT_STOPS)
            } else {
                LinearGradient(x0, y0, x1, y1, BubbleSettings.GOOGLE_BAND_COLORS, BubbleSettings.GOOGLE_BAND_STOPS, clamp)
            }
            BubbleSettings.GRADIENT_QUAD -> LinearGradient(x0, y0, x1, y1, quad, null, clamp)
            BubbleSettings.GRADIENT_QUAD_BLOCKS ->
                LinearGradient(x0, y0, x1, y1, BubbleSettings.quadBands(quad), BubbleSettings.GOOGLE_BAND_STOPS, clamp)
            BubbleSettings.GRADIENT_SHADE -> LinearGradient(x0, y0, x1, y1, BubbleSettings.shadeColors(base), null, clamp)
            else -> null
        }
    }

    // ---- Round style -----------------------------------------------------------------------------

    /**
     * The orb, diameter [d], centred on ([cx], [cy]). Needs [BubbleSettings.CIRCLE_PADDING_DP] (at
     * the same scale) of room around it: the design's halo spreads to twice the diameter, but the
     * overlay window takes every touch on it, so halo and shadow are fitted inside that padding.
     *
     * Android cannot blur what lies behind an overlay window (and doing it live would cost battery
     * whenever the screen changes), so the frosted look is drawn: an opaque milky shell, the colour
     * deep inside, and frost that gets whiter towards the rim.
     */
    fun drawBubble(
        canvas: Canvas, cx: Float, cy: Float, d: Float, fittedHalo: Boolean = true, glow: Boolean = true,
        design: Int = BubbleSettings.DESIGN_ORB,
    ) {
        val r = d / 2f
        val pad = d * BubbleSettings.CIRCLE_PADDING_DP / BubbleSettings.CIRCLE_DIAMETER_DP
        // Without it, the caller draws the full one ([drawDesignHalo]) underneath. [glow] false
        // ("Quầng sáng" off) keeps only its light shadow. The same halo for every design.
        if (fittedHalo) drawHalo(canvas, cx, cy, r, pad, glow)

        rect.set(cx - r, cy - r, cx + r, cy + r)
        // The other designs stay inside the diameter, as the orb does: the window only has the
        // halo's padding round it, and the dismiss target sizes the button by its diameter.
        when (design) {
            BubbleSettings.DESIGN_LIQUID -> return drawLiquid(canvas, cx, cy, d)
            BubbleSettings.DESIGN_RING -> return drawRing(canvas, cx, cy, d)
            BubbleSettings.DESIGN_GEM -> return drawGem(canvas, cx, cy, d)
        }
        if (!glass) {
            drawPlainBubble(canvas, cx, cy, r)
            drawSparkle(canvas, cx, cy, d, colored = true)
            return
        }
        val clamp = Shader.TileMode.CLAMP
        path.reset()
        path.addCircle(cx, cy, r, Path.Direction.CW)

        // The system's dark theme turns the milk shell into dark glass: the same layers, with the
        // frost dark instead of milky and the light effects toned down so they don't glare.
        fill.shader = null
        fill.color = shell
        canvas.drawCircle(cx, cy, r, fill)

        val save = canvas.save()
        canvas.clipPath(path)

        // Core: a round disc inset 12% holding the blobs, the whole disc blurred by 0.1 D, so the
        // colours melt into one soft round cloud.
        blurredCore(d)?.let { canvas.drawBitmap(it, cx - it.width / 2f, cy - it.height / 2f, bitmapPaint) }

        // Frost: clear in the middle, milkier (or darker) towards the rim...
        val frostR = d * hypot(0.5f, 0.52f)
        layer.shader = RadialGradient(
            cx, cy + 0.02f * d, frostR,
            if (dark) {
                intArrayOf(shellAlpha(0), shellAlpha(0), shellAlpha(0x73), shellAlpha(0xD9), shellAlpha(0xD9))
            } else {
                intArrayOf(shellAlpha(0), shellAlpha(0), shellAlpha(0x8C), 0xF0F6F5FC.toInt(), 0xF0F6F5FC.toInt())
            },
            floatArrayOf(0f, 0.34f, 0.58f, 0.8f, 1f), clamp,
        )
        canvas.drawRect(rect, layer)
        // ...a pink sheen at the top...
        layer.shader = RadialGradient(
            cx - 0.08f * d, cy - 0.42f * d, 0.34f * d * hypot(0.58f, 0.92f),
            intArrayOf(if (dark) 0x38FCECF8 else 0xB3FCECF8.toInt(), 0x00FCECF8), null, clamp,
        )
        canvas.drawRect(rect, layer)
        // ...and light gathering inside the bottom of the rim (an inset glow lifted by 0.06 D).
        val glowSigma = 0.07f * d
        val glowR = r + 2f * glowSigma
        layer.shader = RadialGradient(
            cx, cy - 0.06f * d, glowR,
            if (dark) {
                intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x0BFFFFFF, 0x24FFFFFF, 0x3CFFFFFF, 0x45FFFFFF)
            } else {
                intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x1CFFFFFF, 0x59FFFFFF, 0x96FFFFFF.toInt(), 0xADFFFFFF.toInt())
            },
            floatArrayOf(0f, (r - 2f * glowSigma) / glowR, (r - glowSigma) / glowR, r / glowR, (r + glowSigma) / glowR, 1f),
            clamp,
        )
        canvas.drawRect(rect, layer)
        layer.shader = null
        canvas.restoreToCount(save)

        // 1 px white rim inside the edge, and a faint hairline outside it (dark on light screens,
        // light on the dark glass).
        val px = max(1f, density * d / (BubbleSettings.CIRCLE_DIAMETER_DP * density))
        line.strokeWidth = px
        line.color = material.rim
        canvas.drawCircle(cx, cy, r - px / 2f, line)
        line.strokeWidth = 0.5f * px
        line.color = material.hairline
        canvas.drawCircle(cx, cy, r + 0.25f * px, line)

        drawSparkle(canvas, cx, cy, d)
    }

    /**
     * The orb's halo and shadow as the design draws them, for an orb of diameter [d] centred on
     * ([cx], [cy]), to go under [drawBubble] with `fittedHalo = false`. It reaches [DESIGN_HALO_EXTENT]
     * x [d] from the centre each way. [alphaScale] multiplies every alpha (for a window whose own
     * alpha is below 1).
     * - "Quầng khuếch tán": a lavender radial glow 2 D wide, lowered by 0.18 D (CSS
     *   `radial-gradient(circle, rgba(128,146,232,.30) 0%, .12 38%, 0 66%)`, sized to the farthest
     *   corner of its 2 D box);
     * - the milk shell's shadow, `0 0.2D 0.5D rgba(96,112,200,.22)`: a disc blurred with a Gaussian
     *   of 0.25 D, 0.2 D down.
     */
    fun drawDesignHalo(canvas: Canvas, cx: Float, cy: Float, d: Float, alphaScale: Float = 1f) {
        val clamp = Shader.TileMode.CLAMP
        fun lavender(rgb: Int, alpha: Float) = ((alpha * alphaScale * 255f).roundToInt().coerceIn(0, 255) shl 24) or rgb
        val haloR = d * sqrt(2f)
        layer.shader = RadialGradient(
            cx, cy + 0.18f * d, haloR,
            intArrayOf(lavender(haloRgb, 0.30f), lavender(haloRgb, 0.12f), lavender(haloRgb, 0f)),
            floatArrayOf(0f, 0.38f, 0.66f), clamp,
        )
        canvas.drawCircle(cx, cy + 0.18f * d, haloR * 0.66f, layer)
        // A blurred disc's edge: the Gaussian's cumulative falloff, from 2 sigma inside to 3 outside.
        val r = d / 2f
        val sigma = 0.25f * d
        val shadowR = r + 3f * sigma
        val falloff = floatArrayOf(0.977f, 0.841f, 0.5f, 0.159f, 0.023f, 0.0013f)
        val stops = FloatArray(falloff.size) { ((r + (it - 2) * sigma).coerceAtLeast(0f)) / shadowR }
        layer.shader = RadialGradient(
            cx, cy + 0.2f * d, shadowR,
            IntArray(falloff.size) { lavender(shadowRgb, 0.22f * falloff[it]) }, stops, clamp,
        )
        canvas.drawCircle(cx, cy + 0.2f * d, shadowR, layer)
        layer.shader = null
    }

    /**
     * Lavender shadow and halo round the orb, fading out at the window's edge ([pad] past the rim):
     * the design's shadow (0.2 D down, 0.5 D blur) and halo (2 D wide) squeezed into that room. Only
     * when there is no window for the full one ([drawDesignHalo]); the shadow alone without [glow].
     */
    private fun drawHalo(canvas: Canvas, cx: Float, cy: Float, r: Float, pad: Float, glow: Boolean) {
        val clamp = Shader.TileMode.CLAMP
        val drop = pad * 0.3f
        val shadowR = r + pad - drop
        layer.shader = RadialGradient(
            cx, cy + drop, shadowR,
            intArrayOf(withAlpha(shadowRgb, 0x38), withAlpha(shadowRgb, 0x38), withAlpha(shadowRgb, 0x1A), withAlpha(shadowRgb, 0x08), 0),
            floatArrayOf(0f, (r * 0.9f) / shadowR, (r + 0.4f * (shadowR - r)) / shadowR, (r + 0.75f * (shadowR - r)) / shadowR, 1f),
            clamp,
        )
        canvas.drawCircle(cx, cy + drop, shadowR, layer)
        if (!glow) {
            layer.shader = null
            return
        }
        val lift = drop * 0.6f
        val haloR = r + pad - lift
        layer.shader = RadialGradient(
            cx, cy + lift, haloR,
            intArrayOf(withAlpha(haloRgb, 0x24), withAlpha(haloRgb, 0x24), withAlpha(haloRgb, 0x0F), 0),
            floatArrayOf(0f, r / haloR, (r + 0.5f * (haloR - r)) / haloR, 1f),
            clamp,
        )
        canvas.drawCircle(cx, cy + lift, haloR, layer)
        layer.shader = null
    }

    /**
     * The [core] blobs over a box of side [box] centred on ([cx], [cy]), drawn as a disc of radius
     * [extent] (the blobs outside it are cut off).
     */
    private fun drawBlobs(canvas: Canvas, cx: Float, cy: Float, box: Float, extent: Float) {
        val left = cx - box / 2f
        val top = cy - box / 2f
        for (b in blobs) {
            val reach = box * b.reach * hypot(max(b.x, 1f - b.x), max(b.y, 1f - b.y))
            layer.shader = RadialGradient(
                left + b.x * box, top + b.y * box, reach,
                b.color, b.color and 0x00FFFFFF, Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, extent, layer)
        }
        layer.shader = null
    }

    /**
     * The blobs actually drawn: [core], except that Trắng sữa (no blobs) gets a cloud of milk in the
     * dark theme, where its shell is dark glass.
     */
    private val blobs: Array<Blob> get() = if (dark && core.isEmpty()) DARK_MILK_CORE else core

    /** The last core drawn by [blurredCore], for the size and colours in [coreKey]. */
    private var coreBitmap: Bitmap? = null
    private var coreKey = 0

    /**
     * The orb's core for diameter [d], as the design's CSS draws it: the blobs in a round disc of
     * radius 0.38 D (inset 12%), then the whole disc blurred (`filter: blur(0.1 D)`, a Gaussian of
     * that standard deviation). Null for a core without colour (Trắng sữa).
     *
     * Android has no blur for a plain canvas below API 31, so it is computed here, once per size and
     * colour: the button only redraws on a change, and drawing the kept bitmap costs nothing.
     */
    private fun blurredCore(d: Float): Bitmap? {
        val blobs = blobs
        if (blobs.isEmpty()) return null
        var key = d.toBits()
        for (b in blobs) {
            key = 31 * key + b.color
            key = 31 * key + b.x.toBits()
            key = 31 * key + b.y.toBits()
            key = 31 * key + b.reach.toBits()
        }
        coreBitmap?.let { if (key == coreKey) return it }
        val coreR = 0.38f * d
        val sigma = 0.1f * d
        // Room for the blur to spread: three standard deviations each side.
        val size = ceil(2f * (coreR + 3f * sigma)).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawBlobs(Canvas(bitmap), size / 2f, size / 2f, 2f * coreR, coreR)
        gaussianBlur(bitmap, sigma)
        coreBitmap = bitmap
        coreKey = key
        return bitmap
    }

    /**
     * Blurs [bitmap] in place with a Gaussian of standard deviation [sigma] px, approximated by three
     * box blurs per direction (on premultiplied colour, so transparent pixels don't darken the edges;
     * outside the bitmap counts as transparent).
     */
    private fun gaussianBlur(bitmap: Bitmap, sigma: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val channels = Array(4) { FloatArray(w * h) }
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) / 255f
            channels[0][i] = a
            channels[1][i] = (p shr 16 and 0xFF) * a
            channels[2][i] = (p shr 8 and 0xFF) * a
            channels[3][i] = (p and 0xFF) * a
        }
        val tmp = FloatArray(w * h)
        for (radius in boxRadii(sigma)) {
            for (c in channels) {
                boxBlur(c, tmp, w, h, radius, horizontal = true)
                boxBlur(tmp, c, w, h, radius, horizontal = false)
            }
        }
        for (i in pixels.indices) {
            val a = channels[0][i]
            pixels[i] = if (a <= 1f / 512f) {
                0
            } else {
                fun ch(c: Int) = (channels[c][i] / a).roundToInt().coerceIn(0, 255)
                ((a * 255f).roundToInt().coerceIn(0, 255) shl 24) or (ch(1) shl 16) or (ch(2) shl 8) or ch(3)
            }
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    /** Radii of the three box blurs that together approximate a Gaussian of [sigma]. */
    private fun boxRadii(sigma: Float): IntArray {
        val n = 3
        var lower = sqrt(12f * sigma * sigma / n + 1f).toInt()
        if (lower % 2 == 0) lower--
        val upper = lower + 2
        val m = ((12f * sigma * sigma - n * lower * lower - 4f * n * lower - 3f * n) / (-4f * lower - 4f)).roundToInt()
        return IntArray(n) { ((if (it < m) lower else upper) - 1) / 2 }
    }

    /** One box blur pass of [radius] over [src] (a [w] x [h] channel) into [dst], along rows or columns. */
    private fun boxBlur(src: FloatArray, dst: FloatArray, w: Int, h: Int, radius: Int, horizontal: Boolean) {
        val lines = if (horizontal) h else w
        val length = if (horizontal) w else h
        val step = if (horizontal) 1 else w
        val scale = 1f / (2 * radius + 1)
        for (line in 0 until lines) {
            val start = if (horizontal) line * w else line
            var sum = 0f
            for (k in 0..minOf(radius, length - 1)) sum += src[start + k * step]
            for (k in 0 until length) {
                dst[start + k * step] = sum * scale
                val add = k + radius + 1
                if (add < length) sum += src[start + add * step]
                val remove = k - radius
                if (remove >= 0) sum -= src[start + remove * step]
            }
        }
    }

    /**
     * Glass off: a plain circle in the [shell] colour, like the orb and the edge bar; the colour goes
     * into the sparkle ([drawSparkle] with `colored`), like the orb keeps its colour inside.
     */
    private fun drawPlainBubble(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        fill.shader = null
        fill.color = shell
        canvas.drawCircle(cx, cy, r, fill)
        line.color = material.hairline
        line.strokeWidth = density * 0.5f
        canvas.drawCircle(cx, cy, r, line)
    }

    /** [color] mixed 45% towards white, opaque: a dark colour made readable on the dark plain bubble. */
    private fun lift(color: Int): Int {
        fun ch(shift: Int) = ((color shr shift and 0xFF) * 0.55f + 255 * 0.45f).roundToInt()
        return OPAQUE or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /**
     * Four-point sparkle with concave sides, 0.4 D across.
     * - On the orb: 92% white with a soft white glow so the colour shows faintly through, or dark
     *   (no glow) on a light colour.
     * - [colored] (the plain bubble): filled with the colour or its gradient. On the milk white a
     *   light colour (Trắng sữa), which would vanish, turns dark; on the dark theme's [shell] a
     *   very dark colour (Than chì) is lifted a little instead, and Trắng sữa stays white.
     */
    private fun drawSparkle(
        canvas: Canvas, cx: Float, cy: Float, d: Float, colored: Boolean = false, width: Float = 0.4f,
        /** Drawn on the colour itself, not on the shell: a light colour gets the dark star in either theme. */
        onColour: Boolean = false,
    ) {
        // The design's 24-unit star, drawn [width] D wide (0.4 D on the orb).
        val u = width * d / 24f
        val ox = cx - 12f * u
        val oy = cy - 12f * u
        fun x(v: Float) = ox + v * u
        fun y(v: Float) = oy + v * u
        path.reset()
        path.moveTo(x(12f), y(1.5f))
        path.cubicTo(x(12.9f), y(8.2f), x(15.8f), y(11.1f), x(22.5f), y(12f))
        path.cubicTo(x(15.8f), y(12.9f), x(12.9f), y(15.8f), x(12f), y(22.5f))
        path.cubicTo(x(11.1f), y(15.8f), x(8.2f), y(12.9f), x(1.5f), y(12f))
        path.cubicTo(x(8.2f), y(11.1f), x(11.1f), y(8.2f), x(12f), y(1.5f))
        path.close()
        sparkle.shader = null
        if (colored && (dark || !lightFill)) {
            val base = if (dark && Color.luminance(main) < DARK_STAR_LUMINANCE) lift(main) else main or OPAQUE
            sparkle.color = base
            sparkle.shader = colourShader(ox, oy, ox + 24f * u, oy + 24f * u, cx, cy, sweep = true, base)
            sparkle.clearShadowLayer()
        } else if (lightFill && (!dark || onColour)) {
            sparkle.color = (BubbleSettings.glyphColorFor(main) and 0x00FFFFFF) or (0xE6 shl 24)
            sparkle.clearShadowLayer()
        } else {
            sparkle.color = 0xEBFDFAFF.toInt()
            // The design's glow is a Gaussian of 0.06 D standard deviation (for the 0.4 D star);
            // Android takes a radius, of which the standard deviation is about 0.58.
            sparkle.setShadowLayer(0.06f * d * (width / 0.4f) / 0.58f, 0f, 0f, 0xB3FFFFFF.toInt())
        }
        canvas.drawPath(path, sparkle)
        sparkle.shader = null
    }

    // ---- Other designs ("Mẫu bong bóng") -------------------------------------------------------------

    /**
     * The colours the other designs spread over the button, light to deep: Google's four (in the
     * order they go round its "G"), the "Ngẫu nhiên" four, or the main colour's light, true and deep
     * shades, only the colour itself with "Màu chuyển" off. Trắng sữa, which would vanish on white,
     * becomes a pearl of white and silvery lavender. [onDarkShell]: drawn over the dark theme's
     * shell, where a very dark colour (Than chì) is lifted so it shows.
     */
    private fun tones(onDarkShell: Boolean = false): IntArray = when (gradient) {
        BubbleSettings.GRADIENT_GOOGLE, BubbleSettings.GRADIENT_GOOGLE_BLOCKS -> GOOGLE_TONES
        BubbleSettings.GRADIENT_QUAD, BubbleSettings.GRADIENT_QUAD_BLOCKS -> quad
        else -> {
            val c = when {
                lightFill -> PEARL[1]
                onDarkShell && Color.luminance(main) < DARK_STAR_LUMINANCE -> lift(main)
                else -> main or OPAQUE
            }
            when {
                gradient == BubbleSettings.GRADIENT_NONE -> intArrayOf(c)
                lightFill -> PEARL
                else -> intArrayOf(BubbleSettings.mix(c, Color.WHITE, 0.4f), c, BubbleSettings.mix(c, Color.BLACK, 0.22f))
            }
        }
    }

    /** Several colours (Google, Ngẫu nhiên) rather than the shades of one. */
    private val multiColour: Boolean
        get() = gradient == BubbleSettings.GRADIENT_GOOGLE || gradient == BubbleSettings.GRADIENT_GOOGLE_BLOCKS ||
            gradient == BubbleSettings.GRADIENT_QUAD || gradient == BubbleSettings.GRADIENT_QUAD_BLOCKS

    /** "Màu chuyển" off on a several-colour choice: its colours as solid blocks, not blended. */
    private val blocks: Boolean
        get() = gradient == BubbleSettings.GRADIENT_GOOGLE_BLOCKS || gradient == BubbleSettings.GRADIENT_QUAD_BLOCKS

    /** [colors] along the line from ([x0], [y0]) to ([x1], [y1]): blended, or in equal hard bands. */
    private fun spread(x0: Float, y0: Float, x1: Float, y1: Float, colors: IntArray, hard: Boolean = blocks): Shader {
        val clamp = Shader.TileMode.CLAMP
        if (colors.size == 1) return LinearGradient(x0, y0, x1, y1, colors[0], colors[0], clamp)
        if (!hard) return LinearGradient(x0, y0, x1, y1, colors, null, clamp)
        val n = colors.size
        return LinearGradient(
            x0, y0, x1, y1, IntArray(2 * n) { colors[it / 2] }, FloatArray(2 * n) { ((it + 1) / 2).toFloat() / n }, clamp,
        )
    }

    /** [colors] round ([cx], [cy]) starting at 12 o'clock, closing the loop; hard segments if [hard]. */
    private fun sweep(cx: Float, cy: Float, colors: IntArray, hard: Boolean = blocks): Shader {
        val shader = when {
            colors.size == 1 -> SweepGradient(cx, cy, colors[0], colors[0])
            !hard -> SweepGradient(cx, cy, colors + colors[0], null)
            else -> {
                val n = colors.size
                SweepGradient(cx, cy, IntArray(2 * n) { colors[it / 2] }, FloatArray(2 * n) { ((it + 1) / 2).toFloat() / n })
            }
        }
        matrix.setRotate(-90f, cx, cy)
        shader.setLocalMatrix(matrix)
        return shader
    }

    /** Light rim inside the edge and hairline outside it, as on the orb, for the designs drawn on glass. */
    private fun drawGlassEdge(canvas: Canvas, cx: Float, cy: Float, r: Float, d: Float, rim: Int) {
        val px = max(1f, d / BubbleSettings.CIRCLE_DIAMETER_DP)
        line.shader = null
        line.strokeWidth = px
        line.color = rim
        canvas.drawCircle(cx, cy, r - px / 2f, line)
        line.strokeWidth = 0.5f * px
        line.color = material.hairline
        canvas.drawCircle(cx, cy, r + 0.25f * px, line)
    }

    /**
     * "Kiểu 2 · Giọt nước", after the liquid-glass icon: a thick rim of milky glass (dark glass in the
     * dark theme) round a light disc of the colour, in which a swirl of the deeper colours curls in
     * from the top right, with a lighter band along its edge. Light catches the top left of the rim;
     * a small sparkle floats on the swirl.
     */
    private fun drawLiquid(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        val r = d / 2f
        val clamp = Shader.TileMode.CLAMP
        val t = tones()
        val single = !multiColour
        // The light disc and the swirl: pastel versions of the colours, and the colours themselves
        // from deep (top right) to light (bottom left) for one colour.
        val pastel = IntArray(t.size) { BubbleSettings.mix(t[it], Color.WHITE, if (single) 0.62f else 0.5f) }
        val swirl = if (single) t.reversedArray() else t
        val ri = 0.8f * r

        fill.shader = null
        fill.color = shell
        canvas.drawCircle(cx, cy, r, fill)
        // The rim's glass takes a little of the button's colour (the halo's: blue for Google, the
        // deepest for "Ngẫu nhiên"), most of it right round the disc.
        val tint = BubbleSettings.mix(haloRgb or OPAQUE, Color.WHITE, 0.45f)
        layer.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(0, 0, withAlpha(tint, if (dark) 0x4D else 0x80), withAlpha(tint, if (dark) 0x0F else 0x1F)),
            floatArrayOf(0f, ri / r, ri / r + 0.01f, 1f), clamp,
        )
        canvas.drawCircle(cx, cy, r, layer)

        val save = canvas.save()
        path.reset()
        path.addCircle(cx, cy, ri, Path.Direction.CW)
        canvas.clipPath(path)
        layer.shader = spread(cx - ri, cy - ri, cx + ri, cy + ri, if (pastel.size == 1) intArrayOf(pastel[0], pastel[0]) else pastel, hard = false)
        canvas.drawCircle(cx, cy, ri, layer)
        // The swirl, its lighter band first (the same curve a little to the left), in units of ri.
        fun swirlPath(dx: Float, dy: Float) {
            fun x(v: Float) = cx + (v + dx) * ri
            fun y(v: Float) = cy + (v + dy) * ri
            path.reset()
            path.moveTo(x(0.10f), y(-1.25f))
            path.cubicTo(x(-0.55f), y(-0.95f), x(-0.78f), y(-0.30f), x(-0.30f), y(0.05f))
            path.cubicTo(x(0.08f), y(0.33f), x(-0.08f), y(0.85f), x(-0.55f), y(1.25f))
            path.lineTo(x(1.4f), y(1.25f))
            path.lineTo(x(1.4f), y(-1.25f))
            path.close()
        }
        val bandColors = IntArray(swirl.size) { BubbleSettings.mix(swirl[it], Color.WHITE, 0.3f) }
        swirlPath(-0.24f, 0.05f)
        layer.shader = spread(cx + ri, cy - ri, cx - 0.5f * ri, cy + ri, bandColors)
        canvas.drawPath(path, layer)
        swirlPath(0f, 0f)
        layer.shader = spread(cx + ri, cy - ri, cx - 0.5f * ri, cy + ri, swirl)
        canvas.drawPath(path, layer)
        // Depth: the rim shades the disc's edge, more at the top, and a soft gloss lights its top left.
        val shade = BubbleSettings.mix(t[t.size - 1], Color.BLACK, 0.35f)
        layer.shader = RadialGradient(
            cx, cy + 0.08f * ri, 1.06f * ri,
            intArrayOf(0, 0, withAlpha(shade, 0x14), withAlpha(shade, 0x4D)),
            floatArrayOf(0f, 0.72f, 0.88f, 1f), clamp,
        )
        canvas.drawCircle(cx, cy, ri, layer)
        layer.shader = RadialGradient(
            cx - 0.4f * ri, cy - 0.48f * ri, 0.62f * ri,
            intArrayOf(if (dark) 0x59FFFFFF else 0xA6FFFFFF.toInt(), 0x00FFFFFF), null, clamp,
        )
        canvas.drawCircle(cx, cy, ri, layer)
        layer.shader = null
        canvas.restoreToCount(save)

        // The disc's glass edge: a white line just outside it, a faint shade on it.
        val px = max(1f, d / BubbleSettings.CIRCLE_DIAMETER_DP)
        line.shader = null
        line.strokeWidth = px
        line.color = if (dark) 0x59FFFFFF else 0xE6FFFFFF.toInt()
        canvas.drawCircle(cx, cy, ri + px / 2f, line)
        line.color = withAlpha(shade, 0x33)
        line.strokeWidth = 0.75f * px
        canvas.drawCircle(cx, cy, ri - 0.4f * px, line)
        // Light on the rim: a bright arc at the top left, a faint one at the bottom right.
        val mid = (ri + r) / 2f
        val rimWidth = r - ri
        oval.set(cx - mid, cy - mid, cx + mid, cy + mid)
        stroke.shader = null
        stroke.strokeWidth = 0.42f * rimWidth
        stroke.maskFilter = BlurMaskFilter(0.22f * rimWidth, BlurMaskFilter.Blur.NORMAL)
        stroke.color = if (dark) 0x66FFFFFF else 0xF2FFFFFF.toInt()
        canvas.drawArc(oval, 196f, 92f, false, stroke)
        stroke.color = if (dark) 0x26FFFFFF else 0x99FFFFFF.toInt()
        canvas.drawArc(oval, 22f, 46f, false, stroke)
        stroke.maskFilter = null
        drawGlassEdge(canvas, cx, cy, r, d, if (dark) 0x4DFFFFFF else 0xD9FFFFFF.toInt())

        drawSparkle(canvas, cx + 0.15f * d, cy - 0.07f * d, d, width = 0.24f, onColour = true)
    }

    /**
     * "Kiểu 3 · Vòng sáng": a ring of the colour that glows softly on the shell (milk, or dark glass
     * in the dark theme), going round through Google's or the "Ngẫu nhiên" colours, or the shades of
     * one colour; the sparkle inside takes the colour, as on the plain bubble.
     */
    private fun drawRing(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        val r = d / 2f
        val clamp = Shader.TileMode.CLAMP
        // Trắng sữa's pearl would vanish on the milk shell: there the ring is silvery lavender.
        val t = when {
            !lightFill || dark || multiColour -> tones(onDarkShell = dark)
            gradient == BubbleSettings.GRADIENT_NONE -> intArrayOf(SILVER_RING[1])
            else -> SILVER_RING
        }

        fill.shader = null
        fill.color = shell
        canvas.drawCircle(cx, cy, r, fill)
        val save = canvas.save()
        path.reset()
        path.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.clipPath(path)
        // A faint wash of the colour in the middle, as if the ring lit it.
        layer.shader = RadialGradient(
            cx, cy, 0.36f * d,
            intArrayOf(withAlpha(t[0], if (dark) 0x2E else 0x24), withAlpha(t[0], 0)), null, clamp,
        )
        canvas.drawCircle(cx, cy, r, layer)
        layer.shader = null

        val ringR = 0.325f * d
        val width = 0.085f * d
        val ring = sweep(cx, cy, t)
        stroke.shader = ring
        stroke.color = Color.BLACK
        // Glow first (wider, blurred, at 70%), then the crisp ring on it.
        stroke.alpha = if (dark) 0xCC else 0xB3
        stroke.strokeWidth = 1.7f * width
        stroke.maskFilter = BlurMaskFilter(0.07f * d, BlurMaskFilter.Blur.NORMAL)
        canvas.drawCircle(cx, cy, ringR, stroke)
        stroke.maskFilter = null
        stroke.alpha = 0xFF
        stroke.strokeWidth = width
        canvas.drawCircle(cx, cy, ringR, stroke)
        stroke.shader = null
        // The glass's sheen over everything, brightest at the top.
        layer.shader = RadialGradient(
            cx - 0.06f * d, cy - 0.44f * d, 0.42f * d,
            intArrayOf(if (dark) 0x30FFFFFF else 0xA6FFFFFF.toInt(), 0x00FFFFFF), null, clamp,
        )
        canvas.drawRect(rect, layer)
        layer.shader = null
        canvas.restoreToCount(save)
        drawGlassEdge(canvas, cx, cy, r, d, if (dark) 0x4DFFFFFF else 0xD9FFFFFF.toInt())

        drawSparkle(canvas, cx, cy, d, colored = true, width = 0.3f)
    }

    /**
     * "Kiểu 4 · Viên ngọc": the whole bubble a glossy sphere of the colour (lit from the top left,
     * deeper towards the bottom right; Google's and the "Ngẫu nhiên" colours run across it), with a
     * soft highlight, light caught in the bottom of its edge and the white sparkle in the middle.
     * Trắng sữa makes a pearl. It is its own colour, so it looks the same in either theme.
     */
    private fun drawGem(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        val r = d / 2f
        val clamp = Shader.TileMode.CLAMP
        val t = tones()

        val save = canvas.save()
        path.reset()
        path.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.clipPath(path)
        layer.shader = when {
            t.size == 1 -> null
            multiColour -> spread(cx - r, cy - r, cx + r, cy + r, t)
            else -> RadialGradient(cx - 0.17f * d, cy - 0.2f * d, 0.86f * d, t, floatArrayOf(0f, 0.42f, 1f), clamp)
        }
        layer.color = if (t.size == 1) t[0] else Color.BLACK
        canvas.drawCircle(cx, cy, r, layer)
        layer.color = Color.BLACK
        // Roundness: deeper towards the bottom right edge...
        layer.shader = RadialGradient(
            cx - 0.08f * d, cy - 0.1f * d, 0.64f * d,
            intArrayOf(0, 0, if (lightFill) 0x262A3060 else 0x4D10121C), floatArrayOf(0f, 0.55f, 1f), clamp,
        )
        canvas.drawCircle(cx, cy, r, layer)
        // ...light bouncing back up into the bottom of the edge...
        layer.shader = RadialGradient(
            cx, cy - 0.1f * d, 0.6f * d,
            intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x4DFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.68f, 0.88f, 1f), clamp,
        )
        canvas.drawCircle(cx, cy, r, layer)
        // ...and a soft highlight at the top left.
        oval.set(cx - 0.3f * d, cy - 0.38f * d, cx + 0.04f * d, cy - 0.14f * d)
        layer.shader = RadialGradient(
            oval.centerX(), oval.centerY(), 0.17f * d,
            intArrayOf(0xD9FFFFFF.toInt(), 0x59FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), clamp,
        )
        canvas.drawOval(oval, layer)
        layer.shader = null
        canvas.restoreToCount(save)
        drawGlassEdge(canvas, cx, cy, r, d, 0x66FFFFFF)

        drawSparkle(canvas, cx, cy, d, width = 0.34f, onColour = true)
    }

    /**
     * Colour choice in Settings: a flat orb [d] wide (milk, or dark glass in the dark theme, the core
     * over its whole width, frost), no sparkle.
     */
    fun drawSwatch(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        val r = d / 2f
        fill.shader = null
        fill.color = shell
        canvas.drawCircle(cx, cy, r, fill)
        path.reset()
        path.addCircle(cx, cy, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(path)
        drawBlobs(canvas, cx, cy, d, r)
        layer.shader = RadialGradient(
            cx, cy + 0.02f * d, d * hypot(0.5f, 0.52f),
            if (dark) {
                intArrayOf(shellAlpha(0), shellAlpha(0), shellAlpha(0xB3), shellAlpha(0xB3))
            } else {
                intArrayOf(shellAlpha(0), shellAlpha(0), shellAlpha(0xD9), shellAlpha(0xD9))
            },
            floatArrayOf(0f, 0.3f, 0.82f, 1f), Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(cx, cy, r, layer)
        layer.shader = null
        canvas.restoreToCount(save)
        line.color = material.hairline
        line.strokeWidth = density
        canvas.drawCircle(cx, cy, r - density / 2f, line)
    }

    companion object {
        /** [drawDesignHalo] reaches this many diameters from the orb's centre (the shadow, below). */
        const val DESIGN_HALO_EXTENT = 1.2f
        /** Edge bar (PILL_WIDTH_DP x PILL_HEIGHT_DP at this scale): the colour line's width, its gap to each end, and its blur when glass. */
        private const val STRIP_WIDTH = 4f
        private const val STRIP_INSET = 14f
        private const val STRIP_GLASS_BLUR = 2.2f
        /** The design's lavender halo and shadow: the tint for light colours, and the starting one. */
        private const val HALO_RGB = 0x8092E8
        private const val SHADOW_RGB = 0x6070C8
        /** How much darker than the halo the shadow is (the design's pair differs about this much). */
        private const val SHADOW_DEEPEN = 0.25f

        private fun withAlpha(rgb: Int, alpha: Int) = (alpha shl 24) or (rgb and 0x00FFFFFF)

        private const val OPAQUE = 0xFF000000.toInt()
        /** The shell of every style (orb, plain bubble, edge bar) in the dark theme: deep blue-grey glass. */
        private const val SHELL_DARK = 0xFF1D2130.toInt()
        /** Trắng sữa's core on dark glass: one soft cloud of milk. */
        private val DARK_MILK_CORE = arrayOf(Blob(0.45f, 0.50f, BubbleSettings.MILK, 0.58f))
        /** Hairline round a shell in the dark theme. */
        private const val HAIRLINE_ON_DARK = 0x29FFFFFF

        // The four materials, every colour of the shell in one place.
        private val GLASS_LIGHT = Material(glass = true, dark = false, BubbleSettings.MILK, rim = 0xD9FFFFFF.toInt(), HAIRLINE)
        private val GLASS_DARK = Material(glass = true, dark = true, SHELL_DARK, rim = 0x4DFFFFFF, HAIRLINE_ON_DARK)
        private val PLAIN_LIGHT = Material(glass = false, dark = false, BubbleSettings.MILK, rim = 0, HAIRLINE)
        private val PLAIN_DARK = Material(glass = false, dark = true, SHELL_DARK, rim = 0, HAIRLINE_ON_DARK)
        /** On the dark plain bubble, flat colours darker than this get [lift]ed so the star shows. */
        private const val DARK_STAR_LUMINANCE = 0.12f
        /** Outer hairline (ink at 10%) that keeps the edge on white screens. */
        private const val HAIRLINE = 0x1A12141A
        /** The bar's lavender shadow (rgb 96,112,200), never black. */
        private const val BAR_SHADOW = 0x476070C8
        /** Strip colour for light colours (Trắng sữa), whose own colour would not show on the milk. */
        private const val LIGHT_STRIP = 0xFFE4E6F0.toInt()
        private const val SWEEP_NUDGE = 0.37f
        /** Google's colours for the other designs, in the order they go round its "G" (clockwise from the top). */
        private val GOOGLE_TONES = intArrayOf(
            BubbleSettings.GOOGLE_RED, BubbleSettings.GOOGLE_BLUE, BubbleSettings.GOOGLE_GREEN, BubbleSettings.GOOGLE_YELLOW,
        )
        /** Trắng sữa in the other designs: white, then silvery lavender, light to deep. */
        private val PEARL = intArrayOf(0xFFFFFFFF.toInt(), 0xFFDCE0F2.toInt(), 0xFFAEB6DC.toInt())
        /** Trắng sữa's ring on the milk shell ("Vòng sáng", light theme), where the pearl would not show. */
        private val SILVER_RING = intArrayOf(0xFFC3C9E6.toInt(), 0xFF9AA3CF.toInt(), 0xFF7C86BD.toInt())
    }
}

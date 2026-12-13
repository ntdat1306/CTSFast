// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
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
import androidx.core.graphics.PathParser
import com.ctsfast.R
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
    private val cut = Path()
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
            BubbleSettings.TAB_DISH -> return drawDishTab(canvas, cx, cy, u, v, attachedSide)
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
     * "Kiểu 3 · Rãnh lõm", the edge's "Đĩa lõm": a raised neumorphic bar 16 x 56 dp (at 100%) of the
     * shell, lit at the top and shaded towards the bottom, with a slot pressed into it (its gradient
     * the other way round, a soft shadow cast inside its top edge, light caught inside its bottom one)
     * and a line of the colour glowing softly at the bottom of the slot.
     */
    private fun drawDishTab(canvas: Canvas, cx: Float, cy: Float, u: Float, v: Float, attachedSide: Int?) {
        val clamp = Shader.TileMode.CLAMP
        val t = when {
            !lightFill || dark || multiColour -> tones(onDarkShell = dark)
            gradient == BubbleSettings.GRADIENT_NONE -> intArrayOf(SILVER_RING[1])
            else -> SILVER_RING
        }
        val lit = if (dark) BubbleSettings.mix(shell, Color.WHITE, 0.1f) else Color.WHITE
        val shade = if (dark) BubbleSettings.mix(shell, Color.BLACK, 0.3f) else BubbleSettings.mix(shell, DISH_SHADE, 0.2f)

        // The raised bar, with a light rim just inside its edge and the hairline outside it.
        tabShape(cx, cy, 16f * u, BubbleSettings.PILL_HEIGHT_DP * v, attachedSide)
        drawTabShadow(canvas, u, v, if (dark) 0x66000000 else withAlpha(DISH_SHADE, 0x47))
        layer.color = Color.BLACK
        layer.shader = LinearGradient(rect.left, rect.top, rect.right, rect.bottom, lit, shade, clamp)
        canvas.drawPath(path, layer)
        layer.shader = null
        val px = max(1f, u)
        val barSave = canvas.save()
        canvas.clipPath(path)
        line.shader = null
        line.color = if (dark) 0x33FFFFFF else 0xE6FFFFFF.toInt()
        line.strokeWidth = 2f * px
        canvas.drawPath(path, line)
        canvas.restoreToCount(barSave)
        line.color = material.hairline
        line.strokeWidth = 0.5f * density * u.coerceAtMost(1.5f)
        canvas.drawPath(path, line)

        // The slot, lit the other way round.
        val gw = 6f * u
        val gh = 40f * v
        val gx = rect.centerX()
        oval.set(gx - gw / 2f, cy - gh / 2f, gx + gw / 2f, cy + gh / 2f)
        path.reset()
        path.addRoundRect(oval, gw / 2f, gw / 2f, Path.Direction.CW)
        layer.shader = LinearGradient(oval.left, oval.top, oval.right, oval.bottom, shade, lit, clamp)
        canvas.drawPath(path, layer)
        layer.shader = null
        val save = canvas.save()
        canvas.clipPath(path)
        // Its edge casts a soft shadow inside the top, and catches light inside the bottom: the slot
        // minus itself shifted, blurred.
        val shift = 1.2f * u
        fun innerEdge(dy: Float, color: Int) {
            band.reset()
            band.addRect(oval.left - gw, oval.top - gw, oval.right + gw, oval.bottom + gw, Path.Direction.CW)
            strip.set(oval)
            strip.offset(dy / 2f, dy)
            cut.reset()
            cut.addRoundRect(strip, gw / 2f, gw / 2f, Path.Direction.CW)
            band.op(cut, Path.Op.DIFFERENCE)
            fill.shader = null
            fill.color = color
            fill.maskFilter = BlurMaskFilter(1.5f * u, BlurMaskFilter.Blur.NORMAL)
            canvas.drawPath(band, fill)
            fill.maskFilter = null
        }
        innerEdge(shift, if (dark) 0x80000000.toInt() else withAlpha(DISH_SHADE, 0x59))
        innerEdge(-shift, if (dark) 0x14FFFFFF else 0xB3FFFFFF.toInt())
        canvas.restoreToCount(save)

        // The line of the colour at the bottom of the slot, glowing softly.
        val lw = 2f * u
        strip.set(gx - lw / 2f, cy - 14f * v, gx + lw / 2f, cy + 14f * v)
        fill.shader = spread(0f, strip.top, 0f, strip.bottom, t)
        fill.color = Color.BLACK
        fill.alpha = if (dark) 0x99 else 0x66
        fill.maskFilter = BlurMaskFilter(1.6f * u, BlurMaskFilter.Blur.NORMAL)
        canvas.drawRoundRect(strip, lw / 2f, lw / 2f, fill)
        fill.maskFilter = null
        fill.alpha = 0xFF
        canvas.drawRoundRect(strip, lw / 2f, lw / 2f, fill)
        fill.shader = null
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

    /** "Độ bo góc": the shell's corner radius in % of its half-width (100: a circle, 0: a square). */
    private var cornerPct = BubbleSettings.DEFAULT_CORNER
    private val shellRect = RectF()

    /** Sets "Độ bo góc" ([BubbleSettings.cornerFor]); returns whether it changed. */
    fun setCorner(pct: Int): Boolean {
        val v = pct.coerceIn(BubbleSettings.CORNER_RANGE)
        if (v == cornerPct) return false
        cornerPct = v
        return true
    }

    /**
     * The background of a round button, [r] from ([cx], [cy]) to each side, drawn with [paint]: a
     * square with corners of [cornerPct] (a circle at 100%). [inset] moves the edge in (out if negative)
     * keeping it parallel, for the rim and the hairline.
     */
    private fun drawShell(canvas: Canvas, cx: Float, cy: Float, r: Float, paint: Paint, inset: Float = 0f) {
        val k = shellBounds(cx, cy, r, inset)
        canvas.drawRoundRect(shellRect, k, k, paint)
    }

    /** Adds the [drawShell] outline to [p]. */
    private fun addShell(p: Path, cx: Float, cy: Float, r: Float) {
        val k = shellBounds(cx, cy, r, 0f)
        p.addRoundRect(shellRect, k, k, Path.Direction.CW)
    }

    /** Sets [shellRect] and returns the corner radius. */
    private fun shellBounds(cx: Float, cy: Float, r: Float, inset: Float): Float {
        val e = r - inset
        shellRect.set(cx - e, cy - e, cx + e, cy + e)
        return (r * cornerPct / 100f - inset).coerceIn(0f, e)
    }

    // ---- Star style ("Tia sáng") ------------------------------------------------------------------

    /**
     * The [BubbleSettings.STYLE_SPARK] button, [d] wide, centred on ([cx], [cy]), like an app icon: a
     * rounded square (white, top to bottom a touch greyer; dark grey on the dark theme) with a soft
     * shadow, and on it the star: four points joined by circular arcs that curve in towards the
     * centre, filled with the button's colour (Google: blue, with red, yellow and green rising from
     * the top, left and bottom tips). Trắng sữa's star also gets a faint outline.
     */
    fun drawSpark(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        val half = d / 2f
        val corner = half * cornerPct / 100f
        rect.set(cx - half, cy - half, cx + half, cy + half)
        // Shadow: the square, blurred, a little below. "Hiệu ứng kính" off: tighter and deeper.
        barShadow.color = when {
            glass -> if (dark) SPARK_SHADOW_DARK else SPARK_SHADOW
            else -> if (dark) SPARK_SOLID_SHADOW_DARK else SPARK_SOLID_SHADOW
        }
        barShadow.maskFilter = BlurMaskFilter((if (glass) 0.08f else 0.06f) * d, BlurMaskFilter.Blur.NORMAL)
        canvas.save()
        canvas.translate(0f, 0.04f * d)
        canvas.drawRoundRect(rect, corner, corner, barShadow)
        canvas.restore()
        if (glass) {
            // Glass: a soft white (or dark) top to bottom, a faint edge.
            val tile = if (dark) SPARK_TILE_DARK else SPARK_TILE
            fill.shader = LinearGradient(cx, cy - half, cx, cy + half, tile[0], tile[1], Shader.TileMode.CLAMP)
        } else {
            // Solid: one flat colour that stands off the screen, a clear edge.
            fill.shader = null
            fill.color = if (dark) SPARK_SOLID_DARK else Color.WHITE
        }
        canvas.drawRoundRect(rect, corner, corner, fill)
        fill.shader = null
        line.strokeWidth = density * (if (glass) 0.75f else 1f)
        line.color = when {
            glass -> if (dark) SPARK_TILE_EDGE_DARK else SPARK_TILE_EDGE
            else -> if (dark) SPARK_SOLID_EDGE_DARK else SPARK_SOLID_EDGE
        }
        canvas.drawRoundRect(rect, corner, corner, line)

        val h = SPARK_SIZE * d
        sparkPath(cx, cy, h)

        layer.shader = null
        val tips = sparkTips()
        if (tips == null) {
            layer.color = main
            layer.shader = when (gradient) {
                BubbleSettings.GRADIENT_SHADE -> BubbleSettings.shadeColors(main).let {
                    LinearGradient(cx - h, cy - h, cx + h, cy + h, it[0], it[1], Shader.TileMode.CLAMP)
                }
                else -> null
            }
            canvas.drawPath(path, layer)
        } else {
            val (top, left, bottom, right) = tips
            layer.color = OPAQUE
            if (gradient == BubbleSettings.GRADIENT_GOOGLE_BLOCKS || gradient == BubbleSettings.GRADIENT_QUAD_BLOCKS) {
                // Gradient off: four hard quarters, one per tip (sweep starts at 3 o'clock, clockwise).
                layer.shader = SweepGradient(
                    cx, cy,
                    intArrayOf(right, right, bottom, bottom, left, left, top, top, right, right),
                    BubbleSettings.GOOGLE_SEGMENT_STOPS,
                )
                canvas.drawPath(path, layer)
            } else if (gradient == BubbleSettings.GRADIENT_GOOGLE && sparkColours != null) {
                // Google: the logo's own colours, an image placed under the star as in the logo.
                val bitmap = sparkColours!!
                val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                sparkMatrix(cx, cy, h)
                matrix.preTranslate(SPARK_IMAGE_X, SPARK_IMAGE_Y)
                shader.setLocalMatrix(matrix)
                layer.shader = shader
                layer.isFilterBitmap = true
                canvas.drawPath(path, layer)
            } else {
                // Gradient on: the right tip's colour everywhere, the others rising from their tips.
                layer.shader = null
                layer.color = right
                canvas.drawPath(path, layer)
                canvas.save()
                canvas.clipPath(path)
                for ((color, x, y) in listOf(Triple(top, -0.2f, -0.85f), Triple(left, -0.95f, 0.05f), Triple(bottom, -0.15f, 0.9f))) {
                    layer.color = OPAQUE
                    layer.shader = RadialGradient(
                        cx + x * h, cy + y * h, SPARK_BLOB_REACH * h,
                        intArrayOf(color, withAlpha(color, 0x99), withAlpha(color, 0)), floatArrayOf(0f, 0.45f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                    canvas.drawPaint(layer)
                }
                canvas.restore()
            }
        }
        layer.shader = null
        if (lightFill) {
            stroke.maskFilter = null
            stroke.strokeWidth = 1f * density
            stroke.color = SPARK_OUTLINE
            canvas.drawPath(path, stroke)
        }
    }

    /** The star's tip colours (top, left, bottom, right), or null when it takes one colour ([main]). */
    private fun sparkTips(): IntArray? = when (gradient) {
        BubbleSettings.GRADIENT_GOOGLE, BubbleSettings.GRADIENT_GOOGLE_BLOCKS -> SPARK_GOOGLE
        BubbleSettings.GRADIENT_QUAD, BubbleSettings.GRADIENT_QUAD_BLOCKS -> intArrayOf(quad[0], quad[1], quad[2], quad[3])
        else -> null
    }

    /** The star's outline on its 192-unit square (tips 8 and 184, centre 96), parsed once. */
    private val sparkOutline: Path by lazy { PathParser.createPathFromPathData(SPARK_PATH) }

    /** Google's colours for the star, a soft blurred image, decoded once; null if it cannot be. */
    private val sparkColours: Bitmap? by lazy {
        runCatching { BitmapFactory.decodeResource(resources, R.drawable.spark_google) }.getOrNull()
    }

    /** Maps the 192-unit square of [SPARK_PATH] onto the star with tips [h] from ([cx], [cy]). */
    private fun sparkMatrix(cx: Float, cy: Float, h: Float) {
        val k = h / SPARK_TIP
        matrix.setTranslate(-SPARK_CENTRE, -SPARK_CENTRE)
        matrix.postScale(k, k)
        matrix.postTranslate(cx, cy)
    }

    /** Sets [path] to the star: tips [h] from ([cx], [cy]) up, right, down and left, rounded. */
    private fun sparkPath(cx: Float, cy: Float, h: Float) {
        sparkMatrix(cx, cy, h)
        path.set(sparkOutline)
        path.transform(matrix)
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
        // The other designs stay inside the diameter, as the orb does: the window only has the halo's
        // padding round it, and the dismiss target sizes the button by its diameter.
        when (design) {
            BubbleSettings.DESIGN_RING -> return drawRing(canvas, cx, cy, d)
            BubbleSettings.DESIGN_DISH -> return drawDish(canvas, cx, cy, d)
        }
        if (!glass) {
            drawPlainBubble(canvas, cx, cy, r)
            drawSparkle(canvas, cx, cy, d, colored = true)
            return
        }
        val clamp = Shader.TileMode.CLAMP
        path.reset()
        addShell(path, cx, cy, r)

        // The system's dark theme turns the milk shell into dark glass: the same layers, with the
        // frost dark instead of milky and the light effects toned down so they don't glare.
        fill.shader = null
        fill.color = shell
        drawShell(canvas, cx, cy, r, fill)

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
        drawShell(canvas, cx, cy, r, line, inset = px / 2f)
        line.strokeWidth = 0.5f * px
        line.color = material.hairline
        drawShell(canvas, cx, cy, r, line, inset = -0.25f * px)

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
     * when there is no window for the full one ([drawDesignHalo]). Without [glow] ("Quầng sáng" off):
     * no colour at all, only a small, faint grey shadow under the button, so it still stands off a
     * light screen without seeming to shine.
     */
    private fun drawHalo(canvas: Canvas, cx: Float, cy: Float, r: Float, pad: Float, glow: Boolean) {
        val clamp = Shader.TileMode.CLAMP
        if (!glow) {
            val down = pad * 0.25f
            val reach = r + pad * 0.55f
            val ink = if (dark) 0x000000 else NEUTRAL_SHADOW_RGB
            val a = if (dark) 0x40 else 0x26
            layer.shader = RadialGradient(
                cx, cy + down, reach,
                intArrayOf(withAlpha(ink, a), withAlpha(ink, a), withAlpha(ink, a * 2 / 5), 0),
                floatArrayOf(0f, (r * 0.92f) / reach, (r + 0.35f * (reach - r)) / reach, 1f),
                clamp,
            )
            canvas.drawCircle(cx, cy + down, reach, layer)
            layer.shader = null
            return
        }
        val drop = pad * 0.3f
        val shadowR = r + pad - drop
        layer.shader = RadialGradient(
            cx, cy + drop, shadowR,
            intArrayOf(withAlpha(shadowRgb, 0x38), withAlpha(shadowRgb, 0x38), withAlpha(shadowRgb, 0x1A), withAlpha(shadowRgb, 0x08), 0),
            floatArrayOf(0f, (r * 0.9f) / shadowR, (r + 0.4f * (shadowR - r)) / shadowR, (r + 0.75f * (shadowR - r)) / shadowR, 1f),
            clamp,
        )
        canvas.drawCircle(cx, cy + drop, shadowR, layer)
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
        drawShell(canvas, cx, cy, r, fill)
        line.color = material.hairline
        line.strokeWidth = density * 0.5f
        drawShell(canvas, cx, cy, r, line)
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
        // The design's star, drawn [width] D wide (0.4 D on the orb).
        val u = width * d / 24f
        val ox = cx - 12f * u
        val oy = cy - 12f * u
        sparklePath(cx, cy, width * d)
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

    /** Sets [path] to the design's 24-unit four-point star with concave sides, [size] px wide, centred on ([cx], [cy]). */
    private fun sparklePath(cx: Float, cy: Float, size: Float) {
        val u = size / 24f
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
        drawShell(canvas, cx, cy, r, line, inset = px / 2f)
        line.strokeWidth = 0.5f * px
        line.color = material.hairline
        drawShell(canvas, cx, cy, r, line, inset = -0.25f * px)
    }

    /**
     * "Kiểu 2 · Vòng sáng": a ring of the colour that glows softly on the shell (milk, or dark glass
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
        drawShell(canvas, cx, cy, r, fill)
        val save = canvas.save()
        path.reset()
        addShell(path, cx, cy, r)
        canvas.clipPath(path)
        // A faint wash of the colour in the middle, as if the ring lit it.
        layer.shader = RadialGradient(
            cx, cy, 0.36f * d,
            intArrayOf(withAlpha(t[0], if (dark) 0x2E else 0x24), withAlpha(t[0], 0)), null, clamp,
        )
        drawShell(canvas, cx, cy, r, layer)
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
     * "Kiểu 3 · Đĩa lõm", neumorphic: a raised disc of the shell (light at the top left, shaded towards
     * the bottom right) with a well pressed into it, its gradient the other way round and a soft shadow
     * cast inside its top left edge, a fine ring of the colour round its floor, and one sparkle of the
     * colour at the bottom of it (light to deep; Google's colours round it, the "Ngẫu nhiên" ones
     * across it). Trắng sữa's sparkle is silver on the milk, pearl on the dark glass.
     */
    private fun drawDish(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        val r = d / 2f
        val clamp = Shader.TileMode.CLAMP
        val t = when {
            !lightFill || dark || multiColour -> tones(onDarkShell = dark)
            gradient == BubbleSettings.GRADIENT_NONE -> intArrayOf(SILVER_RING[1])
            else -> SILVER_RING
        }
        // The shell lit (top left) and shaded (bottom right): neumorphism's two sides of one surface.
        val lit = if (dark) BubbleSettings.mix(shell, Color.WHITE, 0.1f) else Color.WHITE
        val shade = if (dark) BubbleSettings.mix(shell, Color.BLACK, 0.3f) else BubbleSettings.mix(shell, DISH_SHADE, 0.2f)

        // The raised disc.
        layer.color = Color.BLACK
        layer.shader = LinearGradient(cx - 0.5f * r, cy - 0.5f * r, cx + 0.6f * r, cy + 0.6f * r, lit, shade, clamp)
        drawShell(canvas, cx, cy, r, layer)
        drawGlassEdge(canvas, cx, cy, r, d, if (dark) 0x33FFFFFF else 0xE6FFFFFF.toInt())

        // The well, lit the other way round: shaded at the top left, lit at the bottom right.
        val ri = 0.78f * r
        layer.shader = LinearGradient(cx - 0.7f * ri, cy - 0.7f * ri, cx + 0.7f * ri, cy + 0.7f * ri, shade, lit, clamp)
        canvas.drawCircle(cx, cy, ri, layer)
        path.reset()
        path.addCircle(cx, cy, ri, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(path)
        // Its edge casts a soft shadow inside the top left, and catches light inside the bottom right:
        // the well minus itself shifted, blurred.
        val shift = 0.04f * d
        fun innerEdge(dx: Float, color: Int) {
            band.reset()
            band.addCircle(cx, cy, ri + shift * 3f, Path.Direction.CW)
            cut.reset()
            cut.addCircle(cx + dx, cy + dx, ri, Path.Direction.CW)
            band.op(cut, Path.Op.DIFFERENCE)
            fill.shader = null
            fill.color = color
            fill.maskFilter = BlurMaskFilter(0.05f * d, BlurMaskFilter.Blur.NORMAL)
            canvas.drawPath(band, fill)
            fill.maskFilter = null
        }
        innerEdge(shift, if (dark) 0x66000000 else withAlpha(DISH_SHADE, 0x47))
        innerEdge(-shift, if (dark) 0x14FFFFFF else 0xB3FFFFFF.toInt())
        layer.shader = null
        canvas.restoreToCount(save)

        // The fine ring of the colour round the floor of the well.
        line.shader = if (t === GOOGLE_TONES) sweep(cx + SWEEP_NUDGE, cy + SWEEP_NUDGE, t) else spread(cx - ri, cy - ri, cx + ri, cy + ri, t)
        line.color = Color.BLACK
        line.alpha = if (dark) 0x8C else 0x73
        line.strokeWidth = max(1f, 0.022f * d)
        canvas.drawCircle(cx, cy, 0.82f * ri, line)
        line.shader = null
        line.alpha = 0xFF

        // The sparkle at the bottom of the well, with a faint glow of its own colours.
        val size = 0.3f * d
        fill.shader = if (t === GOOGLE_TONES) {
            sweep(cx + SWEEP_NUDGE, cy + SWEEP_NUDGE, t)
        } else {
            spread(cx - 0.4f * size, cy - 0.4f * size, cx + 0.4f * size, cy + 0.4f * size, t)
        }
        fill.color = Color.BLACK
        sparklePath(cx, cy, size)
        fill.alpha = if (dark) 0x80 else 0x4D
        fill.maskFilter = BlurMaskFilter(0.035f * d, BlurMaskFilter.Blur.NORMAL)
        canvas.drawPath(path, fill)
        fill.maskFilter = null
        fill.alpha = 0xFF
        canvas.drawPath(path, fill)
        fill.shader = null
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
        /** The plain shadow with "Quầng sáng" off, on light screens: a cool ink, no colour of the button. */
        private const val NEUTRAL_SHADOW_RGB = 0x1A1C28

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
        /** "Đĩa lõm"'s shading on the light theme: a cool lavender grey, never a flat black. */
        private const val DISH_SHADE = 0xFF8A90A8.toInt()
        /** The star's sides: arcs of this many tip distances in radius (larger: straighter, fuller star). */
        /**
         * The star's outline (the Gemini logo's), on a 192-unit square: centre at 96, tips 88 from it.
         * Its Google colours are [R.drawable.spark_google], placed at ([SPARK_IMAGE_X], [SPARK_IMAGE_Y]).
         */
        private const val SPARK_PATH = "M164.93 86.68c-13.56-5.84-25.42-13.84-35.6-24.01-10.17-10.17-18.18-22.04-24.01-35.6-2.23-5.19-4.04-10.54-5.42-16.02C99.45 9.26 97.85 8 96 8s-3.45 1.26-3.9 3.05c-1.38 5.48-3.18 10.81-5.42 16.02-5.84 13.56-13.84 25.43-24.01 35.6-10.17 10.16-22.04 18.17-35.6 24.01-5.19 2.23-10.54 4.04-16.02 5.42C9.26 92.55 8 94.15 8 96s1.26 3.45 3.05 3.9c5.48 1.38 10.81 3.18 16.02 5.42 13.56 5.84 25.42 13.84 35.6 24.01 10.17 10.17 18.18 22.04 24.01 35.6 2.24 5.2 4.04 10.54 5.42 16.02A4.03 4.03 0 0 0 96 184c1.85 0 3.45-1.26 3.9-3.05 1.38-5.48 3.18-10.81 5.42-16.02 5.84-13.56 13.84-25.42 24.01-35.6 10.17-10.17 22.04-18.18 35.6-24.01 5.2-2.24 10.54-4.04 16.02-5.42A4.03 4.03 0 0 0 184 96c0-1.85-1.26-3.45-3.05-3.9-5.48-1.38-10.81-3.18-16.02-5.42z"
        private const val SPARK_CENTRE = 96f
        private const val SPARK_TIP = 88f
        private const val SPARK_IMAGE_X = -187.2f
        private const val SPARK_IMAGE_Y = -95.81f
        /** The star's tips from its centre, in button widths (the square's corners: "Độ bo góc"). */
        private const val SPARK_SIZE = 0.38f
        /** The square behind the star, top to bottom, and its hairline edge: light and dark theme. */
        private val SPARK_TILE = intArrayOf(0xFFFFFFFF.toInt(), 0xFFEFEFF2.toInt())
        private val SPARK_TILE_DARK = intArrayOf(0xFF34363D.toInt(), 0xFF26282E.toInt())
        private const val SPARK_TILE_EDGE = 0x1A1A1C28
        private const val SPARK_TILE_EDGE_DARK = 0x33FFFFFF
        /** How far the tip colours reach, in tip distances (they rise from a little left of the top and bottom tips, and the left tip, like the logo). */
        private const val SPARK_BLOB_REACH = 0.9f
        /** The star in Google's colours: top red, left yellow, bottom green, the rest (and right) blue. */
        private val SPARK_GOOGLE = intArrayOf(0xFFFF4641.toInt(), 0xFFFFD314.toInt(), 0xFF00B95C.toInt(), 0xFF3186FF.toInt())
        private const val SPARK_SHADOW = 0x33182040
        /** The star's square with "Hiệu ứng kính" off: solid, with a clearer edge and a deeper shadow. */
        private const val SPARK_SOLID_DARK = 0xFF2E3038.toInt()
        private const val SPARK_SOLID_EDGE = 0x2E1A1C28
        private const val SPARK_SOLID_EDGE_DARK = 0x4DFFFFFF
        private const val SPARK_SOLID_SHADOW = 0x59182040
        private const val SPARK_SOLID_SHADOW_DARK = 0x99000000.toInt()
        private const val SPARK_SHADOW_DARK = 0x66000000
        private const val SPARK_OUTLINE = 0x40707894
        private val SILVER_RING = intArrayOf(0xFFC3C9E6.toInt(), 0xFF9AA3CF.toInt(), 0xFF7C86BD.toInt())
    }
}

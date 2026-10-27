// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import com.ctsfast.R

/**
 * Draws the floating button on a plain [Canvas], so the overlay ([BubbleView]) and the Settings
 * preview share one drawing and always look the same:
 * - [drawTab]: the edge style, "edge lighting": a thin glowing line against the screen edge, fading
 *   out at both ends, with a soft glow of its colour;
 * - [drawBubble]: the round style, a "liquid glass" fluid bubble: a see-through glass disc with soft
 *   blobs of colour blending in its middle, light gathering at the rim, gloss highlights, a soft
 *   shadow and halo, and the sparkle glyph.
 *
 * Only allocates when drawing (rare: the button is a static overlay), never per frame.
 */
class BubblePainter(context: Context) {
    private val density = context.resources.displayMetrics.density

    /** Main colour: the tab fill and the bubble's glyph contrast / halo tint. */
    private var main = BubbleSettings.DEFAULT_COLOR
    /** GRADIENT_* kind for the tab fill. */
    private var gradient = BubbleSettings.GRADIENT_NONE
    /** Colours of the bubble's glow, around the centre ([BubbleSettings.fluidPalette]). */
    private var palette = intArrayOf(main)

    private val glyph: Drawable = context.getDrawable(R.drawable.ic_bubble_glyph)!!.mutate()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        maskFilter = BlurMaskFilter(TAB_GLOW_DP * density, BlurMaskFilter.Blur.NORMAL)
    }
    /** Thin outline, only for light colours that would vanish on a light screen. */
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val layer = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()
    private var lightFill = false
    /** Bubble: "liquid glass" ([drawBubble]); false draws a plain filled circle instead. */
    private var glass = true

    /**
     * [gradient] (a GRADIENT_* kind) fills the tab, and the bubble when [glass] is off; [palette] is
     * the glass bubble's colour glow.
     */
    fun setColors(mainColor: Int, gradient: Int, palette: IntArray, glass: Boolean) {
        main = mainColor
        this.gradient = gradient
        this.palette = palette
        this.glass = glass
        val contrast = BubbleSettings.glyphColorFor(mainColor)
        lightFill = contrast != Color.WHITE
        glyph.setTint(contrast)
        // Slightly see-through, so the colours behind show faintly through the star.
        glyph.alpha = GLYPH_ALPHA
        outline.color = (contrast and 0x00FFFFFF) or (0x80 shl 24)
        glow.alpha = TAB_GLOW_ALPHA
    }

    /**
     * Edge style, "edge lighting": a thin glowing line [width] x [height] px, vertically centred on
     * [cy], fading out at both ends, with a soft glow of its colour spreading into the screen.
     * [attachedSide] is the screen edge it lies against (at [cx]); null draws it free-floating
     * (while it is dragged), centred on [cx].
     */
    fun drawTab(canvas: Canvas, cx: Float, cy: Float, width: Float, height: Float, attachedSide: Int?) {
        val top = cy - height / 2f
        when (attachedSide) {
            BubbleSettings.SIDE_RIGHT -> rect.set(cx - width, top, cx, top + height)
            BubbleSettings.SIDE_LEFT -> rect.set(cx, top, cx + width, top + height)
            else -> rect.set(cx - width / 2f, top, cx + width / 2f, top + height)
        }
        val r = width / 2f
        val fade = lineFade(rect)
        // Glow: the same colours, blurred and wider, under the line. Light colours (e.g. white) would
        // glow invisibly on a light screen, so they get a soft dark shadow instead.
        val glowColors = if (lightFill) solid(LIGHT_LINE_SHADOW, rect) else lineColors(rect)
        glow.shader = ComposeShader(glowColors, fade, PorterDuff.Mode.DST_IN)
        val spread = width * GLOW_SPREAD
        canvas.drawRoundRect(rect.left - spread, rect.top, rect.right + spread, rect.bottom, r + spread, r + spread, glow)
        fill.shader = ComposeShader(lineColors(rect), lineFade(rect), PorterDuff.Mode.DST_IN)
        canvas.drawRoundRect(rect, r, r, fill)
        fill.shader = null
    }

    /** The line's colours along its length: flat, a light-to-dark shade, or Google's four colours. */
    private fun lineColors(r: RectF): Shader {
        val clamp = Shader.TileMode.CLAMP
        return when (gradient) {
            BubbleSettings.GRADIENT_GOOGLE -> LinearGradient(0f, r.top, 0f, r.bottom, BubbleSettings.GOOGLE_LINEAR, null, clamp)
            BubbleSettings.GRADIENT_GOOGLE_BLOCKS -> LinearGradient(
                0f, r.top, 0f, r.bottom, BubbleSettings.GOOGLE_BAND_COLORS, BubbleSettings.GOOGLE_BAND_STOPS, clamp,
            )
            BubbleSettings.GRADIENT_SHADE -> LinearGradient(0f, r.top, 0f, r.bottom, BubbleSettings.shadeColors(main), null, clamp)
            else -> solid(main, r)
        }
    }

    private fun solid(color: Int, r: RectF): Shader =
        LinearGradient(0f, r.top, 0f, r.bottom, color, color, Shader.TileMode.CLAMP)

    /** Alpha mask that fades the line in and out at both ends, like edge lighting. */
    private fun lineFade(r: RectF): Shader = LinearGradient(
        0f, r.top, 0f, r.bottom,
        intArrayOf(0x00000000, 0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000),
        floatArrayOf(0f, LINE_FADE, 1f - LINE_FADE, 1f), Shader.TileMode.CLAMP,
    )

    /**
     * Round "liquid glass" fluid bubble of diameter [d] centred on ([cx], [cy]). Needs about
     * [BubbleSettings.CIRCLE_PADDING_DP] of room around it for the halo and shadow.
     *
     * Android cannot blur what lies behind an overlay window (and doing it live would cost battery
     * whenever the screen changes), so the glass is drawn: a see-through body, colour blobs inside,
     * light gathering at the thick rim, a gloss at the top-left and a reflection at the bottom-right.
     */
    fun drawBubble(canvas: Canvas, cx: Float, cy: Float, d: Float) {
        val r = d / 2f
        val clamp = Shader.TileMode.CLAMP

        // Halo and shadow, outside the glass only (the body is see-through, they must not tint it).
        // Sized to fade out inside the window's padding so they never end in a hard edge.
        // Kept small and light: a soft hint of depth rather than a heavy drop shadow.
        val pad = BubbleSettings.CIRCLE_PADDING_DP * density * (d / (BubbleSettings.CIRCLE_DIAMETER_DP * density))
        val drop = pad * SHADOW_DROP
        val outerR = r + pad * SHADOW_SPREAD
        val inner = (r * 0.92f) / outerR
        val edge = r / outerR
        layer.shader = RadialGradient(
            cx, cy + drop, outerR,
            intArrayOf(0, 0, SHADOW_COLOR, 0), floatArrayOf(0f, inner, edge, 1f), clamp,
        )
        canvas.drawCircle(cx, cy + drop, outerR, layer)
        layer.shader = RadialGradient(
            cx, cy, outerR,
            intArrayOf(0, 0, withAlpha(main, HALO_ALPHA), 0), floatArrayOf(0f, inner, edge, 1f), clamp,
        )
        canvas.drawCircle(cx, cy, outerR, layer)

        rect.set(cx - r, cy - r, cx + r, cy + r)
        if (!glass) {
            drawPlainBubble(canvas, cx, cy, r)
            return
        }
        path.reset()
        path.addCircle(cx, cy, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(path)

        // Glass body: a light, see-through tint, a little clearer towards the bottom.
        layer.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, GLASS_TOP, GLASS_BOTTOM, clamp)
        canvas.drawRect(rect, layer)

        // Colour glow, even all round: the palette blends around the centre (a sweep, first colour at
        // 3 o'clock, then clockwise), masked by a radial fade that is strongest a little out from
        // the centre and melts away before the rim, so it radiates evenly in every direction.
        val glowR = r * GLOW_RADIUS
        // Centre nudged off the pixel grid: with it exactly on a row of pixel centres, that row gets a
        // bad angle and shows a 1 px line from the centre to the right.
        val sweep = SweepGradient(
            cx + SWEEP_NUDGE, cy + SWEEP_NUDGE, IntArray(palette.size + 1) { palette[it % palette.size] }, null,
        )
        val fade = RadialGradient(
            cx, cy, glowR,
            intArrayOf(0xB3000000.toInt(), 0xE6000000.toInt(), 0x80000000.toInt(), 0x00000000),
            floatArrayOf(0f, 0.42f, 0.75f, 1f), clamp,
        )
        layer.shader = ComposeShader(sweep, fade, PorterDuff.Mode.DST_IN)
        canvas.drawCircle(cx, cy, glowR, layer)
        // Soften the very centre, where all the colours of the sweep meet.
        layer.shader = RadialGradient(
            cx, cy, r * 0.32f, intArrayOf(0x66FFFFFF, 0x00FFFFFF), null, clamp,
        )
        canvas.drawCircle(cx, cy, r * 0.32f, layer)

        // Thick-glass edge: light gathers towards the rim, as it bends through the curved surface.
        layer.shader = RadialGradient(
            cx, cy, r,
            intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0x1FFFFFFF, 0x73FFFFFF),
            floatArrayOf(0f, 0.62f, 0.86f, 1f), clamp,
        )
        canvas.drawRect(rect, layer)

        // Gloss at the top-left and a softer reflection at the bottom-right.
        layer.shader = RadialGradient(
            cx - r * 0.38f, cy - r * 0.48f, r * 0.62f,
            intArrayOf(0x99FFFFFF.toInt(), 0x33FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), clamp,
        )
        canvas.drawRect(rect, layer)
        layer.shader = RadialGradient(
            cx + r * 0.5f, cy + r * 0.58f, r * 0.45f,
            intArrayOf(0x4DFFFFFF, 0x00FFFFFF), null, clamp,
        )
        canvas.drawRect(rect, layer)
        layer.shader = null
        canvas.restoreToCount(save)

        // Rim: bright where the light hits (top-left), fading round the sides, a glint bottom-right.
        rim.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(0xF2FFFFFF.toInt(), 0x1AFFFFFF, 0x1AFFFFFF, 0x99FFFFFF.toInt()),
            floatArrayOf(0f, 0.42f, 0.62f, 1f), clamp,
        )
        canvas.drawPath(path, rim)
        rim.shader = null

        // The glyph's 24x24 viewport was designed against a 24-unit circle, so giving it the
        // bubble's bounds keeps its proportions.
        glyph.setBounds((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
        glyph.draw(canvas)
    }

    /**
     * Glass off: a plain circle in the colour (or its gradient: a light-to-dark shade, Google's sweep
     * or four segments), with the glyph. [rect] holds the circle's bounds.
     */
    private fun drawPlainBubble(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val clamp = Shader.TileMode.CLAMP
        val sx = cx + SWEEP_NUDGE
        val sy = cy + SWEEP_NUDGE
        fill.shader = when (gradient) {
            BubbleSettings.GRADIENT_GOOGLE -> SweepGradient(sx, sy, BubbleSettings.GOOGLE_SWEEP, null)
            BubbleSettings.GRADIENT_GOOGLE_BLOCKS ->
                SweepGradient(sx, sy, BubbleSettings.GOOGLE_SEGMENT_COLORS, BubbleSettings.GOOGLE_SEGMENT_STOPS)
            BubbleSettings.GRADIENT_SHADE ->
                LinearGradient(rect.left, rect.top, rect.right, rect.bottom, BubbleSettings.shadeColors(main), null, clamp)
            else -> null
        }
        fill.color = main
        canvas.drawCircle(cx, cy, r, fill)
        fill.shader = null
        if (lightFill) canvas.drawCircle(cx, cy, r, outline)
        glyph.setBounds((cx - r).toInt(), (cy - r).toInt(), (cx + r).toInt(), (cy + r).toInt())
        glyph.draw(canvas)
    }

    private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

    private companion object {
        /** Edge light: blur radius and strength of the glow around the line. */
        const val TAB_GLOW_DP = 6f
        const val TAB_GLOW_ALPHA = 0xCC
        /** How far the glow reaches sideways, as a multiple of the line's width (before the blur). */
        const val GLOW_SPREAD = 0.9f
        /** Share of the line's length over which each end fades in. */
        const val LINE_FADE = 0.22f
        /** Glow for light colours, which would not show on a light screen: a soft dark shadow. */
        const val LIGHT_LINE_SHADOW = 0x99000000.toInt()
        const val GLYPH_ALPHA = 0xEB

        /** See-through glass body (what is behind shows through), whiter at the top. */
        const val GLASS_TOP = 0x40FFFFFF
        const val GLASS_BOTTOM = 0x14F2F5FF
        const val SHADOW_COLOR = 0x1A000000
        /** Tint of the halo round the bubble, in its colour. */
        const val HALO_ALPHA = 0x26
        /** Shadow reach and downward offset, as shares of the window padding. */
        const val SHADOW_SPREAD = 0.6f
        const val SHADOW_DROP = 0.12f

        /** Radius of the colour glow, as a share of the bubble radius (leaves a clear glass rim). */
        const val GLOW_RADIUS = 0.86f
        const val SWEEP_NUDGE = 0.37f
    }
}

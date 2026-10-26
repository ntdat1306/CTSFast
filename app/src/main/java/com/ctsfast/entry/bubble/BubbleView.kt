// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.view.View
import com.ctsfast.R

/**
 * Draws the floating button in one of two styles:
 * - [BubbleSettings.STYLE_EDGE]: a slim rounded pill hugging the screen edge (the window around it
 *   is wider than the pill so it is easy to hit without covering much of the screen);
 * - [BubbleSettings.STYLE_CIRCLE]: a Messenger-style round bubble with a shadow and a magnifying glass.
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context) : View(context) {
    var style: Int = BubbleSettings.STYLE_EDGE
        set(value) {
            field = value
            invalidate()
        }
    var side: Int = BubbleSettings.SIDE_RIGHT
        set(value) {
            field = value
            invalidate()
        }

    /** Edge style: draw the pill in the middle of the window instead of against the screen edge
     *  (while dragged: under the finger and on the dismiss target, away from any edge). */
    var centered = false
        set(value) {
            field = value
            invalidate()
        }

    /** Pill size (edge style) or circle diameter (circle style) in px; set by the service. */
    var pillWidth = 0f
    var pillHeight = 0f
    var diameter = 0f
    /** Height of what is drawn (circle or pill), in px. */
    val contentHeight: Float get() = if (style == BubbleSettings.STYLE_CIRCLE) diameter else pillHeight
    /** Circle style: corner radius in px; diameter / 2 draws a circle, 0 a square. */
    var cornerRadius = Float.MAX_VALUE
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val edgeMargin = 2f * density

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    /** The magnifying-glass glyph, tinted per fill colour. */
    private val glyph: Drawable = context.getDrawable(R.drawable.ic_bubble_glyph)!!.mutate()
    private val rect = RectF()
    /** A [BubbleSettings] GRADIENT_* kind. The shader depends on the shape's bounds, so it is cached per bounds. */
    private var gradient = BubbleSettings.GRADIENT_NONE
    private var shader: Shader? = null
    private val shaderBounds = RectF()

    init {
        setColor(BubbleSettings.DEFAULT_COLOR)
    }

    /**
     * Fill colour; the glyph / outline switch to dark on light fills so they stay visible. [gradient]
     * (a GRADIENT_* kind) draws a shade of [fillColor] or the Google colours (blended or as blocks)
     * instead of a flat fill.
     */
    fun setColor(fillColor: Int, gradient: Int = BubbleSettings.GRADIENT_NONE) {
        val contrast = BubbleSettings.glyphColorFor(fillColor)
        fill.color = fillColor
        this.gradient = gradient
        shader = null
        glyph.setTint(contrast)
        pillStroke.color = (contrast and 0x00FFFFFF) or (0xCC shl 24)
        invalidate()
    }

    /** Sets (or clears) the gradient on [fill] for the shape about to be drawn in [rect]. */
    private fun applyGradient(circle: Boolean) {
        if (gradient == BubbleSettings.GRADIENT_NONE) {
            fill.shader = null
            return
        }
        if (shader == null || shaderBounds != rect) {
            shaderBounds.set(rect)
            val clamp = Shader.TileMode.CLAMP
            shader = when {
                gradient == BubbleSettings.GRADIENT_GOOGLE && circle ->
                    SweepGradient(rect.centerX(), rect.centerY(), BubbleSettings.GOOGLE_SWEEP, null)
                gradient == BubbleSettings.GRADIENT_GOOGLE ->
                    LinearGradient(0f, rect.top, 0f, rect.bottom, BubbleSettings.GOOGLE_LINEAR, null, clamp)
                gradient == BubbleSettings.GRADIENT_GOOGLE_BLOCKS && circle -> SweepGradient(
                    rect.centerX(), rect.centerY(), BubbleSettings.GOOGLE_SEGMENT_COLORS, BubbleSettings.GOOGLE_SEGMENT_STOPS,
                )
                gradient == BubbleSettings.GRADIENT_GOOGLE_BLOCKS -> LinearGradient(
                    0f, rect.top, 0f, rect.bottom, BubbleSettings.GOOGLE_BAND_COLORS, BubbleSettings.GOOGLE_BAND_STOPS, clamp,
                )
                // Shade: light top-left to dark bottom-right on the bubble, top to bottom on the pill.
                circle ->
                    LinearGradient(rect.left, rect.top, rect.right, rect.bottom, BubbleSettings.shadeColors(fill.color), null, clamp)
                else ->
                    LinearGradient(0f, rect.top, 0f, rect.bottom, BubbleSettings.shadeColors(fill.color), null, clamp)
            }
        }
        fill.shader = shader
    }

    /** When true the view draws nothing, producing a fully transparent frame (used to hide from CTS capture). */
    var contentHidden = false
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        if (contentHidden) return
        if (style == BubbleSettings.STYLE_CIRCLE) drawCircleStyle(canvas) else drawEdgeStyle(canvas)
    }

    private fun drawEdgeStyle(canvas: Canvas) {
        val top = (height - pillHeight) / 2f
        val left = when {
            centered -> (width - pillWidth) / 2f
            side == BubbleSettings.SIDE_LEFT -> edgeMargin
            else -> width - edgeMargin - pillWidth
        }
        rect.set(left, top, left + pillWidth, top + pillHeight)
        val r = pillWidth / 2f
        applyGradient(circle = false)
        canvas.drawRoundRect(rect, r, r, fill)
        canvas.drawRoundRect(rect, r, r, pillStroke)
    }

    private fun drawCircleStyle(canvas: Canvas) {
        val d = diameter
        val cx = width / 2f
        val cy = height / 2f
        fill.setShadowLayer(d * 0.08f, 0f, d * 0.04f, 0x55000000)
        val r = cornerRadius.coerceIn(0f, d / 2f)
        rect.set(cx - d / 2f, cy - d / 2f, cx + d / 2f, cy + d / 2f)
        applyGradient(circle = true)
        canvas.drawRoundRect(rect, r, r, fill)
        fill.clearShadowLayer()

        // The glyph's 24x24 viewport was designed against a 24-unit circle, so giving it the circle's
        // bounds keeps the original proportions.
        val half = (d / 2f).toInt()
        glyph.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
        glyph.draw(canvas)
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View

/**
 * The floating button's view, in one of two styles (drawn by [BubblePainter]):
 * - [BubbleSettings.STYLE_EDGE]: a tab flush with the screen edge (the window around it is wider
 *   than the tab so it is easy to hit without covering much of the screen);
 * - [BubbleSettings.STYLE_CIRCLE]: a frosted "gradient fluid" bubble with a four-point sparkle star.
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

    /** Edge style: draw the tab free-floating in the middle of the window instead of flush with the
     *  screen edge (while dragged: under the finger and on the dismiss target, away from any edge). */
    var centered = false
        set(value) {
            field = value
            invalidate()
        }

    /** Tab size (edge style) or bubble diameter (circle style) in px; set by the service. */
    var pillWidth = 0f
    var pillHeight = 0f
    var diameter = 0f
    /** Height of what is drawn (bubble or tab), in px. */
    val contentHeight: Float get() = if (style == BubbleSettings.STYLE_CIRCLE) diameter else pillHeight
    /** Circle style: corner radius in px; diameter / 2 draws a circle, 0 a square. */
    var cornerRadius = Float.MAX_VALUE
        set(value) {
            field = value
            invalidate()
        }

    private val painter = BubblePainter(context)

    /**
     * [fillColor] is the tab fill and the glyph/grip contrast; [gradient] (a GRADIENT_* kind) the
     * tab's gradient; [palette] the bubble's colour blobs ([BubbleSettings.fluidPalette]).
     */
    fun setColor(fillColor: Int, gradient: Int, palette: IntArray) {
        painter.setColors(fillColor, gradient, palette)
        invalidate()
    }

    /** When true the view draws nothing, producing a fully transparent frame (used to hide from CTS capture). */
    var contentHidden = false
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        if (contentHidden) return
        if (style == BubbleSettings.STYLE_CIRCLE) {
            painter.drawBubble(canvas, width / 2f, height / 2f, diameter, cornerRadius)
            return
        }
        val cy = height / 2f
        when {
            centered -> painter.drawTab(canvas, width / 2f, cy, pillWidth, pillHeight, attachedSide = null)
            side == BubbleSettings.SIDE_LEFT ->
                painter.drawTab(canvas, 0f, cy, pillWidth, pillHeight, BubbleSettings.SIDE_LEFT)
            else -> painter.drawTab(canvas, width.toFloat(), cy, pillWidth, pillHeight, BubbleSettings.SIDE_RIGHT)
        }
    }
}

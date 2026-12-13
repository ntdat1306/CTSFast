// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.View

/**
 * The floating button's view, in one of two styles (drawn by [BubblePainter]):
 * - [BubbleSettings.STYLE_EDGE]: a frosted bar against the screen edge (the window around it is
 *   wider than the bar so it is easy to hit without covering much of the screen);
 * - [BubbleSettings.STYLE_CIRCLE]: the orb, a milky bubble with colour in its core and a sparkle;
 * - [BubbleSettings.STYLE_SPARK]: a four-point star, laid out like the orb.
 *
 * Every setter redraws only on a real change: the service re-applies all of them whenever any
 * setting changes or a drag ends, and a redraw (the blurred core, many gradient layers, the bar's
 * blur filters) is the costliest thing the button ever does. It is never the window's root view:
 * moving a window re-lays out its root, which Android treats as an invalidation (see
 * [FloatingButtonService.addButton]).
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context) : View(context) {
    var style: Int = BubbleSettings.DEFAULT_STYLE
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Screen edge the bar lies against. Only the bar's drawing depends on it: the orb is symmetric. */
    var side: Int = BubbleSettings.SIDE_RIGHT
        set(value) {
            if (field == value) return
            field = value
            if (!BubbleSettings.isRound(style)) invalidate()
        }

    /** Edge style: draw the line free-floating in the middle of the window instead of against the
     *  screen edge (while dragged: under the finger and on the dismiss target, away from any edge). */
    var centered = false
        set(value) {
            if (field == value) return
            field = value
            if (!BubbleSettings.isRound(style)) invalidate()
        }

    /** Tab size (edge style) or bubble diameter (circle style) in px; set by the service. */
    var pillWidth = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var pillHeight = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    var diameter = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    /** Height of what is drawn (bubble or tab), in px. */
    val contentHeight: Float get() = if (BubbleSettings.isRound(style)) diameter else pillHeight
    private val painter = BubblePainter(context)

    /**
     * [fillColor] is the bar's colour and the glyph contrast; [gradient] (a GRADIENT_* kind) the
     * bar's gradient; [core] the orb's colour blobs ([BubbleSettings.orbCore]); [quad] the "Ngẫu nhiên" palette.
     */
    fun setColor(fillColor: Int, gradient: Int, core: Array<Blob>, glass: Boolean, quad: IntArray) {
        if (painter.setColors(fillColor, gradient, core, glass, quad)) invalidate()
    }

    /**
     * Round style: draw the small halo that fits in this window. Off while a [HaloWindow] draws the
     * design's full one underneath.
     */
    var fittedHalo = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Round styles: "Độ bo góc" ([BubbleSettings.cornerFor]), the background's corner radius in %. */
    var cornerPct = BubbleSettings.DEFAULT_CORNER
        set(value) {
            if (field == value) return
            field = value
            if (painter.setCorner(value)) invalidate()
        }

    /** Round style: which design draws the bubble ([BubbleSettings.DESIGNS], "Mẫu bong bóng"). */
    var design = BubbleSettings.DEFAULT_DESIGN
        set(value) {
            if (field == value) return
            field = value
            if (style == BubbleSettings.STYLE_CIRCLE) invalidate()
        }

    /** Edge style: which design draws the bar ([BubbleSettings.TAB_DESIGNS], "Mẫu thanh mép"). */
    var tabDesign = BubbleSettings.DEFAULT_TAB_DESIGN
        set(value) {
            if (field == value) return
            field = value
            if (!BubbleSettings.isRound(style)) invalidate()
        }

    /** Round style: the halo in the button's colour ("Quầng sáng"); off, only a faint grey shadow. */
    var glow = true
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** When true the view draws nothing, producing a fully transparent frame (used to hide from CTS capture). */
    var contentHidden = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        if (contentHidden) return
        if (style == BubbleSettings.STYLE_SPARK) {
            painter.drawSpark(canvas, width / 2f, height / 2f, diameter)
            return
        }
        if (style == BubbleSettings.STYLE_CIRCLE) {
            painter.drawBubble(canvas, width / 2f, height / 2f, diameter, fittedHalo, glow, design)
            return
        }
        val cy = height / 2f
        when {
            centered -> painter.drawTab(canvas, width / 2f, cy, pillWidth, pillHeight, attachedSide = null, tabDesign)
            side == BubbleSettings.SIDE_LEFT ->
                painter.drawTab(canvas, 0f, cy, pillWidth, pillHeight, BubbleSettings.SIDE_LEFT, tabDesign)
            else -> painter.drawTab(canvas, width.toFloat(), cy, pillWidth, pillHeight, BubbleSettings.SIDE_RIGHT, tabDesign)
        }
    }
}

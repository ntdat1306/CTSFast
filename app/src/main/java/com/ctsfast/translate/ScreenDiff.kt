// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import kotlin.math.abs
import kotlin.math.max

/**
 * Whether the screen changed between two screenshots: the screen is cut into square cells, a few
 * pixels and the average brightness of each compared. A translation drawn over a page that has since scrolled or reflowed
 * would sit over the wrong text; this tells.
 *
 * No Android types (pixels come through a function), so it is unit tested.
 */
object ScreenDiff {
    /** A screen area to leave out (pixels, right and bottom exclusive). */
    data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
    }

    /** The cells compared: which could be ([eligible]) and which differ ([changed]). */
    class Diff(val changed: BooleanArray, val eligible: BooleanArray) {
        /**
         * The share of the compared cells that differ, leaving out [ignore] (cells known to move
         * on their own); 0 when too few cells could be compared to tell.
         */
        fun fraction(ignore: BooleanArray? = null): Float {
            var seen = 0
            var moved = 0
            for (i in changed.indices) {
                if (!eligible[i] || ignore?.get(i) == true) continue
                seen++
                if (changed[i]) moved++
            }
            return if (seen < MIN_CELLS) 0f else moved.toFloat() / seen
        }
    }

    /**
     * Compares [a] and [b] (ARGB pixels of the same [width] x [height] screen) cell by cell, [cell]
     * pixels square, leaving out the top [skipTop] and bottom [skipBottom] pixels (the status and
     * navigation bars: a clock, notifications) and the [exclude]d areas.
     */
    inline fun compare(
        width: Int,
        height: Int,
        a: (Int, Int) -> Int,
        b: (Int, Int) -> Int,
        cell: Int,
        skipTop: Int = 0,
        skipBottom: Int = 0,
        exclude: List<Area> = emptyList(),
    ): Diff {
        val size = max(1, cell)
        val cols = max(1, width / size)
        val rows = max(1, height / size)
        val changed = BooleanArray(cols * rows)
        val eligible = BooleanArray(cols * rows)
        for (row in 0 until rows) {
            for (col in 0 until cols) {
                val i = row * cols + col
                val left = col * size
                val top = row * size
                val cx = left + size / 2
                val cy = top + size / 2
                if (top < skipTop || top + size > height - skipBottom) continue
                if (exclude.any { it.contains(cx, cy) }) continue
                eligible[i] = true
                // The centre and four points round it (one differing pixel is enough), and the
                // cell's average over a 4 x 4 grid: thin strokes of text that moved are often
                // missed by single points, never by the amount of ink in the cell.
                val q = size / 4
                changed[i] = differs(a(cx, cy), b(cx, cy)) ||
                    differs(a(cx - q, cy - q), b(cx - q, cy - q)) ||
                    differs(a(cx + q, cy - q), b(cx + q, cy - q)) ||
                    differs(a(cx - q, cy + q), b(cx - q, cy + q)) ||
                    differs(a(cx + q, cy + q), b(cx + q, cy + q)) ||
                    inkDiffers(a, b, left, top, size)
            }
        }
        return Diff(changed, eligible)
    }

    @PublishedApi
    internal inline fun inkDiffers(a: (Int, Int) -> Int, b: (Int, Int) -> Int, left: Int, top: Int, size: Int): Boolean {
        var sa = 0
        var sb = 0
        val step = size / 4
        for (gy in 0 until 4) {
            for (gx in 0 until 4) {
                val x = left + step / 2 + gx * step
                val y = top + step / 2 + gy * step
                sa += brightness(a(x, y))
                sb += brightness(b(x, y))
            }
        }
        return abs(sa - sb) / 16 > INK_TOLERANCE
    }

    @PublishedApi
    internal fun brightness(p: Int) = ((p shr 16 and 0xFF) + (p shr 8 and 0xFF) + (p and 0xFF)) / 3

    @PublishedApi
    internal fun differs(p: Int, q: Int): Boolean {
        val dr = abs((p shr 16 and 0xFF) - (q shr 16 and 0xFF))
        val dg = abs((p shr 8 and 0xFF) - (q shr 8 and 0xFF))
        val db = abs((p and 0xFF) - (q and 0xFF))
        return max(dr, max(dg, db)) > PIXEL_TOLERANCE
    }

    /** Colours closer than this (per channel) are the same: a translucent tint does not count. */
    const val PIXEL_TOLERANCE = 40
    /** Cell averages closer than this (0..255) are the same. */
    const val INK_TOLERANCE = 6
    /** Fewer comparable cells than this cannot tell anything. */
    const val MIN_CELLS = 12
}

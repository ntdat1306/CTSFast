// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenDiffTest {
    private val w = 400
    private val h = 800
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    /** A page of black "text lines" 20 px tall every 60 px, scrolled down by [scroll] px. */
    private fun page(scroll: Int): (Int, Int) -> Int = { _, y -> if ((y + scroll).mod(60) < 20) black else white }

    @Test
    fun sameScreenDoesNotChange() {
        val d = ScreenDiff.compare(w, h, page(0), page(0), cell = 40)
        assertEquals(0f, d.fraction(), 0f)
    }

    @Test
    fun scrolledPageChanges() {
        val d = ScreenDiff.compare(w, h, page(0), page(30), cell = 40)
        assertTrue(d.fraction() > 0.5f)
    }

    @Test
    fun aSlightShadeIsNotAChange() {
        val shaded: (Int, Int) -> Int = { x, y -> if (page(0)(x, y) == white) 0xFFFCFCFC.toInt() else black }
        assertEquals(0f, ScreenDiff.compare(w, h, page(0), shaded, cell = 40).fraction(), 0f)
    }

    @Test
    fun thinTextMovedByALineIsSeen() {
        // 3 px strokes every 7 px, in lines 30 px tall every 60: single points often hit white.
        fun thin(scroll: Int): (Int, Int) -> Int = { x, y -> if ((y + scroll).mod(60) < 30 && x.mod(7) < 3) black else white }
        assertTrue(ScreenDiff.compare(w, h, thin(0), thin(30), cell = 40).fraction() > 0.3f)
    }

    @Test
    fun excludedAndBarAreasAreLeftOut() {
        // Only the top 80 px change (a clock), and an excluded box (the app's own bar).
        val b: (Int, Int) -> Int = { x, y -> if (y < 80 || (y >= 700 && x < 200)) black else white }
        val d = ScreenDiff.compare(w, h, { _, _ -> white }, b, cell = 40, skipTop = 80, exclude = listOf(ScreenDiff.Area(0, 700, 200, 800)))
        assertEquals(0f, d.fraction(), 0f)
    }

    @Test
    fun animatedCellsCanBeIgnored() {
        // A 100 x 100 animation in a corner: ignored once known.
        val moving: (Int, Int) -> Int = { x, y -> if (x < 100 && y < 100) black else white }
        val first = ScreenDiff.compare(w, h, { _, _ -> white }, moving, cell = 40)
        assertTrue(first.fraction() > 0f)
        val again = ScreenDiff.compare(w, h, { _, _ -> white }, moving, cell = 40)
        assertEquals(0f, again.fraction(ignore = first.changed), 0f)
    }

    @Test
    fun tooFewCellsTellNothing() {
        val d = ScreenDiff.compare(80, 80, { _, _ -> white }, { _, _ -> black }, cell = 40)
        assertEquals(0f, d.fraction(), 0f)
    }
}

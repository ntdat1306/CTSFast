// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun everyPaletteHasItsOwnId() {
        assertEquals(Appearance.PALETTES.size, Appearance.PALETTES.map { it.id }.toSet().size)
        assertEquals(Appearance.PALETTES[0], Appearance.paletteById("nothing"))
    }

    @Test
    fun theAccentReadsOnTheScreensAndTheTextOnTheAccent() {
        for (dark in listOf(false, true)) {
            for (palette in Appearance.PALETTES) {
                val c = appColors(palette, dark)
                val name = "${palette.id} dark=$dark"
                assertTrue("$name accent on card", contrast(c.accent, c.surface) >= 4.5f)
                assertTrue("$name text on accent", contrast(c.onAccent, c.accent) >= 4.5f)
            }
        }
    }

    @Test
    fun theDictionarySheetReadsInEveryPalette() {
        for (dark in listOf(false, true)) {
            for (palette in Appearance.PALETTES) {
                val g = sheetColors(palette, dark)
                val s = sheetStyle(palette, dark)
                val name = "${palette.id} dark=$dark"
                assertTrue("$name ink", contrast(g.ink, s.pane) >= 7f)
                assertTrue("$name hints", contrast(g.ink2, s.pane) >= 4.5f)
                assertTrue("$name button", contrast(s.onButton, s.button) >= 4.5f)
            }
        }
    }
}

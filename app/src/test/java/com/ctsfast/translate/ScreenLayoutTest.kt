// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import com.ctsfast.translate.ScreenLayout.Glyph
import com.ctsfast.translate.ScreenLayout.Line
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenLayoutTest {
    private val dark = 0x202020
    private val grey = 0x9A9A9A
    private val green = 0x2E9E5B
    private val red = 0xE0304A

    /** [text] as a line of characters [size] wide and tall, [gaps] pixels before chosen characters. */
    private fun line(text: String, x: Int, y: Int, size: Int = 40, color: Int? = dark, gaps: Map<Int, Int> = emptyMap()): Line {
        var at = x
        val glyphs = text.mapIndexed { i, c ->
            at += gaps[i] ?: 0
            Glyph(c.toString(), at, y, at + size - 4, y + size, color, glued = i > 0).also { at += size }
        }
        return Line(glyphs, y, y + size)
    }

    private fun pieces(vararg lines: Line) = ScreenLayout.join(ScreenLayout.cut(lines.toList())).map { it.text }

    @Test
    fun chipsSideBySideAreSeparate() {
        // Two chips on one line: the recogniser reads them as one.
        assertEquals(listOf("带胸垫睡衣热度", "店铺一年回头客"), pieces(line("带胸垫睡衣热度店铺一年回头客", 100, 800, gaps = mapOf(7 to 80))))
    }

    @Test
    fun aSpaceInsideAPhraseDoesNotCutIt() {
        assertEquals(listOf("带胸垫睡衣热度"), pieces(line("带胸垫睡衣热度", 100, 800, gaps = mapOf(5 to 14))))
    }

    @Test
    fun aDividerCutsTheLineAndIsDropped() {
        assertEquals(listOf("大促价保", "极速退款"), pieces(line("大促价保|极速退款", 100, 800)))
    }

    @Test
    fun aChangeOfColourOverASmallGapCutsTheLine() {
        val a = line("官方直邮", 100, 800).glyphs
        val b = line("可享包邮", 290, 800, color = green).glyphs
        assertEquals(listOf("官方直邮", "可享包邮"), pieces(Line(a + b, 800, 840)))
        // Words in another colour inside a sentence, with no gap, stay in it.
        val c = line("居家外穿", 260, 800, color = red).glyphs
        assertEquals(listOf("官方直邮居家外穿"), pieces(Line(a + c, 800, 840)))
    }

    @Test
    fun cellsOfATableAreFourPieces() {
        assertEquals(
            listOf("柔软", "带胸垫", "柔软度", "款式"),
            pieces(
                line("柔软带胸垫", 400, 1450, gaps = mapOf(2 to 90)),
                line("柔软度款式", 400, 1520, size = 34, color = grey, gaps = mapOf(3 to 70)),
            ),
        )
    }

    @Test
    fun aWrappedTitleIsOnePiece() {
        assertEquals(
            listOf("蕾丝镂空带胸垫吊带短裤睡衣女夏款冰丝白色深性感纯欲丝绸睡衣"),
            pieces(line("蕾丝镂空带胸垫吊带短裤睡衣女夏款冰", 230, 660, size = 48), line("丝白色深性感纯欲丝绸睡衣", 52, 730, size = 48)),
        )
    }

    @Test
    fun aShortLineAboveALongerOneIsSomethingElse() {
        assertEquals(listOf("官方直邮", "预计发货后日送达"), pieces(line("官方直邮", 90, 1130), line("预计发货后日送达", 90, 1200)))
    }

    @Test
    fun columnsSideBySideDoNotJoin() {
        assertEquals(
            listOf("纯欲风蕾丝挂脖", "冰丝性感睡衣女", "已售", "跨境包邮"),
            pieces(
                line("纯欲风蕾丝挂脖", 50, 800), line("冰丝性感睡衣女", 640, 800),
                line("已售", 50, 870, size = 36, color = grey), line("跨境包邮", 640, 870, size = 36, color = green),
            ),
        )
    }

    @Test
    fun latinLinesOfAParagraphJoinWithSpaces() {
        fun words(text: String, x: Int, y: Int): Line {
            var at = x
            return Line(text.split(" ").map { w -> Glyph(w, at, y, at + w.length * 18, y + 36, dark).also { at += w.length * 18 + 10 } }, y, y + 36)
        }
        assertEquals(
            listOf("Sachertorte is a sponge cake that combines chocolate sponge and jam"),
            pieces(words("Sachertorte is a sponge cake", 40, 300), words("that combines chocolate sponge and jam", 40, 344)),
        )
    }

    @Test
    fun inkIsTheColourFurthestFromTheBackground() {
        val pixels = IntArray(100) { if (it % 5 == 0) 0xFFE0304A.toInt() else 0xFFFFFFFF.toInt() }
        val ink = ScreenLayout.inkColor(pixels)!!
        assertEquals(false, ScreenLayout.apart(ink, 0xE0304A))
        assertNull(ScreenLayout.inkColor(IntArray(100) { 0xFFFFFFFF.toInt() }))
    }

    /** A strip of pixels [h] tall: white, with ink in the column ranges of [ink]. */
    private fun strip(w: Int, h: Int, vararg ink: IntRange): IntArray =
        IntArray(w * h) { i -> if (ink.any { i % w in it } && i / w in 10 until h - 10) 0xFF202020.toInt() else 0xFFFFFFFF.toInt() }

    @Test
    fun blanksAndDividersAreMeasuredInThePixels() {
        // Two words, a thin rule between them with air on both sides, then a word far away.
        val gaps = ScreenLayout.blanks(strip(400, 60, 10..90, 110..111, 130..200, 300..380), 400, 60)
        assertEquals(2, gaps.size)
        assertEquals(true, gaps[0].divider)
        assertEquals(91, gaps[0].x0)
        assertEquals(130, gaps[0].x1)
        assertEquals(false, gaps[1].divider)
        assertEquals(99, gaps[1].width)
        // A thin stroke close to its neighbours is a letter, not a rule.
        assertEquals(0, ScreenLayout.blanks(strip(200, 60, 10..90, 94..95, 99..180), 200, 60).size)
    }

    @Test
    fun aMeasuredDividerCutsTheLineWhateverWasReadThere() {
        // The characters' boxes are spread evenly: only the pixels show the rule, read as "T".
        val glyphs = line("大促价保T极速退款", 100, 800).glyphs
        val divider = ScreenLayout.Gap(255, 305, divider = true, pale = true)
        assertEquals(listOf("大促价保", "极速退款"), pieces(Line(glyphs, 800, 840, listOf(divider))))
        // With measured gaps, an emphasised phrase after a comma stays in its sentence.
        val a = line("配丝绸光泽，", 100, 800).glyphs
        val b = line("居家外穿", 360, 800, color = red).glyphs
        assertEquals(listOf("配丝绸光泽，居家外穿"), pieces(Line(a + b, 800, 840, listOf(ScreenLayout.Gap(336, 360)))))
    }

    @Test
    fun aChangeOfSizeCutsTheLine() {
        val big = line("淘宝官方物流", 80, 950, size = 44).glyphs
        val small = line("官方跨境服务", 360, 962, size = 30).glyphs
        assertEquals(listOf("淘宝官方物流", "官方跨境服务"), pieces(Line(big + small, 950, 994, listOf(ScreenLayout.Gap(340, 360)))))
    }

    @Test
    fun rowsOfThingsOneUnderTheOtherAreNotOneText() {
        // An offer line (a badge, then the offer) over the price line (the price, then the count).
        val badge = line("双十二", 50, 980, size = 34, color = 0xB01060).glyphs
        val offer = line("官方立减", 170, 980, size = 34, color = 0xE8703A).glyphs
        val price = line("优惠后", 50, 1040, size = 34, color = 0xE8703A).glyphs
        val sold = line("已售", 190, 1040, size = 34, color = grey).glyphs
        assertEquals(
            listOf("双十二", "官方立减", "优惠后", "已售"),
            pieces(Line(badge + offer, 980, 1014, listOf(ScreenLayout.Gap(152, 170))), Line(price + sold, 1040, 1074, listOf(ScreenLayout.Gap(152, 190)))),
        )
    }

    @Test
    fun textWrittenLargerIsSomethingElse() {
        assertEquals(listOf("官方立减百分之十", "四十三元优惠后"), pieces(line("官方立减百分之十", 50, 980, size = 32), line("四十三元优惠后", 50, 1020, size = 44)))
    }

    @Test
    fun aRuleInTheTextsOwnColourReadAsOneIsARule() {
        // "A | B" with the rule read as "1": it is dropped and the line is cut there.
        val glyphs = line("起1优惠前", 100, 800).glyphs
        val rule = ScreenLayout.Gap(138, 182, divider = true, rule = 158)
        assertEquals(listOf("起", "优惠前"), pieces(Line(glyphs, 800, 840, listOf(rule))))
        // A letter read there is that letter ("I"): the stroke is no rule.
        val words = listOf(Glyph("so", 100, 800, 150, 840, dark), Glyph("I", 170, 800, 176, 840, dark), Glyph("am", 196, 800, 250, 840, dark))
        assertEquals(listOf("so I am"), pieces(Line(words, 800, 840, listOf(ScreenLayout.Gap(160, 186, divider = true, rule = 173)))))
    }

    @Test
    fun charactersArePlacedWhereTheirStrokesAre() {
        // A badge drawn as one block (two characters), then Chinese, letters, Chinese again.
        val ink = ArrayList<Boolean>()
        val starts = ArrayList<Int>()
        fun draw(width: Int, blank: Int) {
            starts += ink.size
            repeat(width) { ink += true }
            repeat(blank) { ink += false }
        }
        repeat(3) { ink += false }
        starts += ink.size
        repeat(37) { ink += true }
        draw(38, 14)
        repeat(2) { draw(40, 5) }
        for (w in listOf(18, 6, 18, 20, 22)) draw(w, 4)
        repeat(3) { draw(40, 5) }
        val texts = listOf("天", "猫", "适", "用", "v", "i", "v", "o", "X", "摄", "影", "镜")
        val edges = ScreenLayout.place(texts, ink.toBooleanArray(), 0, ink.size)!!
        assertEquals(texts.size + 1, edges.size)
        assertEquals(3, edges[0])
        // From the third character on, each edge is in the blank before its character (or at its start).
        for (i in 2 until texts.size) {
            assertTrue("edge $i at ${edges[i]}, character at ${starts[i]}", edges[i] <= starts[i] && edges[i] > starts[i] - 15)
        }
        // The badge has no blank inside: it is halved.
        assertTrue(edges[1] in 30..50)
        // A character missed: what was read does not fit what is drawn.
        assertNull(ScreenLayout.place(texts.filter { it != "用" }, ink.toBooleanArray(), 0, ink.size))
    }
}

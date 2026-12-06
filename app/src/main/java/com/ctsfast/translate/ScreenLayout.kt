// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Which recognised characters belong together, for "Ghi đè" and for what is chosen in "Tự chọn" and
 * "Khoanh vùng". The recogniser's own paragraphs glue neighbours that are separate things on a
 * screen and leave whole boxes around them, so the pieces are built here from the characters, by
 * rules about how text is laid out, none about what it says or which app it is in.
 *
 * Within a line ([cut]), a piece ends at:
 *  - a wide gap, measured in the pixels (wider after punctuation, which leaves its square empty);
 *  - a divider: a thin upright rule standing alone, whatever the recogniser read there;
 *  - a change of colour over a gap (not next to punctuation: emphasis inside a sentence stays in it);
 *  - a change of size over a gap.
 *
 * Lines join into one piece ([join]) only when they read as one wrapped text:
 *  - the same size (line height and tallest character) and the same colour where they meet;
 *  - the lower one close under the upper one, starting at its left or further left, sharing its width;
 *  - the upper one running as far right as the lower one (a line that wraps is full);
 *  - not both rows of several pieces: such lines are rows of items, not running text.
 *
 * No Android types: it is tested on plain numbers.
 */
object ScreenLayout {
    /**
     * A character (Chinese) or a word (other scripts) and its box. [color]: the colour of its ink
     * (0xRRGGBB), null when not known. [glued]: follows the one before it with no space.
     */
    class Glyph(val text: String, val l: Int, val t: Int, val r: Int, val b: Int, val color: Int? = null, val glued: Boolean = false) {
        /** Which stretch of a line it ended up in ([cut] numbers them): glyphs side by side in one piece share it. */
        var row = 0
            internal set
    }

    /**
     * An empty stretch of a line, measured in its pixels, from [x0] to [x1]. [divider]: a thin
     * upright rule stands in it (between "A | B"), whatever the recogniser took it for.
     */
    class Gap(val x0: Int, val x1: Int, val divider: Boolean = false, val rule: Int = (x0 + x1) / 2, val pale: Boolean = false) {
        val width get() = x1 - x0
    }

    /**
     * A line as the recogniser read it: its glyphs, and the top and bottom of its box. [gaps]: its
     * empty stretches as measured in the pixels ([blanks]), null when not measured; the boxes of the
     * characters are then all there is to go by (they are spread evenly over a word, not exact).
     */
    class Line(val glyphs: List<Glyph>, val t: Int, val b: Int, val gaps: List<Gap>? = null)

    /** Text that belongs together, and its box, over [lines] lines. */
    class Piece(val text: String, val l: Int, val t: Int, val r: Int, val b: Int, val lines: Int = 1, val color: Int? = null) {
        val height get() = b - t
        val width get() = r - l
        /** The height of one of its lines, and where its last line is: what the next line is compared with. */
        internal var lineHeight = b - t
        internal var lastL = l
        internal var lastT = t
        internal var lastR = r
        /** The colour its text starts in and the colour it ends in (emphasised words in between do not count). */
        internal var headColor = color
        internal var tailColor = color
        /** Its last line was one of several pieces cut from a line: that line is a row of items, not running text. */
        internal var lastShared = false
        /** The tallest character of its last line: the size it is written in. */
        internal var lastTallest = b - t
        /** Its glyphs, in reading order. */
        var glyphs: List<Glyph> = emptyList()
            internal set
    }

    /** Dividers drawn between things on a line, read as characters. */
    private const val DIVIDERS = "|丨｜│¦┃"

    /** A gap this many line heights wide always ends a piece. */
    private const val WIDE_GAP = 0.9f
    /** A gap this wide ends a piece when the colour changes over it. */
    private const val COLOR_GAP = 0.45f
    /** A measured gap this wide always ends a piece. */
    private const val WIDE_BLANK = 1.1f
    /** The same after punctuation: a full-width comma or stop leaves most of its square empty. */
    private const val WIDE_BLANK_AFTER_MARK = 1.6f
    /** A measured gap this wide ends a piece when the colour changes over it. */
    private const val COLOR_BLANK = 0.3f
    /** A gap this wide ends a piece when the size of the characters changes over it. */
    private const val SIZE_GAP = 0.25f
    /** Read where a divider stands, these are the divider. */
    private fun dividerRead(text: String) = text.length == 1 && !cjk(text[0]) && !text[0].isDigit() && text[0] !in "!！?？"
    /**
     * A character read where a thin stroke stands alone that is itself such a stroke: "!", a letter
     * ("I"), a digit. The stroke is then that character, not a rule. Not "1": a rule is thinner than
     * a "1" with its flag, and "1" is what a rule in the text's own colour is read as.
     */
    private fun upright(text: String) = text.length == 1 && (text[0] in "!！" || (text[0].isLetterOrDigit() && text[0] != '1' && !cjk(text[0])))
    /** Marks a sentence goes on after, or ends with: the text around them is one text. */
    private const val MARKS = "，。、；：！？,.;:!?…·“”\"'（）()《》"

    /**
     * The empty stretches of a line from its pixels ([w] by [h], ARGB, row by row): every one at
     * least 0.25 of [h] wide, and the thin upright rules standing alone in one. Positions are from
     * the left of the pixels. Empty when the line is of one colour.
     */
    fun blanks(pixels: IntArray, w: Int, h: Int): List<Gap> {
        if (w < 4 || h < 4 || pixels.size < w * h) return emptyList()
        val counts = HashMap<Int, Int>()
        for (p in pixels) {
            val key = ((p shr 20 and 0xF) shl 8) or ((p shr 12 and 0xF) shl 4) or (p shr 4 and 0xF)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val top = counts.maxByOrNull { it.value }!!.key
        val br = (top shr 8 and 0xF) * 16 + 8
        val bg = (top shr 4 and 0xF) * 16 + 8
        val bb = (top and 0xF) * 16 + 8
        fun far(p: Int) = abs((p shr 16 and 0xFF) - br) + abs((p shr 8 and 0xFF) - bg) + abs((p and 0xFF) - bb)
        var furthest = 0
        for (p in pixels) furthest = max(furthest, far(p))
        if (furthest < 60) return emptyList()
        val threshold = max(48, furthest * 2 / 5)
        // Per column: how many pixels of ink, and of anything that is not background (a pale rule).
        val ink = IntArray(w)
        val faint = IntArray(w)
        for (y in 0 until h) for (x in 0 until w) {
            val d = far(pixels[y * w + x])
            if (d >= threshold) ink[x]++
            if (d >= 30) faint[x]++
        }
        /** Runs of columns with ([of] at least 2) and without, as (with, start, end). */
        fun runs(of: IntArray): List<Triple<Boolean, Int, Int>> {
            val found = ArrayList<Triple<Boolean, Int, Int>>()
            var start = 0
            for (x in 1..w) {
                if (x == w || (of[x] >= 2) != (of[start] >= 2)) {
                    found += Triple(of[start] >= 2, start, x)
                    start = x
                }
            }
            return found
        }
        // Rules: thin, solid from top to bottom, with air on both sides. Their columns are not text.
        val rules = ArrayList<Int>()
        val pale = ArrayList<Int>()
        val thin = max(3, h * 12 / 100)
        // Looked for in the strokes of ink first, then in anything drawn (a pale rule): on a picture
        // that is not clean, the haze around a rule runs into the haze of the text beside it.
        for ((marked, x0, x1) in runs(ink) + runs(faint)) {
            if (!marked || x1 - x0 > thin || (x0 until x1).maxOf { faint[it] } < h * 45 / 100) continue
            if (rules.any { it >= x0 - thin && it < x1 + thin }) continue
            // Air: columns nothing of the ink is in (a thin bar joining it to the next stroke makes it a character), up to the text on either side.
            var left = x0
            while (left > 0 && ink[left - 1] == 0) left--
            var right = x1
            while (right < w && ink[right] == 0) right++
            if (left == 0 || right == w || (x0 - left) * 5 < h || (right - x1) * 5 < h) continue
            rules += (x0 + x1) / 2
            if ((x0 until x1).maxOf { ink[it] } < h * 55 / 100) pale += (x0 + x1) / 2
            for (x in x0 until x1) ink[x] = 0
        }
        val out = ArrayList<Gap>()
        val strong = runs(ink)
        for (i in 1 until strong.size - 1) {
            val (inked, x0, x1) = strong[i]
            if (inked) continue
            val rule = rules.firstOrNull { it in x0 until x1 }
            if (rule != null) out += Gap(x0, x1, divider = true, rule = rule, pale = rule in pale) else if ((x1 - x0) * 4 >= h) out += Gap(x0, x1)
        }
        return out
    }
    /**
     * Per column of the line in [pixels] ([w] by [h]), whether a stroke crosses it; null when
     * nothing is written there.
     */
    fun inked(pixels: IntArray, w: Int, h: Int): BooleanArray? {
        if (w < 4 || h < 4 || pixels.size < w * h) return null
        val counts = HashMap<Int, Int>()
        for (p in pixels) {
            val key = ((p shr 20 and 0xF) shl 8) or ((p shr 12 and 0xF) shl 4) or (p shr 4 and 0xF)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val top = counts.maxByOrNull { it.value }!!.key
        val br = (top shr 8 and 0xF) * 16 + 8
        val bg = (top shr 4 and 0xF) * 16 + 8
        val bb = (top and 0xF) * 16 + 8
        fun far(p: Int) = abs((p shr 16 and 0xFF) - br) + abs((p shr 8 and 0xFF) - bg) + abs((p and 0xFF) - bb)
        var furthest = 0
        for (p in pixels) furthest = max(furthest, far(p))
        if (furthest < 60) return null
        val threshold = max(48, furthest * 2 / 5)
        val out = BooleanArray(w)
        for (y in 0 until h) for (x in 0 until w) if (!out[x] && far(pixels[y * w + x]) >= threshold) out[x] = true
        return out
    }

    /** How wide [text] is drawn, in Chinese characters: those fill a square, letters and digits about half of one. */
    private fun drawn(text: String): Double = text.sumOf { c ->
        when {
            cjk(c) || c.code in 0x3000..0x303F || c.code in 0xFF00..0xFFEF -> 1.0
            c in "il1I.,:;!|'·" -> 0.28
            c in "tfrj-()[]/" -> 0.38
            c in "mwMW%@" -> 0.85
            c.isUpperCase() || c.isDigit() -> 0.62
            else -> 0.55
        }
    }.coerceAtLeast(0.2)

    /** What cutting through a stroke costs, next to a width that is off by its whole self (1.0). */
    private const val CUT_INK = 0.3

    /**
     * Where each of [texts], the characters read in a row from column [from] to column [to] of a
     * line, is written: the edges between them, one more than there are characters. The recogniser
     * places its characters loosely (on a line that mixes Chinese and letters, a whole character
     * off), so they are placed again here by what is drawn ([inked], per column): each as wide as
     * its kind is drawn, with the edges in the blank columns between strokes wherever that fits.
     * Null when they do not fit what is drawn (a character was missed, or one read that is not
     * there): the recogniser's own places are then the better guess.
     */
    fun place(texts: List<String>, inked: BooleanArray, from: Int, to: Int): IntArray? {
        val n = texts.size
        var l = from.coerceIn(0, inked.size)
        var r = to.coerceIn(l, inked.size)
        while (l < r && !inked[l]) l++
        while (r > l && !inked[r - 1]) r--
        if (l >= r) {
            l = from
            r = max(from, to)
        }
        val widths = texts.map(::drawn)
        val scale = (r - l) / widths.sum().coerceAtLeast(0.2)
        // By width alone: what is kept when the strokes do not say more.
        val even = IntArray(n + 1)
        var sum = 0.0
        for (i in 0 until n) {
            even[i] = l + (sum * scale).toInt()
            sum += widths[i]
        }
        even[n] = r
        val span = r - l
        if (n < 2 || span < n * 2 || l < 0 || r > inked.size) return even
        val none = Double.MAX_VALUE
        // cost[i][x]: the least cost of the first i characters ending at column l + x.
        val cost = Array(n) { DoubleArray(span + 1) { none } }
        val back = Array(n) { IntArray(span + 1) }
        cost[0][0] = 0.0
        fun step(i: Int, x: Int): Pair<Double, Int> {
            val want = scale * widths[i - 1]
            val shortest = max(1, (want * 0.4).toInt())
            val longest = (want * 2.2).toInt() + 1
            var best = none
            var at = -1
            for (p in max(0, x - longest)..x - shortest) {
                val c = cost[i - 1][p]
                if (c == none) continue
                val off = (x - p - want) / want
                val v = c + off * off
                if (v < best) {
                    best = v
                    at = p
                }
            }
            return best to at
        }
        for (i in 1 until n) {
            for (x in i..span - (n - i)) {
                val (best, at) = step(i, x)
                if (at < 0) continue
                cost[i][x] = best + if (inked[l + x - 1] && inked[l + x]) CUT_INK else 0.0
                back[i][x] = at
            }
        }
        var (_, at) = step(n, span)
        if (at < 0) return even
        val out = IntArray(n + 1)
        out[n] = r
        for (i in n - 1 downTo 1) {
            out[i] = l + at
            at = back[i][at]
        }
        out[0] = l
        // Edges through strokes: a badge drawn as one block has one, a row read wrongly has many.
        if ((1 until n).count { inked[out[it] - 1] && inked[out[it]] } > max(1, n / 8)) return null
        for (i in 0 until n) {
            val want = scale * widths[i]
            // Chinese characters are all as wide as each other; letters are not.
            if (abs(out[i + 1] - out[i] - want) > (if (widths[i] == 1.0) 0.3 else 0.6) * want) return null
        }
        return out
    }

    /** The colour most of [pixels] have: the paper a line is written on. Null when there are none. */
    fun paper(pixels: IntArray): Int? {
        if (pixels.isEmpty()) return null
        val counts = HashMap<Int, Int>()
        for (p in pixels) {
            val key = ((p shr 20 and 0xF) shl 8) or ((p shr 12 and 0xF) shl 4) or (p shr 4 and 0xF)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val top = counts.maxByOrNull { it.value }!!.key
        return (((top shr 8 and 0xF) * 16 + 8) shl 16) or (((top shr 4 and 0xF) * 16 + 8) shl 8) or ((top and 0xF) * 16 + 8)
    }

    /** Colours further apart than this (sum of the channels' differences) are different inks. */
    private const val COLOR_APART = 90

    /** Colours whose channels differ from each other by more than this are of different hues. */
    private const val HUE_APART = 80

    private fun cjk(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
        else -> false
    }

    fun apart(a: Int?, b: Int?): Boolean {
        if (a == null || b == null) return false
        val r = (a shr 16 and 0xFF) - (b shr 16 and 0xFF)
        val g = (a shr 8 and 0xFF) - (b shr 8 and 0xFF)
        val bl = (a and 0xFF) - (b and 0xFF)
        // Lighter or darker by much, or of another hue though as light (thin strokes measure lighter
        // or darker than they are, but in their own hue).
        return abs(r) + abs(g) + abs(bl) > COLOR_APART || abs(r - g) + abs(g - bl) > HUE_APART
    }

    /** The colour most of [colors] have: each channel's median. */
    private fun typical(colors: List<Int>): Int? {
        if (colors.isEmpty()) return null
        fun median(shift: Int) = colors.map { it shr shift and 0xFF }.sorted()[colors.size / 2]
        return (median(16) shl 16) or (median(8) shl 8) or median(0)
    }

    /**
     * The ink's colour in a box of [pixels] (ARGB, any order): the background is the colour most
     * of them have ([paper] when the box is so close around a bold character that its ink is most
     * of it), the ink the ones furthest from it. Null when the box is of one colour.
     */
    fun inkColor(pixels: IntArray, paper: Int? = null): Int? {
        if (pixels.size < 4) return null
        val counts = HashMap<Int, Int>()
        for (p in pixels) {
            val key = ((p shr 20 and 0xF) shl 8) or ((p shr 12 and 0xF) shl 4) or (p shr 4 and 0xF)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val top = counts.maxByOrNull { it.value }!!.key
        val br = if (paper != null) paper shr 16 and 0xFF else (top shr 8 and 0xF) * 16 + 8
        val bg = if (paper != null) paper shr 8 and 0xFF else (top shr 4 and 0xF) * 16 + 8
        val bb = if (paper != null) paper and 0xFF else (top and 0xF) * 16 + 8
        fun far(p: Int) = abs((p shr 16 and 0xFF) - br) + abs((p shr 8 and 0xFF) - bg) + abs((p and 0xFF) - bb)
        var furthest = 0
        for (p in pixels) furthest = max(furthest, far(p))
        if (furthest < 60) return null
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        // The strokes' cores, not their blended edges.
        for (p in pixels) {
            if (far(p) * 4 < furthest * 3) continue
            r += p shr 16 and 0xFF
            g += p shr 8 and 0xFF
            b += p and 0xFF
            n++
        }
        if (n == 0) return null
        return ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
    }

    /** [glyphs] of one piece as text: glued ones with nothing between, the others as [ScreenReader.joinParts] joins. */
    private fun textOf(glyphs: List<Glyph>): String {
        val parts = ArrayList<String>()
        for (g in glyphs) {
            if (g.glued && parts.isNotEmpty()) parts[parts.size - 1] = parts.last() + g.text else parts += g.text
        }
        return ScreenReader.joinParts(parts)
    }

    /** Each line cut into the pieces on it, left to right. Pieces without a letter are dropped. */
    fun cut(lines: List<Line>): List<Piece> {
        val out = ArrayList<Piece>()
        var row = 0
        for (line in lines) {
            val before = out.size
            val h = (line.b - line.t).coerceAtLeast(1)
            val run = ArrayList<Glyph>()
            fun flush() {
                if (run.isEmpty()) return
                val text = textOf(run)
                if (text.any { it.isLetter() }) {
                    row++
                    run.forEach { it.row = row }
                    out += Piece(text, run.minOf { it.l }, run.minOf { it.t }, run.maxOf { it.r }, run.maxOf { it.b }, 1, typical(run.mapNotNull { it.color }))
                        .also {
                            it.glyphs = run.toList()
                            it.headColor = typical(run.take(5).mapNotNull { g -> g.color })
                            it.tailColor = typical(run.takeLast(5).mapNotNull { g -> g.color })
                            it.lastTallest = run.maxOf { g -> g.b - g.t }
                        }
                }
                run.clear()
            }
            // A stroke where "!" or a digit was read is that character, and so is one inside a word or
            // with the strokes of a Chinese character on both its sides (an upright of it): no rule there.
            val gaps = line.gaps?.map { gap ->
                val read = gap.divider && line.glyphs.any {
                    gap.rule >= it.l && gap.rule <= it.r && when {
                        it.text.any(::cjk) -> (gap.rule - it.l) * 6 > h && (it.r - gap.rule) * 6 > h
                        it.text.length > 1 -> true
                        // (A pale stroke is a rule whatever letter was read: text is not written that pale.)
                        else -> !gap.pale && upright(it.text)
                    }
                }
                if (read) Gap(gap.x0, gap.x1) else gap
            }
            val glyphs = line.glyphs.sortedBy { it.l }
            /** The usual height of the Chinese characters among [of]: the others (digits, commas) vary. */
            fun size(of: List<Glyph>): Int? = of.filter { it.text.any(::cjk) }.map { it.b - it.t }.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
            for ((index, g) in glyphs.withIndex()) {
                val center = (g.l + g.r) / 2
                // What was read on a rule is the rule: a letter when the rule is in its box, a bracket or a dash a little off too.
                val reach = if (g.text.any { it.isLetter() }) 0 else h * 3 / 10
                val onDivider = gaps?.any { it.divider && it.rule >= g.l - reach && it.rule <= g.r + reach } == true
                val onRule = gaps?.any { it.divider && it.rule >= g.l && it.rule <= g.r } == true
                if ((g.text.isNotEmpty() && g.text.all { it in DIVIDERS }) || (onDivider && dividerRead(g.text)) || (onRule && g.text == "1")) {
                    flush()
                    continue
                }
                val last = run.lastOrNull()
                if (last != null) {
                    // The colour the text has now: that of its last characters, since the last comma or stop
                    // (the colour may change there, and what follows is then in the new one).
                    val recent = run.takeLast(3)
                    val mark = recent.indexOfLast { it.text.last() in MARKS }
                    // (One character since then does not say which colour it is.)
                    val since = if (mark >= 0 && recent.size - mark - 1 < 2) emptyList() else recent.drop(mark + 1)
                    // ... against the colour of what comes: of the next characters together, up to a comma
                    // or stop, as one thin character alone measures lighter or darker than its neighbours.
                    val next = glyphs.subList(index, min(index + 3, glyphs.size))
                    val until = next.indexOfFirst { it.text.last() in MARKS }.let { if (it < 0) next.size else max(it, 1) }
                    val recolored = apart(typical(since.mapNotNull { it.color }), typical(next.take(until).mapNotNull { it.color }))
                    val cut = if (gaps == null) {
                        val gap = g.l - last.r
                        gap > WIDE_GAP * h || (gap > COLOR_GAP * h && recolored)
                    } else {
                        val from = (last.l + last.r) / 2
                        val between = gaps.filter { (it.x0 + it.x1) / 2 in from..center }
                        val widest = between.maxOfOrNull { it.width } ?: 0
                        val before = size(run.takeLast(3))
                        val after = size(glyphs.subList(index, min(index + 3, glyphs.size)))
                        val resized = before != null && after != null && max(before, after) > 1.3f * min(before, after)
                        // After a comma or a stop the text goes on, in whatever colour.
                        val afterMark = last.text.last() in MARKS
                        val beforeMark = g.text.first() in MARKS
                        between.any { it.divider } || widest >= (if (afterMark) WIDE_BLANK_AFTER_MARK else WIDE_BLANK) * h ||
                            (widest >= COLOR_BLANK * h && recolored && !afterMark && !beforeMark) ||
                            (widest >= SIZE_GAP * h && resized)
                    }
                    if (cut) flush()
                }
                run += g
            }
            flush()
            if (out.size - before > 1) for (i in before until out.size) out[i].lastShared = true
        }
        return out
    }

    /**
     * [pieces] of single lines, with the lines of one wrapped text joined: the lower one starts
     * under the upper one (not further right), close below it, in the same size and colour, and
     * the upper one runs at least as far right (a line that wraps is full). A short line above a
     * longer one is something else: a value and its note, two rows of a list.
     */
    fun join(pieces: List<Piece>): List<Piece> {
        val out = ArrayList<Piece>()
        for (p in pieces.sortedWith(compareBy({ it.t }, { it.l }))) {
            val h = p.height.coerceAtLeast(1)
            val above = out.lastOrNull { a ->
                val ah = a.lineHeight.coerceAtLeast(1)
                val small = min(h, ah).toFloat()
                val gap = p.t - (a.lastT + ah)
                val overlap = min(p.r, a.lastR) - max(p.l, a.lastL)
                // A line holding several separate pieces is a row of items, not running text: two such rows do not join.
                !(a.lastShared && p.lastShared) &&
                    // Text written larger or smaller is something else.
                    max(p.lastTallest, a.lastTallest) <= 1.3f * min(p.lastTallest, a.lastTallest) &&
                    max(h, ah) <= (if (a.text.any { cjk(it) } || p.text.any { cjk(it) }) 1.25f else 1.35f) * small &&
                    gap >= -0.35f * small && gap <= 1.25f * small &&
                    p.l - a.lastL <= 0.8f * small && a.lastL - p.l <= 6f * small &&
                    overlap >= 0.5f * min(p.width, a.lastR - a.lastL) &&
                    !apart(a.tailColor, p.headColor) &&
                    if (a.text.any { cjk(it) }) a.lastR >= p.r - 1.5f * small else (a.lastR - a.lastL) >= 0.6f * p.width
            }
            if (above == null) {
                out += p
                continue
            }
            val joined = Piece(
                ScreenReader.joinParts(listOf(above.text, p.text)),
                min(above.l, p.l), above.t, max(above.r, p.r), max(above.b, p.b), above.lines + 1, above.color ?: p.color,
            )
            joined.lineHeight = above.lineHeight
            joined.lastL = p.l
            joined.lastT = p.t
            joined.lastR = p.r
            joined.glyphs = above.glyphs + p.glyphs
            joined.headColor = above.headColor
            joined.tailColor = p.tailColor
            joined.lastShared = p.lastShared
            joined.lastTallest = p.lastTallest
            out[out.indexOf(above)] = joined
        }
        return out
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.util.Log
import com.ctsfast.trigger.TAG
import com.google.android.gms.common.moduleinstall.ModuleInstall
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * A piece of text on the screen and where it is, in screen pixels. [lines] is how many lines it
 * spans when known (text recognition), 0 otherwise. [order]: for the apps' text, its place in the
 * app's view tree, which is the reading order (a web page's document order); -1 for recognised text.
 * [centered]: the text is centred in its box (a label under an icon), so its translation is too.
 * [parent]: for text in a web page, the [order] of the element holding it (a paragraph); -1 otherwise.
 */
class ScreenBlock(
    val text: String,
    val bounds: Rect,
    val lines: Int = 0,
    val order: Int = -1,
    val centered: Boolean = false,
    val parent: Int = -1,
)

/** Reads the text on the screen: from the apps' own views, or by recognising it in a screenshot. */
object ScreenReader {
    private const val MAX_NODES = 4000

    /** A node to visit, the element its text belongs to (for web paragraphs), whether it is in a web page. */
    private data class Walk(val node: AccessibilityNodeInfo, val parent: Int, val inWeb: Boolean)
    private const val MAX_BLOCKS = 300

    /**
     * The visible text of the app windows (not this app's, not the status bar or keyboard), in
     * reading order. Password fields are never read. Text a window above covers is skipped.
     */
    fun readWindows(service: AccessibilityService, screen: Rect): List<ScreenBlock> {
        val own = service.packageName
        val blocks = ArrayList<ScreenBlock>()
        val above = ArrayList<Rect>()
        val windows = runCatching { service.windows }.getOrNull().orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .sortedByDescending { it.layer }
        var visited = 0
        for (window in windows) {
            val root = window.root ?: continue
            val windowBounds = Rect().also { window.getBoundsInScreen(it) }
            if (root.packageName?.toString() == own) continue
            val stack = ArrayDeque<Walk>()
            stack.addLast(Walk(root, -1, false))
            while (stack.isNotEmpty() && visited < MAX_NODES && blocks.size < MAX_BLOCKS) {
                val (node, parent, inWeb) = stack.removeLast()
                visited++
                val here = visited
                if (!node.isVisibleToUser) continue
                val web = inWeb || node.className?.toString() == "android.webkit.WebView"
                // A web page wraps the words of a link, a bold or an italic run in an element of
                // their own, exactly as big as them: the text inside such a lone wrapper belongs to
                // the paragraph around it. A table cell or a list item has room round its text: its
                // own paragraph.
                val count = node.childCount
                val wrapperBox = if (inWeb && count == 1 && node.text.isNullOrBlank()) Rect().also { node.getBoundsInScreen(it) } else null
                for (i in count - 1 downTo 0) {
                    val child = node.getChild(i) ?: continue
                    val inline = wrapperBox != null && Rect().also { child.getBoundsInScreen(it) }.let { c ->
                        kotlin.math.abs(c.left - wrapperBox.left) <= 3 && kotlin.math.abs(c.top - wrapperBox.top) <= 3 &&
                            kotlin.math.abs(c.right - wrapperBox.right) <= 3 && kotlin.math.abs(c.bottom - wrapperBox.bottom) <= 3
                    }
                    stack.addLast(Walk(child, if (inline) parent else here, web))
                }
                if (node.isPassword) continue
                val text = node.text?.toString()?.trim().orEmpty()
                // Letterless text (numbers, punctuation) is kept to complete the sentences it belongs to;
                // on its own it is left out of the translation (see untranslatable).
                if (text.isEmpty()) continue
                val r = Rect()
                node.getBoundsInScreen(r)
                if (!r.intersect(windowBounds) || !r.intersect(screen) || r.width() < 4 || r.height() < 4) continue
                if (above.any { it.contains(r) }) continue
                blocks += ScreenBlock(text, r, order = here, parent = if (inWeb) parent else -1)
            }
            above += windowBounds
        }
        return readingOrder(joinWebParagraphs(dropContained(blocks)))
    }

    /**
     * A web page splits a paragraph into a node per run of text, cut at every link and bold word;
     * the runs of one element (a paragraph, a list item, a cell) are put back together as one
     * block, in the page's order, so the sentence is translated whole (with or without recognition
     * to tell where paragraphs are). Apps outside web pages give a whole paragraph per view already.
     */
    private fun joinWebParagraphs(blocks: List<ScreenBlock>): List<ScreenBlock> {
        val groups = blocks.filter { it.parent >= 0 }.groupBy { it.parent }.filterValues { it.size >= 2 }
        if (groups.isEmpty()) return blocks
        val out = blocks.filter { it.parent < 0 || it.parent !in groups }.toMutableList()
        for (pieces in groups.values) {
            val parts = withoutRepeats(pieces.sortedBy { it.order })
            val bounds = Rect(parts[0].bounds)
            parts.forEach { bounds.union(it.bounds) }
            out += ScreenBlock(joinParts(parts.map { it.text }), bounds, order = parts[0].order, parent = parts[0].parent)
        }
        return out
    }

    /**
     * Text nodes whose box holds other text nodes' boxes:
     * - one that repeats its children's text (some web views and list rows do) is kept, as one
     *   sentence translates better than its pieces, and the pieces are dropped;
     * - one with less text than the pieces inside it is a label over content (a web page's root
     *   carries the page title over the whole page): dropped, the pieces stay;
     * - otherwise both stay: a run of a sentence that wraps over several lines has a box round all
     *   of them, holding the links of those lines. Recognition puts them back together ([merge]).
     */
    private fun dropContained(blocks: List<ScreenBlock>): List<ScreenBlock> {
        val sorted = blocks.sortedByDescending { area(it.bounds) }
        val dropped = BooleanArray(sorted.size)
        for (i in sorted.indices) {
            if (dropped[i]) continue
            val outer = sorted[i]
            val inner = (i + 1 until sorted.size).filter { j -> !dropped[j] && outer.bounds.contains(sorted[j].bounds) }
            if (inner.isEmpty()) continue
            if (inner.size >= 2 && columns(inner.map { sorted[it] })) {
                // A row of cells side by side (a table row carries all its cells' text): each cell
                // is its own text, in its own place.
                dropped[i] = true
            } else if (inner.all { outer.text.contains(sorted[it].text) }) {
                inner.forEach { dropped[it] = true }
            } else if (outer.text.length < inner.sumOf { sorted[it].text.length }) {
                dropped[i] = true
            }
        }
        return sorted.filterIndexed { i, _ -> !dropped[i] }
    }

    private fun area(r: Rect): Long = r.width().toLong() * r.height()

    /** How much of [r] lies inside [other], 0..1. */
    private fun covered(r: Rect, other: Rect): Float {
        val i = Rect()
        if (!i.setIntersect(r, other)) return 0f
        return area(i).toFloat() / area(r).coerceAtLeast(1)
    }

    /** Top to bottom, left to right within a row (rows: tops within half a typical line). */
    fun readingOrder(blocks: List<ScreenBlock>): List<ScreenBlock> {
        if (blocks.isEmpty()) return blocks
        val tolerance = (blocks.map { it.bounds.height() }.sorted()[blocks.size / 2] / 2).coerceAtLeast(8)
        return blocks.sortedWith { a, b ->
            val dy = a.bounds.top - b.bounds.top
            if (kotlin.math.abs(dy) <= tolerance) a.bounds.left - b.bounds.left else dy
        }
    }

    /**
     * The apps' text [nodes] and what recognition found in the screenshot ([recognised]
     * paragraphs), together: the apps' text is exact, recognition sees what is really drawn.
     * - App text in a script one of the recognisers that ran reads ([scripts]) is kept only if
     *   recognition read the same text where it is ([textSeen]): the rest is not drawn on screen
     *   (icon labels, hidden headings, image names, even under a popup that has text of its own).
     * - App text whose box is much bigger than where its letters are drawn (an app icon in a
     *   launcher carries its name over the whole icon, a button over its whole shape) is drawn over
     *   the recognised letters only: only text on screen is covered, never icons or pictures.
     * - A recognised paragraph holding several pieces of app text (a web page splits its sentences
     *   at every link) becomes one block of those pieces' exact text, so it is translated whole.
     * - A recognised paragraph with no app text on it (an image, a game, a page that exposes no
     *   text) is added as recognised.
     */
    fun merge(nodes: List<ScreenBlock>, recognised: List<ScreenBlock>, scripts: List<Int>): List<ScreenBlock> {
        if (recognised.isEmpty()) return nodes
        fun grown(r: Rect) = Rect(r).apply { inset(-GROUP_SLACK, -GROUP_SLACK) }
        val seen = nodes
            .filter { n ->
                if (!readable(n.text, scripts)) return@filter true
                val near = recognised.filter { Rect.intersects(grown(it.bounds), n.bounds) }
                near.isNotEmpty() && textSeen(n.text, near.joinToString(" ") { it.text })
            }
            .map { n -> fitToLetters(n, recognised) }
        val used = BooleanArray(seen.size)
        val out = ArrayList<ScreenBlock>()
        for (r in recognised) {
            val area = grown(r.bounds)
            val inside = seen.indices.filter { !used[it] && area.contains(seen[it].bounds.centerX(), seen[it].bounds.centerY()) }
            when {
                inside.size >= 2 && !columns(inside.map { seen[it] }) && !separateElements(inside.map { seen[it] }) -> {
                    inside.forEach { used[it] = true }
                    val pieces = inside.map { seen[it] }
                    // The app's own order: a run that wraps has a box starting at the left margin,
                    // so going by position would put it before the words it follows.
                    val parts = withoutRepeats(if (pieces.all { it.order >= 0 }) pieces.sortedBy { it.order } else readingOrder(pieces))
                    val bounds = Rect(r.bounds)
                    parts.forEach { bounds.union(it.bounds) }
                    out += ScreenBlock(joinParts(parts.map { it.text }), bounds, r.lines)
                }
                // One piece of app text, or pieces in columns read as one line (a table row): each
                // piece itself, kept below.
                inside.isNotEmpty() -> Unit
                // A lone recognised character with no app text there is an icon read as a letter.
                r.text.count { it.isLetter() } <= 1 -> Unit
                seen.none { covered(r.bounds, it.bounds) > 0.3f } -> out += r
            }
        }
        seen.forEachIndexed { i, n -> if (!used[i]) out += n }
        return readingOrder(dropOverlaps(out))
    }

    /**
     * [n] fitted to the recognised text inside it, when that text takes up less than half of its
     * box (an icon or a button around a label); as it is otherwise. The new box spans the lines of
     * text only, so nothing else is covered, but keeps the room to the side that a longer
     * translation may need: the whole width when the text is centred (a label under an icon, which
     * the translation then is too), up to the right edge when it starts at the left.
     */
    private fun fitToLetters(n: ScreenBlock, recognised: List<ScreenBlock>): ScreenBlock {
        val inside = recognised.filter { covered(it.bounds, n.bounds) > 0.8f }
        if (inside.isEmpty()) return n
        val letters = Rect(inside[0].bounds)
        inside.forEach { letters.union(it.bounds) }
        if (!letters.intersect(n.bounds) || area(letters) * 2 > area(n.bounds)) return n
        val centered = kotlin.math.abs(letters.centerX() - n.bounds.centerX()) < n.bounds.width() / 10 &&
            letters.width() < n.bounds.width() * 9 / 10
        val box = if (centered) {
            Rect(n.bounds.left, letters.top, n.bounds.right, letters.bottom)
        } else {
            Rect(letters.left, letters.top, n.bounds.right, letters.bottom)
        }
        return ScreenBlock(n.text, box, inside.sumOf { it.lines }, n.order, centered)
    }

    /**
     * Pieces of a web page from different elements (table cells, a heading and its text): the
     * page itself says they are separate, its paragraphs are already whole ([joinWebParagraphs]).
     */
    private fun separateElements(pieces: List<ScreenBlock>): Boolean =
        pieces.all { it.parent >= 0 } && pieces.map { it.parent }.distinct().size > 1

    /**
     * Pieces side by side on one line with a wide gap between them: the cells of a table row, the
     * columns of a layout, which recognition reads as one line but are separate texts.
     */
    private fun columns(pieces: List<ScreenBlock>): Boolean {
        for (a in pieces) for (b in pieces) {
            if (a === b || a.bounds.left > b.bounds.left) continue
            val h = minOf(a.bounds.height(), b.bounds.height())
            val sameLine = minOf(a.bounds.bottom, b.bounds.bottom) - maxOf(a.bounds.top, b.bounds.top) > h / 2
            if (sameLine && b.bounds.left - a.bounds.right > h * 3 / 2) return true
        }
        return false
    }

    /**
     * [parts] without the ones another part already holds, place and text (a web link gives its
     * words twice, once itself and once as the text inside it): joined, they would say it twice.
     */
    private fun withoutRepeats(parts: List<ScreenBlock>): List<ScreenBlock> {
        val kept = ArrayList<ScreenBlock>()
        for (p in parts) {
            val repeat = parts.any { o -> o !== p && o.text.length >= p.text.length && o.text.contains(p.text) && Rect(o.bounds).apply { inset(-2, -2) }.contains(p.bounds) && (o.text.length > p.text.length || kept.contains(o)) }
            if (!repeat) kept += p
        }
        return kept
    }

    /** Of two blocks mostly on top of each other, the one with less text goes: one box per place. */
    private fun dropOverlaps(blocks: List<ScreenBlock>): List<ScreenBlock> {
        val sorted = blocks.sortedByDescending { b -> b.text.count { it.isLetter() } }
        val kept = ArrayList<ScreenBlock>()
        for (b in sorted) {
            if (kept.none { k -> covered(b.bounds, k.bounds) > 0.5f || covered(k.bounds, b.bounds) > 0.5f }) kept += b
        }
        return kept
    }

    /**
     * Whether recognition read [text] in [recognised] (what it found around it): at least half of
     * the text's pairs of neighbouring letters or digits appear there. Case, spacing and
     * punctuation aside, and forgiving recognition's slips ("Gmai1"); works for any script.
     */
    fun textSeen(text: String, recognised: String): Boolean {
        fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val t = norm(text)
        val r = norm(recognised)
        if (t.isEmpty()) return true
        if (t.length < 3) return r.contains(t)
        val pairs = r.windowed(2).toHashSet()
        val mine = t.windowed(2)
        return mine.count { it in pairs } * 2 >= mine.size
    }

    /**
     * Every letter of [text] is in a script one of the recognisers in [scripts] reads: Latin (all
     * of them), Chinese characters (the Chinese one). Other scripts are never judged by recognition.
     */
    private fun readable(text: String, scripts: List<Int>): Boolean = text.filter { it.isLetter() }.all { c ->
        when (Character.UnicodeScript.of(c.code)) {
            Character.UnicodeScript.LATIN -> true
            Character.UnicodeScript.HAN -> TranslateSettings.SCRIPT_CHINESE in scripts
            else -> false
        }
    }

    private fun latinOnly(text: String): Boolean =
        text.filter { it.isLetter() }.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }

    private fun cjk(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
        else -> false
    }

    /** Pieces of one sentence, joined as written: a space between words, none before punctuation or between CJK characters. */
    fun joinParts(parts: List<String>): String {
        val out = StringBuilder()
        for (raw in parts) {
            val p = raw.trim()
            if (p.isEmpty()) continue
            if (out.isNotEmpty()) {
                val last = out.last()
                val first = p.first()
                val noSpace = first in ".,;:!?)]}%…»”’" || last in "([{«“‘" || (cjk(last) && cjk(first)) || last.isWhitespace()
                if (!noSpace) out.append(' ')
            }
            out.append(p)
        }
        return out.toString()
    }

    private val URL_LIKE = Regex("""^(https?://)?([\w-]+\.)+[a-z]{2,}(/\S*)?$""", RegexOption.IGNORE_CASE)
    private val EMAIL_LIKE = Regex("""^[\w.+-]+@[\w-]+(\.[\w-]+)+$""")
    private val FILE_LIKE = Regex("""\.(jpe?g|png|gif|svg|webp|bmp|mp4|pdf|apk|zip)(\?\S*)?$""", RegexOption.IGNORE_CASE)

    /**
     * Nothing to translate: no letters, or a single "word" that is a web address, an email, a file
     * name or an identifier (slashes, underscores, query characters, digits glued to dashes).
     */
    fun untranslatable(text: String): Boolean {
        val t = text.trim()
        val letters = t.filter { it.isLetter() }
        if (letters.isEmpty()) return true
        // A lone Latin letter is a logo, an icon or a close "X" read off the screen, not a word.
        if (letters.length == 1 && latinOnly(letters)) return true
        if (t.any { it.isWhitespace() }) return false
        return URL_LIKE.matches(t) || EMAIL_LIKE.matches(t) || FILE_LIKE.containsMatchIn(t) ||
            t.any { it in "/_=?&#@\\" } || (t.contains('-') && t.any { it.isDigit() })
    }

    /** Recognised paragraphs reach this far (px) when gathering the app text pieces they hold. */
    private const val GROUP_SLACK = 6

    /** How many letters [blocks] hold. */
    fun letters(blocks: List<ScreenBlock>): Int = blocks.sumOf { b -> b.text.count { it.isLetter() } }

    /**
     * One recogniser per script, kept between translations: creating one loads its models (a second
     * or more), recognising with a ready one takes a few hundred milliseconds. Released with the
     * service ([release]).
     */
    private val recognizers = HashMap<Int, TextRecognizer>()

    private fun recognizer(script: Int): TextRecognizer = recognizers.getOrPut(script) { newRecognizer(script) }

    private fun newRecognizer(script: Int): TextRecognizer = when (script) {
        TranslateSettings.SCRIPT_CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /**
     * Whether the recognition model of [script] is on the phone; null when Play services cannot
     * tell (missing or too old). [onResult] runs on the main thread.
     */
    fun modelAvailable(context: Context, script: Int, onResult: (Boolean?) -> Unit) {
        MlKitContext.initializeIfNeeded(context.applicationContext)
        val api = newRecognizer(script)
        ModuleInstall.getClient(context.applicationContext).areModulesAvailable(api)
            .addOnSuccessListener { onResult(it.areModulesAvailable()) }
            .addOnFailureListener { onResult(null) }
            .addOnCompleteListener { runCatching { api.close() } }
    }

    /** A step of [downloadModel]: a ModuleInstallStatusUpdate.InstallState and the bytes so far. */
    class ModelProgress(val state: Int, val downloaded: Long = 0, val total: Long = 0)

    /**
     * Has Play services download the model of [script] now, reporting each step to [onUpdate] (on
     * the main thread): downloading with its bytes, then completed or failed. Completed at once if
     * it is already there.
     */
    fun downloadModel(context: Context, script: Int, onUpdate: (ModelProgress) -> Unit) {
        MlKitContext.initializeIfNeeded(context.applicationContext)
        val app = context.applicationContext
        val api = newRecognizer(script)
        val request = ModuleInstallRequest.newBuilder()
            .addApi(api)
            .setListener({ update ->
                val p = update.progressInfo
                Log.i(TAG, "translate: model $script install state=${update.installState} error=${update.errorCode} ${p?.bytesDownloaded ?: 0}/${p?.totalBytesToDownload ?: 0}")
                onUpdate(ModelProgress(update.installState, p?.bytesDownloaded ?: 0, p?.totalBytesToDownload ?: 0))
            }, app.mainExecutor)
            .build()
        ModuleInstall.getClient(app).installModules(request)
            .addOnSuccessListener { if (it.areModulesAlreadyInstalled()) onUpdate(ModelProgress(ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED)) }
            .addOnFailureListener { e ->
                Log.w(TAG, "translate: model $script download failed: ${e.message}")
                onUpdate(ModelProgress(ModuleInstallStatusUpdate.InstallState.STATE_FAILED))
            }
            .addOnCompleteListener { runCatching { api.close() } }
    }

    /** Scripts whose model download has been asked for in this process (asked once). */
    private val requested = HashSet<Int>()

    /**
     * Asks Play services to download now the recognition models of [scripts] it does not have yet.
     * The manifest asks for them at install time, but Play services may put that off for long (the
     * Chinese model was still missing an hour later on the test device), and a recogniser without
     * its model fails ("waiting for the optional module to be downloaded"). Nothing to do when the
     * models are there; asked once per script per process.
     */
    fun requestModels(context: Context, scripts: List<Int>) {
        val wanted = scripts.filter { requested.add(it) }
        if (wanted.isEmpty()) return
        MlKitContext.initializeIfNeeded(context.applicationContext)
        val apis = wanted.map { newRecognizer(it) }
        val client = ModuleInstall.getClient(context.applicationContext)
        fun done() = apis.forEach { runCatching { it.close() } }
        client.areModulesAvailable(*apis.toTypedArray())
            .addOnSuccessListener { availability ->
                if (availability.areModulesAvailable()) {
                    done()
                    return@addOnSuccessListener
                }
                val request = ModuleInstallRequest.newBuilder().apply { apis.forEach { addApi(it) } }.build()
                client.installModules(request)
                    .addOnSuccessListener { Log.i(TAG, "translate: recognition models $wanted requested") }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "translate: recognition models $wanted not requested: ${e.message}")
                        requested.removeAll(wanted.toSet())
                    }
                    .addOnCompleteListener { done() }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "translate: model availability unknown: ${e.message}")
                requested.removeAll(wanted.toSet())
                done()
            }
    }

    /**
     * The recognisers "Tự động" runs: Latin always, plus Chinese when the apps' text on screen
     * ([nodes]) holds Chinese characters. A screen with almost no app text (an image, a game, a
     * video) gives nothing to go by: both.
     */
    fun scriptsFor(nodes: List<ScreenBlock>): List<Int> {
        val both = listOf(TranslateSettings.SCRIPT_LATIN, TranslateSettings.SCRIPT_CHINESE)
        if (letters(nodes) < AUTO_MIN_LETTERS) return both
        val han = nodes.any { b -> b.text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } }
        return if (han) both else listOf(TranslateSettings.SCRIPT_LATIN)
    }

    /** What [recognizeAll] found, and which recognisers actually worked ([scripts]). */
    class Recognition(val blocks: List<ScreenBlock>, val scripts: List<Int>)

    /**
     * Runs the recognisers for [scripts] at once and puts their findings together ([pickAcross]).
     * Fails only if every one of them fails. One that fails alone (its model still downloading
     * through Play services) is left out of [Recognition.scripts], so nothing is judged by it.
     */
    fun recognizeAll(context: Context, bitmap: Bitmap, scripts: List<Int>, onDone: (Result<Recognition>) -> Unit) {
        val results = HashMap<Int, Result<List<ScreenBlock>>>()
        for (script in scripts) {
            recognize(context, bitmap, script) { result ->
                results[script] = result
                result.exceptionOrNull()?.let { Log.w(TAG, "translate: recogniser $script failed: ${it.message}") }
                if (results.size < scripts.size) return@recognize
                val found = scripts.mapNotNull { s -> results[s]?.getOrNull()?.let { s to it } }
                if (found.isEmpty()) {
                    onDone(Result.failure(results.values.firstNotNullOf { it.exceptionOrNull() }))
                } else {
                    onDone(Result.success(Recognition(pickAcross(found), found.map { it.first })))
                }
            }
        }
    }

    /**
     * One reading per place from the two recognisers. The Chinese one also reads Latin, and the
     * Latin one turns Chinese characters into stray letters, so where readings overlap: the Chinese
     * one's when it holds Chinese characters (it saw what the other could not), else the Latin
     * one's (the more exact on Latin text).
     */
    private fun pickAcross(found: List<Pair<Int, List<ScreenBlock>>>): List<ScreenBlock> {
        fun rank(script: Int, b: ScreenBlock) = when {
            script != TranslateSettings.SCRIPT_LATIN && b.text.any { cjk(it) } -> 0
            script == TranslateSettings.SCRIPT_LATIN -> 1
            else -> 2
        }
        val ordered = found.flatMap { (script, blocks) -> blocks.map { rank(script, it) to it } }.sortedBy { it.first }
        val kept = ArrayList<ScreenBlock>()
        for ((_, b) in ordered) {
            if (kept.none { k -> covered(b.bounds, k.bounds) > 0.4f || covered(k.bounds, b.bounds) > 0.4f }) kept += b
        }
        return readingOrder(kept)
    }

    /** Below this many letters of app text, "Tự động" runs every recogniser. */
    private const val AUTO_MIN_LETTERS = 24

    /** Frees the recognisers' models (the translation service is going away). */
    fun release() {
        recognizers.values.forEach { runCatching { it.close() } }
        recognizers.clear()
    }

    /**
     * Recognises the text in [bitmap] with ML Kit (through Google Play services, on the phone) for
     * [script]; [onDone] gets its paragraphs on the main thread, or the error. Call on the main thread.
     */
    fun recognize(context: Context, bitmap: Bitmap, script: Int, onDone: (Result<List<ScreenBlock>>) -> Unit) {
        // ML Kit's own start-up provider is removed from the manifest (it would run at every cold
        // start of the trigger path): initialised here, the first time it is needed.
        MlKitContext.initializeIfNeeded(context.applicationContext)
        // Chinese lines join without a space, Latin ones with one.
        val joiner = if (script == TranslateSettings.SCRIPT_CHINESE) "" else " "
        recognizer(script).process(InputImage.fromBitmap(bitmap, 0))
            .addOnSuccessListener { result ->
                val blocks = result.textBlocks.mapNotNull { block ->
                    val box = block.boundingBox ?: return@mapNotNull null
                    val text = block.lines.joinToString(joiner) { it.text.trim() }.trim()
                    if (text.none { it.isLetter() }) null else ScreenBlock(text, box, block.lines.size)
                }
                onDone(Result.success(readingOrder(blocks)))
            }
            .addOnFailureListener { e ->
                // A recogniser that failed (its module still downloading) is made anew next time,
                // and the download is asked for, in case Play services has not started it.
                recognizers.remove(script)?.let { runCatching { it.close() } }
                if (script == TranslateSettings.SCRIPT_LATIN) requestModels(context, listOf(script))
                onDone(Result.failure(e))
            }
    }

    /** A word recognised on screen ("Chọn để dịch"): its text, where it is, and which line it is on. */
    class Word(val text: String, val bounds: Rect, val line: Int, val block: Int = 0)

    /**
     * What [chosen] words say, as one text to translate: lines of a paragraph join as written (no
     * space between Chinese characters, so a sentence the screen wraps stays whole), and each of
     * the recogniser's paragraphs (a title, the text under it) goes on its own line.
     */
    fun chosenText(chosen: List<Word>): String {
        val paragraphs = ArrayList<String>()
        var i = 0
        while (i < chosen.size) {
            val block = chosen[i].block
            val lines = ArrayList<String>()
            val parts = ArrayList<String>()
            var line = chosen[i].line
            while (i < chosen.size && chosen[i].block == block) {
                if (chosen[i].line != line) {
                    lines += joinParts(parts)
                    parts.clear()
                    line = chosen[i].line
                }
                parts += chosen[i].text
                i++
            }
            if (parts.isNotEmpty()) lines += joinParts(parts)
            joinParts(lines).takeIf { it.isNotBlank() }?.let(paragraphs::add)
        }
        return paragraphs.joinToString("\n")
    }

    /**
     * Every word in [bitmap] with its place, in reading order (the recogniser's paragraphs, their
     * lines, their words), for choosing what to translate. With two recognisers, the Chinese one's
     * words when it found Chinese characters (it reads Latin too), else the Latin one's.
     */
    fun recognizeWords(context: Context, bitmap: Bitmap, scripts: List<Int>, onDone: (Result<List<Word>>) -> Unit) {
        MlKitContext.initializeIfNeeded(context.applicationContext)
        val results = HashMap<Int, Result<List<Word>>>()
        fun finish() {
            if (results.size < scripts.size) return
            val read = scripts.mapNotNull { s -> results[s]?.getOrNull()?.let { s to it } }
            if (read.isEmpty()) {
                onDone(Result.failure(results.values.firstNotNullOf { it.exceptionOrNull() }))
                return
            }
            val chinese = read.firstOrNull { (s, words) -> s != TranslateSettings.SCRIPT_LATIN && words.any { w -> w.text.any { cjk(it) } } }
            val latin = read.firstOrNull { (s, words) -> s == TranslateSettings.SCRIPT_LATIN && words.isNotEmpty() }
            onDone(Result.success((chinese ?: latin ?: read.first()).second))
        }
        for (script in scripts) {
            recognizer(script).process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    val words = ArrayList<Word>()
                    var line = 0
                    for ((blockIndex, block) in result.textBlocks.withIndex()) {
                        for (l in block.lines) {
                            for (el in l.elements) {
                                val box = el.boundingBox ?: continue
                                val text = el.text.trim()
                                if (text.isEmpty()) continue
                                // Chinese comes as whole runs of characters (often a line): one
                                // word per character then, so a choice can start and end anywhere.
                                val symbols = if (text.any { cjk(it) }) el.symbols.filter { it.boundingBox != null && it.text.isNotBlank() } else emptyList()
                                if (symbols.size > 1) {
                                    for (s in symbols) words += Word(s.text.trim(), s.boundingBox!!, line, blockIndex)
                                } else {
                                    words += Word(text, box, line, blockIndex)
                                }
                            }
                            line++
                        }
                    }
                    results[script] = Result.success(words)
                    finish()
                }
                .addOnFailureListener { e ->
                    recognizers.remove(script)?.let { runCatching { it.close() } }
                    results[script] = Result.failure(e)
                    finish()
                }
        }
    }
}

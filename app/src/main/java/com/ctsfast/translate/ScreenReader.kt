// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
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

/** A piece of text recognised on the screen and where it is, in screen pixels, over [lines] lines (0: not known). */
class ScreenBlock(
    val text: String,
    val bounds: Rect,
    val lines: Int = 0,
)

/** Reads the text on the screen by recognising it in a screenshot (on the phone, through Play services). */
object ScreenReader {

    /** [pieces] top to bottom, left to right within a row, as [readingOrder] puts blocks. */
    @JvmName("readingOrderOfPieces")
    private fun readingOrder(pieces: List<ScreenLayout.Piece>): List<ScreenLayout.Piece> {
        if (pieces.isEmpty()) return pieces
        val tolerance = (pieces.map { it.lineHeight }.sorted()[pieces.size / 2] / 2).coerceAtLeast(8)
        return pieces.sortedWith { a, b ->
            val dy = a.t - b.t
            if (kotlin.math.abs(dy) <= tolerance) a.l - b.l else dy
        }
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

    private fun latinOnly(text: String): Boolean =
        text.filter { it.isLetter() }.all { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }

    private fun cjk(c: Char): Boolean = when (Character.UnicodeScript.of(c.code)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> true
        else -> false
    }

    /** A Chinese or Japanese character, or their full-width punctuation ("，", "。", "：", "！"): written with no spaces between. */
    private fun wide(c: Char): Boolean = cjk(c) || c.code in 0x3000..0x303F || c.code in 0xFF00..0xFFEF

    /** Pieces of one sentence, joined as written: a space between words, none before punctuation or between CJK characters. */
    fun joinParts(parts: List<String>): String {
        val out = StringBuilder()
        for (raw in parts) {
            val p = raw.trim()
            if (p.isEmpty()) continue
            if (out.isNotEmpty()) {
                val last = out.last()
                val first = p.first()
                val noSpace = first in ".,;:!?)]}%…»”’" || last in "([{«“‘" || (wide(last) && wide(first)) || last.isWhitespace()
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
        // Addresses and identifiers are written in Latin letters: text in another script is text,
        // whatever stray "/" or "#" the recogniser put in it (a large "7" read as "/").
        if (!latinOnly(letters)) return false
        return URL_LIKE.matches(t) || EMAIL_LIKE.matches(t) || FILE_LIKE.containsMatchIn(t) ||
            t.any { it in "/_=?&#@\\" } || (t.contains('-') && t.any { it.isDigit() })
    }

    /**
     * One recogniser per script, kept between translations: creating one loads its models (a second
     * or more), recognising with a ready one takes a few hundred milliseconds. Released with the
     * service ([release]).
     */
    private val recognizers = HashMap<Int, TextRecognizer>()

    private val mlThread by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    /**
     * Makes recognisers for [scripts] off the main thread, then [go] with them on it. One from Play
     * services loads its module when it is made, which takes seconds while Play services is busy
     * (an ANR when done on the main thread).
     */
    private fun makeRecognizers(context: Context, scripts: List<Int>, go: (List<TextRecognizer>) -> Unit) {
        val app = context.applicationContext
        mlThread.execute {
            // ML Kit's own start-up provider is removed from the manifest (it would run at every
            // cold start of the trigger path): initialised here, the first time it is needed.
            MlKitContext.initializeIfNeeded(app)
            val t0 = android.os.SystemClock.uptimeMillis()
            val made = scripts.map { newRecognizer(it) }
            Log.i(TAG, "translate: recognisers $scripts made in ${android.os.SystemClock.uptimeMillis() - t0}ms")
            mainHandler.post { go(made) }
        }
    }

    /** The kept recogniser of [script] (made off the main thread the first time), for [go] on the main thread. */
    private fun withRecognizer(context: Context, script: Int, go: (TextRecognizer) -> Unit) {
        recognizers[script]?.let {
            go(it)
            return
        }
        makeRecognizers(context, listOf(script)) { made ->
            val fresh = made.first()
            val kept = recognizers[script]
            if (kept != null) {
                runCatching { fresh.close() }
                go(kept)
            } else {
                recognizers[script] = fresh
                go(fresh)
            }
        }
    }

    private fun newRecognizer(script: Int): TextRecognizer = when (script) {
        TranslateSettings.SCRIPT_CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        else -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    /**
     * Whether the recognition model of [script] is on the phone; null when Play services cannot
     * tell (missing or too old). [onResult] runs on the main thread.
     */
    fun modelAvailable(context: Context, script: Int, onResult: (Boolean?) -> Unit) {
        // Removed by the user ("Gỡ"): not used, whether Play services has deleted it yet or not.
        if (isReleased(context, script)) {
            onResult(false)
            return
        }
        makeRecognizers(context, listOf(script)) { made ->
            val api = made.first()
            ModuleInstall.getClient(context.applicationContext).areModulesAvailable(api)
                .addOnSuccessListener { onResult(it.areModulesAvailable()) }
                .addOnFailureListener { onResult(null) }
                .addOnCompleteListener { runCatching { api.close() } }
        }
    }

    /** Scripts whose model is known to be on the phone (until the user removes it). */
    private val installed = HashSet<Int>()

    private fun releasedKey(script: Int) = "model_released_$script"

    private fun isReleased(context: Context, script: Int) =
        TranslateSettings.prefs(context).getBoolean(releasedKey(script), false)

    private fun setReleased(context: Context, script: Int, released: Boolean) =
        TranslateSettings.prefs(context).edit().putBoolean(releasedKey(script), released).apply()

    /**
     * "Gỡ": tells Play services the app no longer needs the model of [script] (it deletes it once no
     * other app does) and stops using it at once, whatever Play services does. [onDone] gets
     * whether Play services took the request, on the main thread.
     */
    fun releaseModel(context: Context, script: Int, onDone: (Boolean) -> Unit) {
        setReleased(context, script, true)
        installed.remove(script)
        recognizers.remove(script)?.let { runCatching { it.close() } }
        makeRecognizers(context, listOf(script)) { made ->
            val api = made.first()
            ModuleInstall.getClient(context.applicationContext).releaseModules(api)
                .addOnSuccessListener {
                    Log.i(TAG, "translate: model $script released")
                    onDone(true)
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "translate: model $script not released: ${e.message}")
                    onDone(false)
                }
                .addOnCompleteListener { runCatching { api.close() } }
        }
    }

    /**
     * [scripts] less those whose model is not on the phone ([onResult] gets the usable ones and the
     * missing ones, on the main thread). Both models come from Play services, outside the APK: the
     * Latin one with the app's install (manifest), the Chinese one only when the user downloads it
     * (Settings). A recogniser used without its model would have Play services fetch it on its own,
     * so a missing one is left out rather than tried. Latin is always kept: if it is not there yet,
     * it fails and the apps' text is used, as before. Unknown (Play services cannot tell): tried.
     */
    fun installedScripts(context: Context, scripts: List<Int>, onResult: (usable: List<Int>, missing: List<Int>) -> Unit) {
        val toCheck = scripts.filter { it != TranslateSettings.SCRIPT_LATIN && it !in installed }
        if (toCheck.isEmpty()) {
            onResult(scripts, emptyList())
            return
        }
        val missing = ArrayList<Int>()
        var left = toCheck.size
        for (script in toCheck) {
            modelAvailable(context, script) { there ->
                if (there == true) installed += script else if (there == false) missing += script
                if (--left == 0) onResult(scripts.filter { it !in missing }, missing)
            }
        }
    }

    /** A step of [downloadModel]: a ModuleInstallStatusUpdate.InstallState and the bytes so far. */
    class ModelProgress(val state: Int, val downloaded: Long = 0, val total: Long = 0)

    /**
     * Has Play services download the model of [script] now, reporting each step to [onUpdate] (on
     * the main thread): downloading with its bytes, then completed or failed. Completed at once if
     * it is already there.
     */
    fun downloadModel(context: Context, script: Int, onUpdate: (ModelProgress) -> Unit) {
        val app = context.applicationContext
        makeRecognizers(context, listOf(script)) { made ->
            val api = made.first()
            val request = ModuleInstallRequest.newBuilder()
                .addApi(api)
                .setListener({ update ->
                    val p = update.progressInfo
                    Log.i(TAG, "translate: model $script install state=${update.installState} error=${update.errorCode} ${p?.bytesDownloaded ?: 0}/${p?.totalBytesToDownload ?: 0}")
                    if (update.installState == ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED) {
                        installed += script
                        setReleased(app, script, false)
                    }
                    onUpdate(ModelProgress(update.installState, p?.bytesDownloaded ?: 0, p?.totalBytesToDownload ?: 0))
                }, app.mainExecutor)
                .build()
            ModuleInstall.getClient(app).installModules(request)
                .addOnSuccessListener {
                    if (it.areModulesAlreadyInstalled()) {
                        installed += script
                        setReleased(app, script, false)
                        onUpdate(ModelProgress(ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED))
                    }
                }
                .addOnFailureListener { e ->
                    Log.w(TAG, "translate: model $script download failed: ${e.message}")
                    onUpdate(ModelProgress(ModuleInstallStatusUpdate.InstallState.STATE_FAILED))
                }
                .addOnCompleteListener { runCatching { api.close() } }
        }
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
        makeRecognizers(context, wanted) { apis ->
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
    }

    /** What [recognizeAll] found, and which recognisers actually worked ([scripts]). */
    class Recognition(val blocks: List<ScreenBlock>, val scripts: List<Int>)

    /**
     * Runs the recognisers for [scripts] at once and puts their findings together ([pickAcross]).
     * Fails only if every one of them fails. One that fails alone (its model still downloading
     * through Play services) is left out of [Recognition.scripts], so nothing is judged by it.
     */
    fun recognizeAll(context: Context, bitmap: Bitmap, scripts: List<Int>, onDone: (Result<Recognition>) -> Unit) {
        val results = HashMap<Int, Result<List<ScreenLayout.Piece>>>()
        for (script in scripts) {
            recognize(context, bitmap, script) { result ->
                results[script] = result
                result.exceptionOrNull()?.let { Log.w(TAG, "translate: recogniser $script failed: ${it.message}") }
                if (results.size < scripts.size) return@recognize
                val found = scripts.mapNotNull { s -> results[s]?.getOrNull()?.let { s to it } }
                if (found.isEmpty()) {
                    onDone(Result.failure(results.values.firstNotNullOf { it.exceptionOrNull() }))
                } else {
                    // One reading per place first, line by line; then the lines of a wrapped text join.
                    val blocks = ScreenLayout.join(pickAcross(found)).map { ScreenBlock(it.text, Rect(it.l, it.t, it.r, it.b), it.lines) }
                    onDone(Result.success(Recognition(readingOrder(blocks), found.map { it.first })))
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
    private fun pickAcross(found: List<Pair<Int, List<ScreenLayout.Piece>>>): List<ScreenLayout.Piece> {
        fun rank(script: Int, p: ScreenLayout.Piece) = when {
            script != TranslateSettings.SCRIPT_LATIN && p.text.any { cjk(it) } -> 0
            script == TranslateSettings.SCRIPT_LATIN -> 1
            else -> 2
        }
        /** How much of [a] lies inside [b], 0..1. */
        fun inside(a: ScreenLayout.Piece, b: ScreenLayout.Piece): Float {
            val w = minOf(a.r, b.r) - maxOf(a.l, b.l)
            val h = minOf(a.b, b.b) - maxOf(a.t, b.t)
            if (w <= 0 || h <= 0) return 0f
            return w.toFloat() * h / (a.width.toLong() * a.height).coerceAtLeast(1)
        }
        val ordered = found.flatMap { (script, pieces) -> pieces.map { rank(script, it) to it } }.sortedBy { it.first }
        val kept = ArrayList<ScreenLayout.Piece>()
        for ((_, p) in ordered) {
            if (kept.none { k -> inside(p, k) > 0.4f || inside(k, p) > 0.4f }) kept += p
        }
        return kept
    }

    /** Below this many letters of app text, "Tự động" runs every recogniser. */

    /** Frees the recognisers' models (the translation service is going away). */
    fun release() {
        recognizers.values.forEach { runCatching { it.close() } }
        recognizers.clear()
    }

    /**
     * Recognises the text in [bitmap] with ML Kit (through Google Play services, on the phone) for
     * [script]; [onDone] gets its paragraphs on the main thread, or the error. Call on the main thread.
     */
    fun recognize(context: Context, bitmap: Bitmap, script: Int, onDone: (Result<List<ScreenLayout.Piece>>) -> Unit) {
        withRecognizer(context, script) { recognizer ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    onDone(Result.success(ScreenLayout.cut(linesOf(result, bitmap))))
                }
                .addOnFailureListener { e ->
                    // A recogniser that failed (its module still downloading) is made anew next time,
                    // and the download is asked for, in case Play services has not started it.
                    recognizers.remove(script)?.let { runCatching { it.close() } }
                    if (script == TranslateSettings.SCRIPT_LATIN) requestModels(context, listOf(script))
                    onDone(Result.failure(e))
                }
        }
    }

    /** What a recogniser read, as lines of placed characters with their colours and the gaps measured in [bitmap]. */
    private fun linesOf(result: com.google.mlkit.vision.text.Text, bitmap: Bitmap): List<ScreenLayout.Line> {
        val lines = ArrayList<ScreenLayout.Line>()
        for (block in result.textBlocks) {
            for (l in block.lines) {
                val box = l.boundingBox ?: continue
                val glyphs = ArrayList<ScreenLayout.Glyph>()
                val ink = inked(bitmap, box)
                for (el in l.elements) {
                    val text = el.text.trim()
                    if (text.isEmpty()) continue
                    // Chinese comes as runs of characters: each one is placed, so a line can be
                    // cut, and a choice can start and end, between any two of them.
                    val symbols = if (text.any { cjk(it) }) el.symbols.filter { it.boundingBox != null && it.text.isNotBlank() } else emptyList()
                    if (symbols.size > 1) {
                        val texts = symbols.map { it.text.trim() }
                        // Where the recogniser puts each character is loose; where its strokes are is not.
                        val whole = el.boundingBox
                        val edges = if (ink != null && whole != null) {
                            ScreenLayout.place(texts, ink.second, whole.left - ink.first, whole.right - ink.first)
                        } else {
                            null
                        }
                        symbols.forEachIndexed { i, sy ->
                            var at = sy.boundingBox!!
                            if (edges != null && ink != null) {
                                var x0 = edges[i]
                                var x1 = edges[i + 1]
                                // Down to its strokes; a character too pale to have any keeps its place.
                                if ((x0 until x1).any { ink.second[it] }) {
                                    while (x0 < x1 - 1 && !ink.second[x0]) x0++
                                    while (x1 > x0 + 1 && !ink.second[x1 - 1]) x1--
                                }
                                val middle = ink.first + (x0 + x1) / 2
                                // Its height: that of the character the recogniser saw nearest there.
                                val like = symbols.minByOrNull { kotlin.math.abs(it.boundingBox!!.centerX() - middle) }!!.boundingBox!!
                                at = Rect(ink.first + x0, like.top, ink.first + x1, like.bottom)
                            }
                            glyphs += glyph(bitmap, texts[i], at, glued = i > 0, paper = if (edges != null) ink?.third else null)
                        }
                    } else {
                        glyphs += glyph(bitmap, text, el.boundingBox ?: continue, glued = false)
                    }
                }
                if (glyphs.isNotEmpty()) lines += ScreenLayout.Line(glyphs, box.top, box.bottom, gaps(bitmap, box))
            }
        }
        return lines
    }

    /** The empty stretches of the line in [box], measured in [bitmap] ([ScreenLayout.blanks]); null when it cannot be read. */
    private fun gaps(bitmap: Bitmap, box: Rect): List<ScreenLayout.Gap>? = runCatching {
        val l = box.left.coerceIn(0, bitmap.width - 1)
        val t = box.top.coerceIn(0, bitmap.height - 1)
        val w = box.right.coerceIn(l + 1, bitmap.width) - l
        val h = box.bottom.coerceIn(t + 1, bitmap.height) - t
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, l, t, w, h)
        ScreenLayout.blanks(pixels, w, h).map { ScreenLayout.Gap(it.x0 + l, it.x1 + l, it.divider, it.rule + l, it.pale) }
    }.getOrNull()

    /** Which columns of the line in [box] have strokes ([ScreenLayout.inked]), with the column they start at and the line's paper; null when it cannot be read. */
    private fun inked(bitmap: Bitmap, box: Rect): Triple<Int, BooleanArray, Int?>? = runCatching {
        val l = box.left.coerceIn(0, bitmap.width - 1)
        val t = box.top.coerceIn(0, bitmap.height - 1)
        val w = box.right.coerceIn(l + 1, bitmap.width) - l
        val h = box.bottom.coerceIn(t + 1, bitmap.height) - t
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, l, t, w, h)
        ScreenLayout.inked(pixels, w, h)?.let { Triple(l, it, ScreenLayout.paper(pixels)) }
    }.getOrNull()

    /** A recognised character or word as a [ScreenLayout.Glyph], with the colour of its ink in [bitmap]. */
    private fun glyph(bitmap: Bitmap, text: String, box: Rect, glued: Boolean, paper: Int? = null): ScreenLayout.Glyph {
        val color = runCatching {
            val l = box.left.coerceIn(0, bitmap.width - 1)
            val t = box.top.coerceIn(0, bitmap.height - 1)
            val w = (box.right.coerceIn(l + 1, bitmap.width) - l)
            val h = (box.bottom.coerceIn(t + 1, bitmap.height) - t)
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, l, t, w, h)
            ScreenLayout.inkColor(pixels, paper)
        }.getOrNull()
        return ScreenLayout.Glyph(text, box.left, box.top, box.right, box.bottom, color, glued)
    }

    /** A word recognised on screen ("Chọn để dịch"): its text, where it is, and which line it is on. */
    class Word(val text: String, val bounds: Rect, val line: Int, val block: Int = 0, val glued: Boolean = false)

    /**
     * The word of [words] nearest a point: on the line nearest it, the word nearest it there, so a
     * finger between two lines or past a line's end still picks something sensible. Lines side by
     * side (two columns of a shop's grid) are equally near in height: of the lines within [slack]
     * of the nearest in height, the one nearest sideways wins, not the first read. -1 without words.
     */
    fun nearestWord(words: List<Word>, x: Float, y: Float, slack: Float): Int {
        if (words.isEmpty()) return -1
        // Each line's box.
        val boxes = LinkedHashMap<Int, Rect>()
        for (w in words) boxes.getOrPut(w.line) { Rect(w.bounds) }.union(w.bounds)
        fun gap(v: Float, from: Int, to: Int) = if (v < from) from - v else if (v > to) v - to else 0f
        val nearestDy = boxes.values.minOf { gap(y, it.top, it.bottom) }
        val line = boxes.entries
            .filter { gap(y, it.value.top, it.value.bottom) <= nearestDy + slack }
            .minWithOrNull(compareBy({ gap(x, it.value.left, it.value.right) }, { gap(y, it.value.top, it.value.bottom) }))!!
            .key
        var best = -1
        var bestDx = Float.MAX_VALUE
        words.forEachIndexed { i, w ->
            if (w.line != line) return@forEachIndexed
            val dx = gap(x, w.bounds.left, w.bounds.right)
            if (dx < bestDx) {
                bestDx = dx
                best = i
            }
        }
        return best
    }

    /**
     * The words chosen from [from] to [to] (in reading order): those between them that are in the
     * same column. Reading order goes across the screen, so in a grid of two columns the words
     * between two lines of the right column include the left column's line beside the second:
     * only lines under or over the first and last chosen ones (sharing some of their width) count.
     */
    fun chosenRange(words: List<Word>, from: Int, to: Int): List<Word> {
        if (from < 0 || to >= words.size || from > to) return emptyList()
        val range = words.subList(from, to + 1)
        if (from == 0 && to == words.lastIndex) return range
        // Each line's extent, from all of its words (not only the chosen ones).
        val left = HashMap<Int, Int>()
        val right = HashMap<Int, Int>()
        for (w in words) {
            left[w.line] = minOf(left[w.line] ?: w.bounds.left, w.bounds.left)
            right[w.line] = maxOf(right[w.line] ?: w.bounds.right, w.bounds.right)
        }
        val first = words[from].line
        val last = words[to].line
        val l = minOf(left.getValue(first), left.getValue(last))
        val r = maxOf(right.getValue(first), right.getValue(last))
        return range.filter { right.getValue(it.line) > l && left.getValue(it.line) < r }
    }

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
                // A character of the same run as the one before it ("¥", "9", "9") is written against it.
                if (chosen[i].glued && parts.isNotEmpty() && i > 0) parts[parts.size - 1] = parts.last() + chosen[i].text else parts += chosen[i].text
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
            withRecognizer(context, script) { recognizer ->
                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { result ->
                        // The same pieces as "Ghi đè" ([ScreenLayout]): a word's line is its stretch
                        // of a line (two chips side by side are two), its paragraph the piece it is in,
                        // so what is chosen across things that are apart is not glued into one text.
                        val pieces = readingOrder(ScreenLayout.join(ScreenLayout.cut(linesOf(result, bitmap))))
                        val words = ArrayList<Word>()
                        pieces.forEachIndexed { index, piece ->
                            for (g in piece.glyphs) words += Word(g.text, Rect(g.l, g.t, g.r, g.b), g.row, index, g.glued)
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
}

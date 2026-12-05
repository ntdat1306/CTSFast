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
        // Chinese lines join without a space, Latin ones with one.
        val joiner = if (script == TranslateSettings.SCRIPT_CHINESE) "" else " "
        withRecognizer(context, script) { recognizer ->
            recognizer.process(InputImage.fromBitmap(bitmap, 0))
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
}

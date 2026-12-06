// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import android.view.WindowManager
import com.ctsfast.entry.bubble.FloatingButtonService
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import com.ctsfast.trigger.TAG
import java.util.Locale
import java.util.concurrent.Executors

/** Where a screen translation gets the screen from: the screen capture session ([ScreenCaptureService]). */
interface CaptureSource {
    /** Context the overlay window is added with, and its window type. */
    val windowContext: Context
    val overlayType: Int

    /** Takes a screenshot; [onDone] gets it on the main thread, or null when it could not. */
    fun screenshot(onDone: (Bitmap?) -> Unit)

    /** A screenshot that is no longer needed: recycled, or kept to be filled by a later one. */
    fun giveBack(bitmap: Bitmap) = bitmap.recycle()
}

/**
 * One screen translation at a time, from a [CaptureSource]: the floating button hides (so it is in
 * none of the screenshot), the screenshot is taken, its text is recognised, the overlay shows the pieces
 * found while the AI translates them, then the result. The button comes back with the overlay's
 * closing.
 */
class ScreenTranslator(private val source: CaptureSource) {
    private val context: Context get() = source.windowContext
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool()
    private var overlay: TranslateOverlay? = null
    /** Bumped by every run and every close: late results of an earlier run are dropped. */
    private var generation = 0
    /** When the current run started, for the timings in the log. */
    private var runStart = 0L
    /** This run read the screen again because it changed while it was translated. */
    private var restarts = 0
    /** The screen keeps changing on its own (a video, an animation): no restarting, no auto-closing. */
    private var restless = false

    // One screenshot at a time, and not too close together (a capture needs a fresh frame).
    private var shooting = false
    private var lastShotAt = 0L
    private val shotQueue = ArrayDeque<(Bitmap?) -> Unit>()

    // Watching the screen under a shown translation: the reference frame, the overlay's look it
    // was taken with, and the cells that move on their own.
    private var watchRef: Bitmap? = null
    private var watchVersion = -1
    private var animated: BooleanArray? = null
    /** Comparisons in a row that found the screen still: after enough of them the watch slows down. */
    private var calm = 0
    private val power by lazy { context.getSystemService(PowerManager::class.java) }

    /** Translates the screen; a second call while the translation shows closes it. */
    fun run() {
        overlay?.takeIf { it.isShowing }?.let {
            it.close()
            return
        }
        val settings = TranslateSettings.load(context)
        val gen = ++generation
        runStart = SystemClock.uptimeMillis()
        restarts = 0
        restless = false
        armed = keepArmed
        keepArmed = false
        clearWatch()
        // Out of the screenshot and the text first; if it is not running, straight on.
        if (!FloatingButtonService.hideForTranslation { capture(gen, settings) }) capture(gen, settings)
    }

    /** Closes a translation on screen (the source is going away). */
    fun close() {
        overlay?.close()
    }

    fun release() {
        close()
        dropPixels()
        worker.shutdownNow()
    }

    private fun capture(gen: Int, settings: TranslateSettings) {
        if (gen != generation) return
        takeShot { shot -> read(gen, settings, shot) }
    }

    /** A screenshot through the queue: after any one in flight, a third of a second after the last. */
    private fun takeShot(onDone: (Bitmap?) -> Unit) {
        shotQueue.addLast(onDone)
        pumpShots()
    }

    private fun pumpShots() {
        if (shooting || shotQueue.isEmpty()) return
        val wait = lastShotAt + MIN_SHOT_GAP_MS - SystemClock.uptimeMillis()
        if (wait > 0) {
            main.postDelayed(::pumpShots, wait)
            return
        }
        shooting = true
        val onDone = shotQueue.removeFirst()
        source.screenshot { s ->
            shooting = false
            lastShotAt = SystemClock.uptimeMillis()
            onDone(s)
            pumpShots()
        }
    }

    /** How much of the screen differs between [a] and [b], leaving out the system bars and [exclude]. */
    private fun diff(a: Bitmap, b: Bitmap, exclude: List<Rect> = emptyList()): ScreenDiff.Diff? {
        if (a.width != b.width || a.height != b.height) return null
        val density = context.resources.displayMetrics.density
        val cell = (CELL_DP * density).toInt()
        val top = statusBarHeight()
        val bottom = navBarHeight()
        val areas = exclude.map { r ->
            val m = (8 * density).toInt()
            ScreenDiff.Area(r.left - m, r.top - m, r.right + m, r.bottom + m)
        }
        val w = a.width
        val pa = if (a === pixelsAOf && pixelsA != null) pixelsA else pixels(a, pixelsA)
        val pb = pixels(b, pixelsB)
        // Kept for the next comparison: the watch's reference frame is read once, not every second.
        pixelsA = pa ?: pixelsA
        pixelsAOf = if (pa != null && a === watchRef) a else null
        pixelsB = pb ?: pixelsB
        if (pa == null || pb == null) {
            return ScreenDiff.compare(w, a.height, { x, y -> a.getPixel(x, y) }, { x, y -> b.getPixel(x, y) }, cell, top, bottom, areas)
        }
        return ScreenDiff.compare(w, a.height, { x, y -> pa[y * w + x] }, { x, y -> pb[y * w + x] }, cell, top, bottom, areas)
    }

    // Pixels of the two frames being compared, kept while a translation shows (see [pixels]).
    private var pixelsA: IntArray? = null
    private var pixelsB: IntArray? = null
    /** The frame [pixelsA] holds, when it is the watch's reference. */
    private var pixelsAOf: Bitmap? = null

    /**
     * All of [bitmap]'s pixels in one copy, into [reuse] when it fits: a comparison reads some
     * twenty thousand of them, and a call per pixel (Bitmap.getPixel) took 15 to 30 ms a frame.
     * They come as stored (red and blue swapped, which the comparison does not mind: it takes
     * each channel's difference and the three's average). Null when it cannot be done this way.
     */
    private fun pixels(bitmap: Bitmap, reuse: IntArray?): IntArray? {
        if (bitmap.config != Bitmap.Config.ARGB_8888 || bitmap.rowBytes != bitmap.width * 4) return null
        val n = bitmap.width * bitmap.height
        return try {
            val out = if (reuse != null && reuse.size == n) reuse else IntArray(n)
            bitmap.copyPixelsToBuffer(java.nio.IntBuffer.wrap(out))
            out
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    private fun dropPixels() {
        pixelsA = null
        pixelsB = null
        pixelsAOf = null
    }

    /**
     * Just before the translation is drawn: the overlay steps aside for a fresh screenshot,
     * compared with the one the text was read from. The same screen: [draw]. Changed (scrolled,
     * reflowed, still loading): the text is read again from the fresh screenshot (the translations
     * of text still there come from the cache). Changed again: drawn anyway, noted, since the
     * screen keeps moving on its own.
     */
    private fun verifyThen(gen: Int, settings: TranslateSettings, shot: Bitmap?, draw: () -> Unit) {
        val ui = overlay
        if (shot == null || ui == null) {
            draw()
            return
        }
        ui.conceal()
        main.postDelayed({
            if (gen != generation) return@postDelayed
            takeShot { fresh ->
                if (gen != generation || overlay !== ui) {
                    fresh?.recycle()
                    return@takeShot
                }
                val changed = fresh?.let { diff(shot, it)?.fraction() ?: 1f } ?: 0f
                ui.reveal()
                when {
                    fresh == null || changed < VERIFY_THRESHOLD -> {
                        fresh?.recycle()
                        draw()
                        startWatch(gen)
                    }
                    restarts < MAX_RESTARTS -> {
                        restarts++
                        Log.i(TAG, "translate: screen changed while translating (${(changed * 100).toInt()}% of it), reading again")
                        ui.showLoading(emptyList(), "Màn hình đã thay đổi · đang đọc lại…")
                        read(gen, settings, fresh)
                    }
                    else -> {
                        Log.i(TAG, "translate: screen still changing (${(changed * 100).toInt()}%), drawn anyway")
                        restless = true
                        fresh.recycle()
                        draw()
                    }
                }
            }
        }, CONCEAL_MS)
    }

    /**
     * While the translation shows, a frame about every second: if the screen under it changes
     * (a page loading late, a new message, an app moving on), the translation no longer sits over
     * its text and closes. The overlay's own controls are left out, a new look of the overlay
     * starts a new reference, and cells that change between the first two frames (a video, an
     * animation) are left out after that.
     */
    private fun startWatch(gen: Int) {
        clearWatch()
        if (restless) return
        main.postDelayed({ watchTick(gen) }, WATCH_EVERY_MS)
    }

    private fun watchTick(gen: Int) {
        val ui = overlay
        if (gen != generation || ui == null || !ui.isShowing) {
            clearWatch()
            return
        }
        fun again() = main.postDelayed({ watchTick(gen) }, if (calm >= CALM_TICKS) WATCH_CALM_MS else WATCH_EVERY_MS)
        // Screen off: nothing to see and no frame would come (each try would wait out its timeout).
        if (!ui.comparable || !power.isInteractive) {
            clearWatch()
            again()
            return
        }
        val version = ui.visualVersion
        takeShot { frame ->
            if (gen != generation || overlay !== ui || !ui.isShowing) {
                frame?.let(source::giveBack)
                return@takeShot
            }
            if (frame == null || ui.visualVersion != version || !ui.comparable) {
                frame?.let(source::giveBack)
                clearWatch()
                again()
                return@takeShot
            }
            val ref = watchRef
            if (ref == null || watchVersion != version) {
                clearWatch()
                watchRef = frame
                watchVersion = version
                again()
                return@takeShot
            }
            val d = diff(ref, frame, ui.controlRects())
            source.giveBack(frame)
            if (d == null) {
                clearWatch()
                again()
                return@takeShot
            }
            val known = animated
            val changed = d.fraction(known)
            // The first comparison learns what moves on its own, unless most of the screen moved.
            if (known == null && changed < WATCH_THRESHOLD) {
                animated = d.changed
                again()
                return@takeShot
            }
            if (changed >= WATCH_THRESHOLD) {
                Log.i(TAG, "translate: screen changed under the translation (${(changed * 100).toInt()}%), closing")
                ui.close()
                Toast.makeText(context, "Màn hình đã thay đổi nên bản dịch đã đóng", Toast.LENGTH_SHORT).show()
                return@takeShot
            }
            calm++
            again()
        }
    }

    private fun clearWatch() {
        watchRef?.let(source::giveBack)
        watchRef = null
        watchVersion = -1
        animated = null
        calm = 0
        pixelsAOf = null
    }

    /**
     * Reads the screen's text: recognition in the screenshot, with the scripts chosen in Settings
     * ("Tự động": Latin and Chinese).
     */
    private fun read(gen: Int, settings: TranslateSettings, shot: Bitmap?) {
        if (gen != generation) return
        // "Tự chọn" and "Khoanh vùng": only the words are read; nothing is translated until a choice.
        if (TranslateSettings.overlayStyle(context).choosing) {
            readWords(gen, settings, shot)
            return
        }
        readWith(gen, settings, shot)
    }

    /**
     * "Chọn để dịch": only the words and their places are read (in the screenshot); nothing is
     * sent until the user picks some and taps "Dịch", then only those.
     */
    private fun readWords(gen: Int, settings: TranslateSettings, shot: Bitmap?) {
        if (shot == null) {
            showOverlay().showError("Không chụp được màn hình", ::openSettings)
            return
        }
        val ui = showOverlay()
        ui.showLoading(emptyList(), "Đang đọc màn hình…")
        val scripts = if (settings.ocrScript == TranslateSettings.SCRIPT_AUTO) {
            listOf(TranslateSettings.SCRIPT_LATIN, TranslateSettings.SCRIPT_CHINESE)
        } else {
            listOf(settings.ocrScript)
        }
        withInstalled(gen, scripts) { usable -> readWordsWith(gen, settings, shot, ui, usable) }
    }

    private fun readWordsWith(gen: Int, settings: TranslateSettings, shot: Bitmap, ui: TranslateOverlay, scripts: List<Int>) {
        ScreenReader.recognizeWords(context, shot, scripts) { result ->
            if (gen != generation || overlay !== ui) return@recognizeWords
            result.onSuccess { all ->
                // The status bar's clock and icons are not part of any app.
                val top = statusBarHeight()
                val words = all.filter { it.bounds.centerY() > top }
                Log.i(TAG, "translate: +${SystemClock.uptimeMillis() - runStart}ms ${words.size} words to choose from")
                ui.onTranslateText = { texts, done ->
                    worker.execute {
                        val translated = runCatching { engine.translate(texts, settings.provider, settings.target, prompt(settings)) }
                        main.post { if (gen == generation) done(translated) }
                    }
                }
                ui.showSelect(words, "${settings.provider.preset.label} · sang ${settings.target.label}", TranslateSettings.overlayStyle(context))
                startWatch(gen)
            }.onFailure { e ->
                Log.w(TAG, "translate: words not recognised", e)
                ui.showError("Chưa nhận dạng được chữ trên ảnh. Mô-đun nhận dạng của Google Play services có thể đang tải về, hãy thử lại sau ít phút.", null)
            }
        }
    }

    /** Said once per session: the Chinese model is not downloaded, so Chinese is not read in images. */
    private var toldChineseMissing = false

    /**
     * Runs [go] with those of [wanted] whose recognition model is on the phone (the Chinese one is
     * downloaded only when the user asks, in Settings). A missing Chinese model is said once, in a
     * toast; with nothing left to recognise with, the overlay says what to download.
     */
    private fun withInstalled(gen: Int, wanted: List<Int>, go: (List<Int>) -> Unit) {
        ScreenReader.installedScripts(context, wanted) { usable, missing ->
            if (gen != generation) return@installedScripts
            if (TranslateSettings.SCRIPT_CHINESE in missing) Log.i(TAG, "translate: Chinese model not downloaded, left out")
            if (usable.isEmpty()) {
                showOverlay().showError(CHINESE_MISSING, ::openSettings)
                return@installedScripts
            }
            if (TranslateSettings.SCRIPT_CHINESE in missing && !toldChineseMissing) {
                toldChineseMissing = true
                Toast.makeText(context, "Chưa tải bộ nhận dạng chữ Trung nên chưa đọc được chữ Trung trên ảnh. Tải trong Cài đặt → Dịch AI.", Toast.LENGTH_LONG).show()
            }
            go(usable)
        }
    }

    private fun readWith(gen: Int, settings: TranslateSettings, shot: Bitmap?) {
        if (gen != generation) return
        if (shot == null) {
            showOverlay().showError("Không chụp được màn hình", ::openSettings)
            return
        }
        // The screenshot is taken: the overlay may show now, it is not in the shot.
        showOverlay().showLoading(emptyList(), "Đang đọc màn hình…")
        val wanted = if (settings.ocrScript == TranslateSettings.SCRIPT_AUTO) {
            listOf(TranslateSettings.SCRIPT_LATIN, TranslateSettings.SCRIPT_CHINESE)
        } else {
            listOf(settings.ocrScript)
        }
        withInstalled(gen, wanted) { scripts ->
            Log.i(TAG, "translate: recognising scripts $scripts")
            ScreenReader.recognizeAll(context, shot, scripts) { result ->
                if (gen != generation) return@recognizeAll
                combine(gen, settings, result, shot)
            }
        }
    }

    private fun combine(gen: Int, settings: TranslateSettings, recognised: Result<ScreenReader.Recognition>, shot: Bitmap) {
        recognised.onSuccess { recognition ->
            // The status bar's clock and icons read as stray "words": not part of any app.
            val top = statusBarHeight()
            val blocks = recognition.blocks.filter { it.bounds.centerY() > top }
            Log.i(TAG, "translate: +${SystemClock.uptimeMillis() - runStart}ms ocr (${recognition.scripts}) found ${blocks.size} blocks")
            translate(gen, settings, blocks, shot)
        }.onFailure { e ->
            Log.w(TAG, "translate: ocr failed", e)
            showOverlay().showError(
                "Chưa nhận dạng được chữ trên ảnh. Mô-đun nhận dạng của Google Play services có thể đang tải về, hãy thử lại sau ít phút.",
                null,
            )
        }
    }

    private fun translate(gen: Int, settings: TranslateSettings, found: List<ScreenBlock>, shot: Bitmap?) {
        if (gen != generation) return
        val ui = showOverlay()
        // Nothing goes to the AI until the user taps "Dịch" in the bar: the text is read, and waits.
        if (!armed && found.any { !ScreenReader.untranslatable(it.text) }) {
            val waiting = found.filterNot { ScreenReader.untranslatable(it.text) }
            ui.onTranslateAll = {
                armed = true
                translate(gen, settings, found, shot)
            }
            ui.showReady(waiting, "${settings.provider.preset.label} · sang ${settings.target.label} · ${waiting.size} đoạn chữ", TranslateSettings.overlayStyle(context))
            return
        }
        // Addresses, emails and the like stay as they are: nothing to translate, nothing to send.
        val blocks = found.filterNot { ScreenReader.untranslatable(it.text) }
        if (blocks.isEmpty()) {
            ui.showError("Không tìm thấy chữ nào trên màn hình", null)
            return
        }
        val label = settings.provider.preset.label
        // Shown already when "Dịch" was tapped (its bar steps aside) or the screen changed under a translation.
        ui.showLoading(blocks, "Đang dịch · $label")
        val t0 = SystemClock.uptimeMillis()
        worker.execute {
            val result = runCatching { engine.translate(blocks.map { it.text }, settings.provider, settings.target, prompt(settings)) }
            val ms = SystemClock.uptimeMillis() - t0
            main.post {
                if (gen != generation || overlay?.isShowing != true) return@post
                result.onSuccess { translations -> verifyThen(gen, settings, shot) {
                    Log.i(TAG, "translate: +${SystemClock.uptimeMillis() - runStart}ms ${blocks.size} blocks translated in ${ms}ms via ${settings.provider.preset.id}")
                    val seconds = String.format(Locale("vi"), "%.1f", ms / 1000f)
                    val note = if (restless) " · màn hình đang thay đổi" else ""
                    ui.showResult(blocks, translations, shot, "$label · ${seconds}s · ${settings.target.label}$note", TranslateSettings.overlayStyle(context))
                }
                }.onFailure { e ->
                    Log.w(TAG, "translate failed: ${e.message}")
                    val te = e as? TranslateException
                    // Settings can fix a key, a URL or a model, not a network down or a busy server.
                    val fixable = te == null || when (te.kind) {
                        TranslateException.Kind.NETWORK, TranslateException.Kind.TIMEOUT -> false
                        TranslateException.Kind.HTTP -> te.code != 429 && te.code < 500
                        else -> true
                    }
                    ui.showError(te?.userMessage ?: "Lỗi khi dịch: ${e.message}", if (fixable) ::openSettings else null)
                }
            }
        }
    }

    private fun showOverlay(): TranslateOverlay =
        overlay ?: TranslateOverlay(context, source.overlayType) {
            overlay = null
            generation++
            clearWatch()
            dropPixels()
            FloatingButtonService.restoreAfterTranslation()
        }.also {
            overlay = it
            it.onSwitchMode = ::switchMode
            it.onNoteChanged = ::noteChanged
            it.barFolded = foldBarNext
            foldBarNext = false
        }

    /**
     * The user tapped "Dịch" for this translation: the screen read again under it (it changed, or
     * another way to show was picked and "Ghi đè" came back) is translated without asking again.
     */
    private var armed = false
    /** [armed] survives the overlay a mode switch replaces. */
    private var keepArmed = false

    /** The next overlay starts with its bar folded: the one a mode switch replaced had it folded. */
    private var foldBarNext = false

    /**
     * From the bar's mode switch: [display] becomes the way the translation shows (kept in
     * Settings too), and the screen is read again that way: the overlay steps aside for a clean
     * screenshot. Covering translates everything (from the cache when it was translated before);
     * choosing and drawing a region wait for the user's pick.
     */
    private fun switchMode(display: Int) {
        TranslateSettings.setDisplay(context, display)
        foldBarNext = overlay?.barFolded == true
        keepArmed = armed
        overlay?.close()
        main.post { run() }
    }

    /** The instructions with the note about the situation as it is now (it is edited in the bar). */
    private fun prompt(settings: TranslateSettings): String =
        TranslateEngine.withNote(settings.prompt + TranslateEngine.OCR_NOTE, TranslateSettings.screenContext(context))

    /**
     * The note about the situation changed: a translation that shows was made without it, so the
     * screen is translated again. Nothing translated yet (waiting for "Dịch", or for a choice):
     * the next request carries the note anyway.
     */
    private fun noteChanged() {
        if (!armed || overlay?.isShowing != true) return
        foldBarNext = overlay?.barFolded == true
        keepArmed = true
        overlay?.close()
        main.post { run() }
    }

    private fun openSettings() {
        runCatching { context.startActivity(SettingsActivity.intent(context, SettingsPage.TRANSLATE)) }
    }

    private fun statusBarHeight(): Int = systemDimen("status_bar_height")
    private fun navBarHeight(): Int = systemDimen("navigation_bar_height")

    @android.annotation.SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun systemDimen(name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    companion object {
        /** One engine for every source: its cache makes translating the same screen again instant. */
        private val engine = TranslateEngine()
        private const val CHINESE_MISSING = "Chưa tải bộ nhận dạng chữ Trung. Mở Cài đặt → Dịch AI → Mô hình nhận dạng chữ để tải về."
        /** Screenshots at least this far apart. */
        private const val MIN_SHOT_GAP_MS = 350L
        /** Time for the concealed overlay to leave the screen before the check screenshot. */
        private const val CONCEAL_MS = 120L
        /** How often the screen under a shown translation is looked at. */
        private const val WATCH_EVERY_MS = 1000L
        /** After [CALM_TICKS] looks in a row at a still screen (someone reading), it is looked at this often. */
        private const val WATCH_CALM_MS = 2000L
        private const val CALM_TICKS = 20
        /** Cells of the comparison, in dp. */
        private const val CELL_DP = 28
        /** Share of the screen that must differ to call it changed: before drawing, and under a drawn translation. */
        // A scroll or reflow changes most of the screen; a rotating banner or an ad, a few lines.
        private const val VERIFY_THRESHOLD = 0.15f
        private const val WATCH_THRESHOLD = 0.25f
        private const val MAX_RESTARTS = 1

        /** The whole display, in pixels. */
        fun screenBounds(context: Context): Rect {
            val wm = context.getSystemService(WindowManager::class.java)
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Rect(wm.currentWindowMetrics.bounds)
            } else {
                val m = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                wm.defaultDisplay.getRealMetrics(m)
                Rect(0, 0, m.widthPixels, m.heightPixels)
            }
        }
    }
}

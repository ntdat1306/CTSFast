// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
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

/**
 * Where a screen translation gets the screen from: the translation accessibility service
 * (screenshot and the apps' own text, overlay above everything) or the screen capture permission
 * (screenshot only, overlay as an app overlay).
 */
interface CaptureSource {
    /** Context the overlay window is added with, and its window type. */
    val windowContext: Context
    val overlayType: Int

    /** Takes a screenshot; [onDone] gets it on the main thread, or null when it could not. */
    fun screenshot(onDone: (Bitmap?) -> Unit)

    /** The apps' own text on screen, or null when this source cannot read it. Off the main thread. */
    fun readWindows(screen: Rect): List<ScreenBlock>?
}

/**
 * One screen translation at a time, from a [CaptureSource]: the floating button hides (so it is in
 * neither the screenshot nor the text), the screenshot is taken, the text is read (the apps' text
 * and recognition in the screenshot, see [TranslateSettings.source]), the overlay shows the pieces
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

    // One screenshot at a time, and not too close together (the accessibility service refuses
    // screenshots less than a third of a second apart).
    private var shooting = false
    private var lastShotAt = 0L
    private val shotQueue = ArrayDeque<(Bitmap?) -> Unit>()

    // Watching the screen under a shown translation: the reference frame, the overlay's look it
    // was taken with, and the cells that move on their own.
    private var watchRef: Bitmap? = null
    private var watchVersion = -1
    private var animated: BooleanArray? = null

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
        return ScreenDiff.compare(
            a.width, a.height, a::getPixel, b::getPixel,
            cell = (CELL_DP * density).toInt(),
            skipTop = statusBarHeight(),
            skipBottom = navBarHeight(),
            exclude = exclude.map { r ->
                val m = (8 * density).toInt()
                ScreenDiff.Area(r.left - m, r.top - m, r.right + m, r.bottom + m)
            },
        )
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
        fun again() = main.postDelayed({ watchTick(gen) }, WATCH_EVERY_MS)
        if (!ui.comparable) {
            clearWatch()
            again()
            return
        }
        val version = ui.visualVersion
        takeShot { frame ->
            if (gen != generation || overlay !== ui || !ui.isShowing) {
                frame?.recycle()
                return@takeShot
            }
            if (frame == null || ui.visualVersion != version || !ui.comparable) {
                frame?.recycle()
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
            frame.recycle()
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
            again()
        }
    }

    private fun clearWatch() {
        watchRef?.recycle()
        watchRef = null
        watchVersion = -1
        animated = null
    }

    /**
     * Reads the screen's text: the windows' text (on a worker) and, at the same time, recognition
     * in the screenshot, then [combine]s them.
     *
     * Which text gets translated: "Chữ của app", the windows' text only; "Chữ trên ảnh", only what
     * recognition finds; "Tự động", both (see [ScreenReader.merge]): the apps' text where there is
     * some (exact, any language), what recognition finds where the apps give none (web pages that
     * expose no text, images, games, video). Without a screenshot (Android 10 and older) or when
     * recognition fails, the apps' text alone. A source that cannot read the apps' text (the
     * screen capture) always recognises.
     */
    private fun read(gen: Int, settings: TranslateSettings, shot: Bitmap?) {
        if (gen != generation) return
        if (TranslateSettings.overlayStyle(context).display == OverlayStyle.DISPLAY_SELECT) {
            readWords(gen, settings, shot)
            return
        }
        val screen = screenBounds()
        worker.execute {
            val windows = if (settings.source == TranslateSettings.SOURCE_OCR) emptyList() else source.readWindows(screen)
            main.post { readWith(gen, settings, shot, windows) }
        }
    }

    /**
     * "Chọn để dịch": only the words and their places are read (in the screenshot); nothing is
     * sent until the user picks some and taps "Dịch", then only those.
     */
    private fun readWords(gen: Int, settings: TranslateSettings, shot: Bitmap?) {
        if (shot == null) {
            showOverlay().showError(
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) "Nhận dạng chữ trên ảnh cần Android 11 trở lên" else "Không chụp được màn hình",
                ::openSettings,
            )
            return
        }
        val ui = showOverlay()
        ui.showLoading(emptyList(), "Đang đọc màn hình…")
        val scripts = if (settings.ocrScript == TranslateSettings.SCRIPT_AUTO) {
            listOf(TranslateSettings.SCRIPT_LATIN, TranslateSettings.SCRIPT_CHINESE)
        } else {
            listOf(settings.ocrScript)
        }
        ScreenReader.recognizeWords(context, shot, scripts) { result ->
            if (gen != generation || overlay !== ui) return@recognizeWords
            result.onSuccess { all ->
                // The status bar's clock and icons are not part of any app.
                val top = statusBarHeight()
                val words = all.filter { it.bounds.centerY() > top }
                Log.i(TAG, "translate: +${SystemClock.uptimeMillis() - runStart}ms ${words.size} words to choose from")
                ui.onTranslateText = { texts, done ->
                    worker.execute {
                        val translated = runCatching { engine.translate(texts, settings.provider, settings.target) }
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

    private fun readWith(gen: Int, given: TranslateSettings, shot: Bitmap?, windows: List<ScreenBlock>?) {
        if (gen != generation) return
        // No apps' text from this source: recognition is all there is.
        val settings = if (windows == null) given.copy(source = TranslateSettings.SOURCE_OCR) else given
        val nodes = windows.orEmpty()
        val ocrMode = settings.source == TranslateSettings.SOURCE_OCR
        if (ocrMode && shot == null) {
            showOverlay().showError(
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) "Nhận dạng chữ trên ảnh cần Android 11 trở lên" else "Không chụp được màn hình",
                ::openSettings,
            )
            return
        }
        Log.i(TAG, "translate: +${SystemClock.uptimeMillis() - runStart}ms ${nodes.size} text blocks (${ScreenReader.letters(nodes)} letters)")
        if (shot == null || settings.source == TranslateSettings.SOURCE_TEXT) {
            translate(gen, settings, nodes, shot)
            return
        }
        // The screenshot is taken: the overlay may show now, it is in neither the shot nor the text.
        showOverlay().showLoading(nodes, "Đang đọc màn hình…")
        val scripts = if (settings.ocrScript == TranslateSettings.SCRIPT_AUTO) ScreenReader.scriptsFor(nodes) else listOf(settings.ocrScript)
        Log.i(TAG, "translate: recognising scripts $scripts")
        ScreenReader.recognizeAll(context, shot, scripts) { result ->
            if (gen != generation) return@recognizeAll
            combine(gen, settings, nodes, result, shot)
        }
    }

    private fun combine(gen: Int, settings: TranslateSettings, nodes: List<ScreenBlock>, recognised: Result<ScreenReader.Recognition>, shot: Bitmap) {
        recognised.onSuccess { recognition ->
            // The status bar's clock and icons read as stray "words": not part of any app.
            val top = statusBarHeight()
            val found = recognition.blocks.filter { it.bounds.centerY() > top }
            val blocks = if (settings.source == TranslateSettings.SOURCE_OCR) found else ScreenReader.merge(nodes, found, recognition.scripts)
            Log.i(TAG, "translate: +${SystemClock.uptimeMillis() - runStart}ms ocr (${recognition.scripts}) found ${found.size} blocks, using ${blocks.size}")
            translate(gen, settings, blocks, shot)
        }.onFailure { e ->
            Log.w(TAG, "translate: ocr failed", e)
            if (settings.source != TranslateSettings.SOURCE_OCR && nodes.isNotEmpty()) {
                translate(gen, settings, nodes, shot)
            } else {
                showOverlay().showError(
                    "Chưa nhận dạng được chữ trên ảnh. Mô-đun nhận dạng của Google Play services có thể đang tải về, hãy thử lại sau ít phút.",
                    null,
                )
            }
        }
    }

    private fun translate(gen: Int, settings: TranslateSettings, found: List<ScreenBlock>, shot: Bitmap?) {
        if (gen != generation) return
        val ui = showOverlay()
        // Addresses, emails and the like stay as they are: nothing to translate, nothing to send.
        val blocks = found.filterNot { ScreenReader.untranslatable(it.text) }
        if (blocks.isEmpty()) {
            ui.showError("Không tìm thấy chữ nào trên màn hình", null)
            return
        }
        val label = settings.provider.preset.label
        if (ui.isShowing) ui.updateLoading(blocks, "Đang dịch · $label") else ui.showLoading(blocks, "Đang dịch · $label")
        val t0 = SystemClock.uptimeMillis()
        worker.execute {
            val result = runCatching { engine.translate(blocks.map { it.text }, settings.provider, settings.target) }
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
            FloatingButtonService.restoreAfterTranslation()
        }.also { overlay = it }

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

    private fun screenBounds(): Rect = screenBounds(context)

    companion object {
        /** One engine for every source: its cache makes translating the same screen again instant. */
        private val engine = TranslateEngine()
        /** Screenshots at least this far apart (the accessibility service's own limit is 333 ms). */
        private const val MIN_SHOT_GAP_MS = 350L
        /** Time for the concealed overlay to leave the screen before the check screenshot. */
        private const val CONCEAL_MS = 120L
        /** How often the screen under a shown translation is looked at. */
        private const val WATCH_EVERY_MS = 1000L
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

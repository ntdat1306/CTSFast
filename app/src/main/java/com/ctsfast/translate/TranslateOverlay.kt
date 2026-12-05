// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ctsfast.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The translation shown over the screen, as Gemini's screen translation does: every piece of text
 * covered by its translation, on a box in the colour of what was under it (sampled from the
 * screenshot), in the text's own colour, shrunk to fit. Under it, a bar to hold for the original,
 * list every translation, copy them all or close.
 *
 * One full-screen app overlay window (the "display over other apps" permission, above the app
 * in use). It takes focus, so Back closes it, and it closes itself when focus goes
 * elsewhere (Home, the notification shade, the screen turning off), so it never sits stale over
 * another app. Tapping a box shows its original; tapping anywhere else closes.
 *
 * With [OverlayStyle.DISPLAY_SELECT] and [OverlayStyle.DISPLAY_REGION] nothing is translated at
 * first: the user picks text (like selecting text) or draws a region, and only that is translated,
 * into a card. The boxes and choices take the user's colours when they chose some
 * ([OverlayStyle.custom]).
 */
class TranslateOverlay(
    private val context: Context,
    private val windowType: Int = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    private val onClosed: () -> Unit,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private val dark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private val c = if (dark) DARK else LIGHT
    private val font = runCatching { context.resources.getFont(R.font.be_vietnam_pro_medium) }.getOrDefault(Typeface.DEFAULT)
    private val fontBold = runCatching { context.resources.getFont(R.font.be_vietnam_pro_semibold) }.getOrDefault(Typeface.DEFAULT_BOLD)

    private val root = Root(context)
    private val blocksView = BlocksView(context)
    private val status = LinearLayout(context)
    private val statusText = TextView(context)
    private val statusSpinner = ProgressBar(context, null, android.R.attr.progressBarStyleSmall)
    private val statusActions = LinearLayout(context)
    private val bar = LinearLayout(context)
    private val barCaption = TextView(context)
    /** The bar folded away: only [barToggle] shows, in a corner, until it is tapped. */
    private var barCollapsed = false
    /** The folded bar: a small round button that brings it back. */
    private val barToggle = ImageView(context)

    /** Whether the bar is folded; set before anything shows to start folded (a mode switched to). */
    var barFolded: Boolean
        get() = barCollapsed
        set(value) {
            barCollapsed = value
        }
    private var panel: View? = null
    /** The card showing a chosen piece's translation. */
    private var card: View? = null
    private var caption = ""
    private var style = OverlayStyle()
    /** "Chọn để dịch": the words found, nothing translated until the user picks some. */
    private val choosing: Boolean get() = style.choosing
    /** "Khoanh vùng": choices are regions drawn on the screen, not runs of text. */
    private val regions: Boolean get() = style.display == OverlayStyle.DISPLAY_REGION
    private var words: List<ScreenReader.Word> = emptyList()
    /** The words' lines, drawn faintly so it shows what can be picked. */
    private var wordLines: List<RectF> = emptyList()
    /** The "Dịch · Sao chép" bubble by a choice. */
    private var tooltip: View? = null

    /**
     * Set by the translator in "Chọn để dịch": translates the sentences given (one translation
     * each, null where none came), the callback on the main thread.
     */
    var onTranslateText: ((List<String>, (Result<List<String?>>) -> Unit) -> Unit)? = null

    /** The user picked another way to show the translation in the bar ([OverlayStyle.display]). */
    var onSwitchMode: ((Int) -> Unit)? = null

    /** The bar's mode switch: each way to show the translation and its tab. */
    private val modeTabs = ArrayList<Pair<Int, TextView>>()
    private var attached = false
    private var hadFocus = false
    private var items: List<Item> = emptyList()

    /** One translated piece: where, what, and the colours sampled for it. */
    private class Item(val block: ScreenBlock, val translation: String, val bg: Int, val fg: Int) {
        /** Drawn area: the block, grown downwards if the translation needs more room. */
        val box = RectF()
        var layout: StaticLayout? = null
        var showOriginal = false
    }

    init {
        root.addView(blocksView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        buildStatus()
        buildBar()
    }

    val isShowing: Boolean get() = attached

    /**
     * Bumped whenever what the overlay draws changes (a card, the originals, a status): the
     * translator's watch for a changing screen compares frames only within one version.
     */
    var visualVersion = 0
        private set

    /** Frames can be compared now: not while the list or a region's handles cover the screen. */
    val comparable: Boolean get() = panel == null

    /** Hides everything for a moment (a check screenshot without the overlay in it), and back. */
    fun conceal() {
        root.alpha = 0f
    }

    fun reveal() {
        root.alpha = 1f
    }

    /** The overlay's own controls on screen (bars, status, card): left out when frames are compared. */
    fun controlRects(): List<Rect> = listOfNotNull(bar, barToggle, status, card, tooltip).filter { it.isShown && it.width > 0 }.map { v ->
        val at = IntArray(2)
        v.getLocationOnScreen(at)
        Rect(at[0], at[1], at[0] + v.width, at[1] + v.height)
    }

    // ---- States ---------------------------------------------------------------------------------

    /** While the text is read and translated: the pieces found pulse softly, a pill says what is going on. */
    fun showLoading(blocks: List<ScreenBlock>, label: String) {
        attach()
        blocksView.pending = blocks
        blocksView.startPulse()
        hideBar()
        setStatus(label, spinner = true)
    }

    fun updateLoading(blocks: List<ScreenBlock>, label: String) {
        if (!attached) return
        blocksView.pending = blocks
        setStatus(label, spinner = true)
    }

    /** The result: [translations] in the order of [blocks]; a null one leaves its text as it is. */
    fun showResult(blocks: List<ScreenBlock>, translations: List<String?>, screenshot: Bitmap?, caption: String, style: OverlayStyle = OverlayStyle()) {
        this.style = style
        updateModeTabs()
        attach()
        blocksView.stopPulse()
        blocksView.pending = emptyList()
        items = blocks.indices.mapNotNull { i ->
            val t = translations.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            // Given back unchanged (a name, an address, text already in the target language): the
            // real text stays visible instead of a drawn copy of it.
            if (sameText(t, blocks[i].text)) return@mapNotNull null
            val (bg, fg) = if (style.custom) style.boxWithAlpha to style.text else sampleColors(screenshot, blocks[i].bounds)
            Item(blocks[i], t, bg, fg)
        }
        blocksView.items = items
        status.visibility = View.GONE
        this.caption = caption
        barCaption.text = caption
        revealBar()
        if (items.isEmpty()) setStatus("Không có chữ nào cần dịch", spinner = false)
    }

    /**
     * "Chọn để dịch": the [found] words, nothing translated yet. Dragging across words picks them,
     * dragging from elsewhere draws a region; "Dịch" by the choice translates only that.
     */
    fun showSelect(found: List<ScreenReader.Word>, caption: String, style: OverlayStyle) {
        this.style = style
        updateModeTabs()
        attach()
        blocksView.stopPulse()
        blocksView.pending = emptyList()
        items = emptyList()
        blocksView.items = emptyList()
        words = found
        wordLines = lineRects(found)
        blocksView.clearSelection()
        this.caption = caption
        barCaption.text = caption
        revealBar()
        if (found.isEmpty()) {
            setStatus("Không tìm thấy chữ nào trên màn hình", spinner = false)
        } else {
            setStatus(if (regions) "Kéo để khoanh vùng cần dịch" else "Kéo qua chữ để chọn đoạn cần dịch", spinner = false)
            status.postDelayed({
                if (tooltip == null && card == null && statusSpinner.visibility != View.VISIBLE) {
                    status.visibility = View.GONE
                    visualVersion++
                }
            }, HINT_MS)
        }
    }

    /** One rectangle per line of [ws], a little larger than its words. */
    private fun lineRects(ws: List<ScreenReader.Word>): List<RectF> = ws.groupBy { it.line }.values.map { g ->
        RectF(
            g.minOf { it.bounds.left }.toFloat(), g.minOf { it.bounds.top }.toFloat(),
            g.maxOf { it.bounds.right }.toFloat(), g.maxOf { it.bounds.bottom }.toFloat(),
        ).apply { inset(-3 * density, -2 * density) }
    }

    /** "Dịch · Sao chép" over the choice (under it when there is no room above). */
    private fun showTooltip() {
        hideTooltip()
        val chosen = blocksView.selectedWords()
        if (chosen.isEmpty()) return
        status.visibility = View.GONE
        val text = ScreenReader.chosenText(chosen)
        val bounds = Rect(chosen.minOf { it.bounds.left }, chosen.minOf { it.bounds.top }, chosen.maxOf { it.bounds.right }, chosen.maxOf { it.bounds.bottom })
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(c.surface, 24 * density)
            elevation = 10 * density
            setPadding(dp(4), dp(6), dp(10), dp(6))
            isClickable = true
        }
        view.addView(pillButton("Dịch", accent = true) { translateChoice(view, listOf(text), bounds) })
        view.addView(pillButton("Xem & sửa") { showReview(text, bounds) })
        view.addView(pillButton("Sao chép") { copy(text) })
        view.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val w = view.measuredWidth
        val h = view.measuredHeight
        val screenW = root.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val gap = dp(12)
        val top = if (bounds.top - gap - h >= statusBarHeight() + dp(8)) bounds.top - gap - h else bounds.bottom + gap
        val left = (bounds.centerX() - w / 2).coerceIn(dp(8), max(dp(8), screenW - w - dp(8)))
        root.addView(
            view,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                leftMargin = left
                topMargin = top
            },
        )
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(120).start()
        tooltip = view
        visualVersion++
    }

    private fun hideTooltip() {
        if (tooltip == null) return
        tooltip?.let { root.removeView(it) }
        tooltip = null
        visualVersion++
    }

    /**
     * "Xem & sửa": the chosen text in a sheet at the top (clear of the keyboard), to see what was
     * picked and fix what was misread before it is translated. Each line is translated on its own
     * (the card then shows each line's translation over it); the user decides where lines break.
     */
    private fun showReview(chosenText: String, bounds: Rect) {
        hideTooltip()
        panel?.let { root.removeView(it) }
        visualVersion++
        val sheet = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(c.surface, 24 * density)
            elevation = 12 * density
            setPadding(dp(18), dp(16), dp(12), dp(12))
            isClickable = true
        }
        val title = TextView(context).apply {
            typeface = fontBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTextColor(c.ink)
        }
        sheet.addView(title)
        sheet.addView(
            TextView(context).apply {
                text = "Sửa chỗ nhận dạng sai hoặc bớt phần không cần. Mỗi dòng được dịch riêng, bản dịch hiện theo từng dòng tương ứng."
                typeface = font
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(c.ink2)
                setPadding(0, dp(4), dp(6), dp(10))
            },
        )
        val field = NumberedField(context).apply {
            setText(chosenText)
            typeface = font
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(c.ink)
            background = rounded(c.surface2, 14 * density)
            setPadding(gutter + dp(8), dp(10), dp(12), dp(10))
            gravity = Gravity.TOP or Gravity.START
            minLines = 2
            maxLines = 8
            isVerticalScrollBarEnabled = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        // The count follows the editing: each non-empty line is one piece to translate.
        fun countLines() {
            title.text = "Chữ đã chọn · ${reviewPieces(field.text)} dòng"
        }
        countLines()
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = countLines()
        })
        sheet.addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        buttons.addView(pillButton("Huỷ") { closeReview(field) })
        buttons.addView(
            pillButton("Dịch", accent = true) {
                // Each line the user leaves is translated on its own, so the translation has
                // exactly those lines, in order.
                val lines = field.text.toString().lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) return@pillButton
                closeReview(field, restoreTooltip = false)
                setStatus("Đang dịch…", spinner = true)
                translateChoice(null, lines, bounds)
            },
        )
        sheet.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        root.addView(
            sheet,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                leftMargin = dp(12)
                rightMargin = dp(12)
                topMargin = statusBarHeight() + dp(10)
            },
        )
        panel = sheet
        status.visibility = View.GONE
        // Modal: nothing else on screen acts while it is open (the bar comes back on closing).
        hideBar()
    }

    /**
     * The review's text field with each line's number in a gutter on the left (lines the screen
     * wraps keep one number; empty lines get none, they are not translated).
     */
    @SuppressLint("ViewConstructor", "AppCompatCustomView")
    private inner class NumberedField(context: Context) : android.widget.EditText(context) {
        val gutter = dp(30)
        private val numberPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = c.ink2
            typeface = font
            textSize = 12 * context.resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.RIGHT
        }
        private val rulePaint = Paint().apply { color = c.line }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val l = layout ?: return
            val t = text ?: return
            // Drawn over the text's own scrolling: x stays put, y follows the lines.
            val x = scrollX + gutter - dp(4).toFloat()
            canvas.drawRect((scrollX + gutter).toFloat(), scrollY.toFloat(), (scrollX + gutter + max(1, dp(1) / 2)).toFloat(), (scrollY + height).toFloat(), rulePaint)
            var n = 0
            for (i in 0 until l.lineCount) {
                val start = l.getLineStart(i)
                if (start > 0 && t[start - 1] != '\n') continue
                val end = t.indexOf('\n', start).let { if (it < 0) t.length else it }
                if (t.subSequence(start, end).isBlank()) continue
                n++
                canvas.drawText(n.toString(), x, (l.getLineBaseline(i) + totalPaddingTop).toFloat(), numberPaint)
            }
        }
    }

    /** The lines that will be translated: the non-empty ones. */
    private fun reviewPieces(text: CharSequence?): Int = text?.lines()?.count { it.isNotBlank() } ?: 0

    /** Closes the review sheet; cancelled ([restoreTooltip]), the choice's bubble comes back. */
    private fun closeReview(field: View, restoreTooltip: Boolean = true) {
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken, 0)
        hideList(restoreTooltip)
    }

    /**
     * "Dịch": the bubble (or, from the review, the status pill) shows it is working, then the
     * translation opens in a card.
     */
    private fun translateChoice(view: LinearLayout?, segments: List<String>, bounds: Rect) {
        val translate = onTranslateText ?: return
        if (view == null) {
            translate(segments) { result ->
                if (!attached) return@translate
                status.visibility = View.GONE
                showTranslatedChoice(result, segments, bounds)
            }
            return
        }
        view.removeAllViews()
        view.setPadding(dp(14), dp(10), dp(16), dp(10))
        view.addView(
            ProgressBar(context, null, android.R.attr.progressBarStyleSmall).apply {
                indeterminateTintList = android.content.res.ColorStateList.valueOf(c.accent)
            },
            LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) },
        )
        view.addView(
            TextView(context).apply {
                this.text = "Đang dịch…"
                typeface = font
                setTextColor(c.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            },
        )
        translate(segments) { result ->
            if (!attached || tooltip !== view) return@translate
            hideTooltip()
            showTranslatedChoice(result, segments, bounds)
        }
    }

    private fun showTranslatedChoice(result: Result<List<String?>>, segments: List<String>, bounds: Rect) {
        result.onSuccess { translations ->
            val pairs = segments.mapIndexed { i, s -> (translations.getOrNull(i)?.trim()?.takeIf { it.isNotEmpty() } ?: s) to s }
            val item = Item(ScreenBlock(segments.joinToString("\n"), bounds), pairs.joinToString("\n") { it.first }, c.surface, c.ink)
            showCard(item, pairs)
        }.onFailure { e ->
            setStatus((e as? TranslateException)?.userMessage ?: e.message ?: "Không dịch được", spinner = false, error = true)
            // The choice is still there: its bubble comes back, to try again.
            if (blocksView.hasSelection()) showTooltip()
        }
    }

    /** Something went wrong: the message, a way to the settings when they can fix it, and Close. */
    fun showError(message: String, onSettings: (() -> Unit)?) {
        attach()
        blocksView.stopPulse()
        blocksView.pending = emptyList()
        hideBar()
        setStatus(message, spinner = false, error = true)
        statusActions.removeAllViews()
        if (onSettings != null) statusActions.addView(pillButton("Mở cấu hình", accent = true) { close(); onSettings() })
        statusActions.addView(pillButton("Đóng") { close() })
        statusActions.visibility = View.VISIBLE
    }

    fun close() {
        if (!attached) return
        attached = false
        blocksView.stopPulse()
        runCatching { wm.removeView(root) }
        onClosed()
    }

    private fun attach() {
        if (attached) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else {
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            title = "CTSFastTranslate"
        }
        hadFocus = false
        wm.addView(root, params)
        attached = true
    }

    // ---- Status pill (loading, errors) ---------------------------------------------------------

    private fun buildStatus() {
        status.orientation = LinearLayout.VERTICAL
        status.gravity = Gravity.CENTER_HORIZONTAL
        status.background = rounded(c.surface, 22 * density)
        status.elevation = 8 * density
        status.setPadding(dp(18), dp(12), dp(18), dp(12))
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusSpinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(c.accent)
        row.addView(statusSpinner, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
        statusText.setTextColor(c.ink)
        statusText.typeface = font
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        row.addView(statusText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        status.addView(row)
        statusActions.orientation = LinearLayout.HORIZONTAL
        statusActions.gravity = Gravity.END
        statusActions.visibility = View.GONE
        status.addView(statusActions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        // Tapping the pill while it works cancels, as Back does.
        status.setOnClickListener { if (statusSpinner.visibility == View.VISIBLE) close() }
        root.addView(
            status,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = statusBarHeight() + dp(12)
                leftMargin = dp(20)
                rightMargin = dp(20)
            },
        )
    }

    private fun setStatus(text: String, spinner: Boolean, error: Boolean = false) {
        visualVersion++
        statusText.text = text
        statusText.setTextColor(if (error) c.danger else c.ink)
        statusText.maxLines = if (error) 6 else 2
        statusSpinner.visibility = if (spinner) View.VISIBLE else View.GONE
        statusActions.visibility = View.GONE
        status.visibility = View.VISIBLE
        (status.layoutParams as FrameLayout.LayoutParams).width =
            if (error) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
        status.requestLayout()
    }

    // ---- Bottom bar ------------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBar() {
        // The mode switch over one row: the caption (provider, time, language), fold, ✕.
        bar.orientation = LinearLayout.VERTICAL
        bar.gravity = Gravity.CENTER_HORIZONTAL
        bar.background = rounded(c.surface, 24 * density)
        bar.elevation = 10 * density
        bar.setPadding(dp(8), dp(8), dp(8), dp(8))
        bar.visibility = View.GONE
        barCaption.setTextColor(c.ink2)
        barCaption.typeface = font
        barCaption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        barCaption.maxLines = 1
        barCaption.ellipsize = TextUtils.TruncateAt.END
        barCaption.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        bar.addView(buildModeSwitch(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)).apply { bottomMargin = dp(8) })
        // One row under it: the caption, then the fold button and ✕ side by side.
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(barCaption, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10); marginEnd = dp(8) })
        // Both as drawn icons, centred in their circles (a "✕" character sat low, by the font).
        val fold = roundIconButton(R.drawable.ic_halo_chevron, rotation = 90f, description = "Thu gọn thanh công cụ") {
            barCollapsed = true
            revealBar()
        }
        row.addView(fold, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(6) })
        row.addView(roundIconButton(R.drawable.ic_halo_close, description = "Đóng bản dịch") { close() }, LinearLayout.LayoutParams(dp(40), dp(40)))
        bar.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(
            bar,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
                leftMargin = dp(12)
                rightMargin = dp(12)
                bottomMargin = navBarHeight() + dp(14)
            },
        )
        barToggle.apply {
            setImageDrawable(context.getDrawable(R.drawable.ic_halo_chevron)?.mutate()?.apply { setTint(c.ink) })
            rotation = -90f
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = pressable(c.surface, 24 * density)
            elevation = 10 * density
            contentDescription = "Hiện thanh công cụ. Kéo để dời chỗ"
            visibility = View.GONE
            isClickable = true
            // A tap unfolds the bar; a drag moves the button where it is out of the way.
            setOnClickListener {
                barCollapsed = false
                revealBar()
            }
            setOnTouchListener(ToggleDrag())
            // Where it was dragged to last (for every translation until the app restarts).
            translationX = toggleOffsetX
            translationY = toggleOffsetY
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                keepToggleOnScreen()
                // The Back swipe at the screen's edges must not take the drag.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) v.systemGestureExclusionRects = listOf(Rect(0, 0, v.width, v.height))
            }
        }
        root.addView(
            barToggle,
            FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(16)
                bottomMargin = navBarHeight() + dp(14)
            },
        )
    }

    /** Drags the folded bar's button with the finger; a touch that does not move is a tap. */
    private inner class ToggleDrag : View.OnTouchListener {
        private var downX = 0f
        private var downY = 0f
        private var startTx = 0f
        private var startTy = 0f
        private var dragging = false

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startTx = v.translationX
                    startTy = v.translationY
                    dragging = false
                    v.isPressed = true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && kotlin.math.hypot(dx, dy) > ViewConfiguration.get(context).scaledTouchSlop) {
                        dragging = true
                        v.isPressed = false
                    }
                    if (dragging) {
                        v.translationX = startTx + dx
                        v.translationY = startTy + dy
                        keepToggleOnScreen()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (dragging) {
                        // Where the finger left it (the last move may not have come through).
                        v.translationX = startTx + e.rawX - downX
                        v.translationY = startTy + e.rawY - downY
                        keepToggleOnScreen()
                        toggleOffsetX = v.translationX
                        toggleOffsetY = v.translationY
                        visualVersion++
                    } else {
                        v.performClick()
                    }
                }
                MotionEvent.ACTION_CANCEL -> v.isPressed = false
            }
            return true
        }
    }

    /** The folded bar's button stays whole on screen, clear of the status and navigation bars. */
    private fun keepToggleOnScreen() {
        val v = barToggle
        if (root.width == 0 || v.width == 0) return
        // Its place without any drag, from its layout: the bottom-right corner.
        val homeLeft = v.left.toFloat()
        val homeTop = v.top.toFloat()
        val margin = dp(8).toFloat()
        val minTop = statusBarHeight() + margin
        val maxTop = root.height - navBarHeight() - v.height - margin
        v.translationX = v.translationX.coerceIn(margin - homeLeft, root.width - v.width - margin - homeLeft)
        v.translationY = v.translationY.coerceIn(minTop - homeTop, maxTop - homeTop)
    }

    /**
     * The bar where a translation or a choice is shown: whole, sliding in ([animate]), or folded
     * into its small button in the corner when the user folded it (it stays folded until they
     * unfold it, through this translation and the modes switched to from it: see [barFolded]).
     */
    private fun revealBar(animate: Boolean = true) {
        visualVersion++
        if (barCollapsed) {
            bar.animate().cancel()
            bar.visibility = View.GONE
            barToggle.visibility = View.VISIBLE
            return
        }
        barToggle.visibility = View.GONE
        bar.visibility = View.VISIBLE
        if (animate) {
            bar.alpha = 0f
            bar.translationY = 24 * density
            bar.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(DecelerateInterpolator()).start()
        } else {
            bar.alpha = 1f
            bar.translationY = 0f
        }
    }

    /** No bar and no folded button (loading, an error, the list open). */
    private fun hideBar() {
        bar.visibility = View.GONE
        barToggle.visibility = View.GONE
    }

    /**
     * The three ways to show the translation side by side, as in Settings: a tap on another one
     * switches to it right here (see [onSwitchMode]), and it stays the choice for next time.
     */
    private fun buildModeSwitch(): View {
        val track = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(c.surface2, 18 * density)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            // The selected tab is raised: its shadow falls past its edges, into the padding.
            clipChildren = false
            clipToPadding = false
        }
        modeTabs.clear()
        for ((mode, label) in listOf(
            OverlayStyle.DISPLAY_COVER to "Ghi đè",
            OverlayStyle.DISPLAY_SELECT to "Tự chọn",
            OverlayStyle.DISPLAY_REGION to "Khoanh vùng",
        )) {
            val tab = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                isClickable = true
                setOnClickListener { if (mode != style.display) onSwitchMode?.invoke(mode) }
            }
            modeTabs += mode to tab
            track.addView(tab, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        updateModeTabs()
        return track
    }

    /** The tab of the mode in use stands out, like a segmented control's. */
    private fun updateModeTabs() {
        for ((mode, tab) in modeTabs) {
            val on = mode == style.display
            tab.typeface = if (on) fontBold else font
            tab.setTextColor(if (on) c.ink else c.ink2)
            tab.background = if (on) rounded(c.surface, 15 * density) else pressable(Color.TRANSPARENT, 15 * density)
            // A light lift, as the Settings' segmented control: a small, soft shadow.
            tab.elevation = if (on) 1f * density else 0f
            tab.outlineSpotShadowColor = 0x40000000
            tab.outlineAmbientShadowColor = 0x26000000
            tab.isSelected = on
            tab.contentDescription = if (on) "${tab.text}, đang dùng" else "Chuyển sang ${tab.text}"
        }
    }

    /** A round 40 dp button holding one of the Halo stroke icons (20 dp), [rotation] turned. */
    private fun roundIconButton(icon: Int, rotation: Float = 0f, description: String, onClick: () -> Unit): ImageView =
        ImageView(context).apply {
            setImageDrawable(context.getDrawable(icon)?.mutate()?.apply { setTint(c.ink) })
            this.rotation = rotation
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = pressable(c.surface2, 20 * density)
            contentDescription = description
            isClickable = true
            setOnClickListener { onClick() }
        }

    private fun pillButton(text: String, accent: Boolean = false, round: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            this.text = text
            typeface = fontBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (round) 16f else 13f)
            setTextColor(if (accent) c.onAccent else c.ink)
            gravity = Gravity.CENTER
            background = pressable(if (accent) c.accent else c.surface2, 20 * density)
            minHeight = dp(40)
            minWidth = dp(40)
            setPadding(if (round) 0 else dp(12), 0, if (round) 0 else dp(12), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginStart = dp(6) }
            isClickable = true
            setOnClickListener { onClick() }
        }

    // ---- Card ------------------------------------------------------------------------------------

    /** One translation in a card under (or over) its piece of text, with its original and Copy. */
    private fun showCard(item: Item, pairs: List<Pair<String, String>>? = null) {
        visualVersion++
        card?.let { root.removeView(it) }
        status.visibility = View.GONE
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(c.surface, 20 * density)
            elevation = 12 * density
            setPadding(dp(18), dp(14), dp(10), dp(10))
            isClickable = true
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, dp(8), 0)
        }
        // Several pieces: each translation over its original.
        val shown = pairs?.takeIf { it.size > 1 } ?: listOf(item.translation to item.block.text)
        shown.forEachIndexed { i, (translation, original) ->
            texts.addView(
                TextView(context).apply {
                    text = translation
                    typeface = font
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setTextColor(c.ink)
                    setTextIsSelectable(true)
                    setLineSpacing(0f, 1.1f)
                    if (i > 0) setPadding(0, dp(14), 0, 0)
                },
            )
            texts.addView(
                TextView(context).apply {
                    text = original
                    typeface = font
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(c.ink2)
                    setTextIsSelectable(true)
                    setPadding(0, dp(if (shown.size > 1) 4 else 8), 0, 0)
                },
            )
        }
        val scroll = ScrollView(context).apply { addView(texts) }
        val maxText = (context.resources.displayMetrics.heightPixels * 0.34f).roundToInt()
        val holder = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxText, MeasureSpec.AT_MOST))
            }
        }
        holder.addView(scroll)
        view.addView(holder)
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        buttons.addView(pillButton("Sao chép") { copy(item.translation) })
        buttons.addView(pillButton("Đóng") { hideCard() })
        view.addView(buttons, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        // Under the piece if it fits there, over it otherwise, always clear of the bars.
        val screenW = context.resources.displayMetrics.widthPixels
        // The window's own height (the whole screen), not the app area's.
        val screenH = root.height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
        val side = dp(12)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(screenW - 2 * side, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(screenH, View.MeasureSpec.AT_MOST),
        )
        val h = view.measuredHeight
        val gap = dp(10)
        val topLimit = statusBarHeight() + dp(8)
        val bottomLimit = if (bar.visibility == View.VISIBLE && bar.height > 0) bar.top - dp(8) else screenH - navBarHeight() - dp(8)
        val r = item.block.bounds
        val below = r.bottom + gap
        val above = r.top - gap - h
        val top = when {
            below + h <= bottomLimit -> below
            above >= topLimit -> above
            else -> (bottomLimit - h).coerceAtLeast(topLimit)
        }
        root.addView(
            view,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
                leftMargin = side
                rightMargin = side
                topMargin = top
            },
        )
        view.alpha = 0f
        view.scaleX = 0.96f
        view.scaleY = 0.96f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(DecelerateInterpolator()).start()
        card = view
    }

    /** Closes the card; a choice still on screen gets its "Dịch" bubble back ([restoreTooltip]). */
    private fun hideCard(restoreTooltip: Boolean = true) {
        visualVersion++
        card?.let { root.removeView(it) }
        card = null
        if (restoreTooltip && choosing && blocksView.hasSelection()) showTooltip()
    }

    // ---- Panel -----------------------------------------------------------------------------------

    /** Closes the review sheet; a choice still on screen gets its bubble back ([restoreTooltip]). */
    private fun hideList(restoreTooltip: Boolean = true) {
        visualVersion++
        panel?.let { root.removeView(it) }
        panel = null
        revealBar(animate = false)
        if (restoreTooltip && choosing && card == null && blocksView.hasSelection()) showTooltip()
    }

    private fun copy(text: String) {
        if (text.isEmpty()) return
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Bản dịch", text))
        // Android 13+ confirms copies itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Đã sao chép bản dịch", Toast.LENGTH_SHORT).show()
    }

    // ---- The boxes -------------------------------------------------------------------------------

    /** Draws the translation boxes (or, while loading, the pieces found) at their screen positions. */
    @SuppressLint("ViewConstructor")
    private inner class BlocksView(context: Context) : View(context) {
        var pending: List<ScreenBlock> = emptyList()
            set(value) { field = value; invalidate() }
        var items: List<Item> = emptyList()
            set(value) { field = value; laidOut = false; invalidate() }
        var allOriginal = false
            set(value) { field = value; invalidate() }

        private var laidOut = false
        private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font }
        private val origin = IntArray(2)
        private val rectF = RectF()
        private var pulse = 0f
        private var pulseAnim: ValueAnimator? = null

        private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                val hit = itemAt(e.x, e.y)
                when {
                    hit == null && card != null -> hideCard()
                    hit == null -> if (panel != null) hideList() else close()
                    else -> {
                        hit.showOriginal = !hit.showOriginal
                        invalidate()
                    }
                }
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                itemAt(e.x, e.y)?.let { copy(it.translation) }
            }
        })

        fun startPulse() {
            pulseAnim?.cancel()
            pulseAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
                start()
            }
        }

        fun stopPulse() {
            pulseAnim?.cancel()
            pulseAnim = null
        }

        private fun itemAt(x: Float, y: Float): Item? {
            getLocationOnScreen(origin)
            val sx = x + origin[0]
            val sy = y + origin[1]
            return items.lastOrNull { it.box.contains(sx, sy) }
        }

        private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // The review sheet ("Xem & sửa") is open: a touch beside it does nothing (the choice
            // under it stays); only its own buttons or Back close it.
            if (panel != null) return true
            if (choosing) {
                chooseTouch(event)
                return true
            }
            return gestures.onTouchEvent(event)
        }

        // ---- Choosing what to translate ("Chọn để dịch") ----

        /** Words from [anchor]: [selFrom]..[selTo] in reading order; or, in [rectMode], those in [selRect]. */
        private var anchor = -1
        private var selFrom = -1
        private var selTo = -1
        private var rectMode = false
        private val selRect = RectF()
        private var downX = 0f
        private var downY = 0f
        private var moved = false
        private var hadChoice = false
        /** "Tự chọn": the finger went down off the text (a tap there drops the choice). */
        private var offText = false

        fun clearSelection() {
            selFrom = -1
            selTo = -1
            rectMode = false
            selRect.setEmpty()
            invalidate()
        }

        fun hasSelection() = selectedWords().isNotEmpty()

        fun selectAll() {
            if (words.isEmpty()) return
            rectMode = false
            selFrom = 0
            selTo = words.lastIndex
            invalidate()
        }

        fun selectedWords(): List<ScreenReader.Word> = when {
            rectMode -> words.filter { selRect.contains(it.bounds.exactCenterX(), it.bounds.exactCenterY()) }
            selFrom >= 0 && selTo < words.size -> words.subList(selFrom, selTo + 1)
            else -> emptyList()
        }

        /** The handle being dragged: [HANDLE_START], [HANDLE_END], corners of the region, or 0. */
        private var grip = 0
        /** Finger to the point the handle stands for (the handle sits below the text). */
        private var gripDx = 0f
        private var gripDy = 0f
        private val handlePath = android.graphics.Path()

        /** The line a point is on (its band, a little taller), or -1 between lines and off the text. */
        private fun lineAt(y: Float, x: Float): Int {
            val slack = 10 * density
            return words.indices.firstOrNull { i ->
                val b = words[i].bounds
                y >= b.top - slack && y <= b.bottom + slack && x >= lineLeft(words[i].line) - slack && x <= lineRight(words[i].line) + slack
            }?.let { words[it].line } ?: -1
        }

        private fun lineLeft(line: Int) = words.filter { it.line == line }.minOf { it.bounds.left }.toFloat()
        private fun lineRight(line: Int) = words.filter { it.line == line }.maxOf { it.bounds.right }.toFloat()

        /**
         * The word nearest a point: on the line nearest it (vertically), the word nearest it
         * there. So a finger between two lines or past a line's end still picks something sensible.
         */
        private fun nearestWord(x: Float, y: Float): Int {
            if (words.isEmpty()) return -1
            var bestLine = -1
            var bestDy = Float.MAX_VALUE
            for (w in words) {
                val b = w.bounds
                val dy = if (y < b.top) b.top - y else if (y > b.bottom) y - b.bottom else 0f
                if (dy < bestDy) {
                    bestDy = dy
                    bestLine = w.line
                }
            }
            var best = -1
            var bestDx = Float.MAX_VALUE
            words.forEachIndexed { i, w ->
                if (w.line != bestLine) return@forEachIndexed
                val b = w.bounds
                val dx = if (x < b.left) b.left - x else if (x > b.right) x - b.right else 0f
                if (dx < bestDx) {
                    bestDx = dx
                    best = i
                }
            }
            return best
        }

        /** Where the start and end handles point: the bottom-left of the first word, the bottom-right of the last. */
        private fun startPoint(): PointF? = words.getOrNull(selFrom)?.let { PointF(it.bounds.left.toFloat(), it.bounds.bottom.toFloat()) }
        private fun endPoint(): PointF? = words.getOrNull(selTo)?.let { PointF(it.bounds.right.toFloat(), it.bounds.bottom.toFloat()) }

        /** A handle's round part: below its point, to the left for the start, to the right for the end. */
        private fun handleCenter(p: PointF, start: Boolean): PointF {
            val r = HANDLE_DP * density
            return PointF(if (start) p.x - r else p.x + r, p.y + r)
        }

        private fun textHandles() = !rectMode && selFrom >= 0 && selTo < words.size

        /** Which handle (or region corner) a finger is on, if any. */
        private fun gripAt(x: Float, y: Float): Int {
            val reach = (HANDLE_DP + 14) * density
            if (textHandles()) {
                val sp = startPoint()
                val ep = endPoint()
                val sc = sp?.let { handleCenter(it, true) }
                val ec = ep?.let { handleCenter(it, false) }
                val ds = sc?.let { kotlin.math.hypot(x - it.x, y - it.y) } ?: Float.MAX_VALUE
                val de = ec?.let { kotlin.math.hypot(x - it.x, y - it.y) } ?: Float.MAX_VALUE
                if (min(ds, de) < reach) {
                    val (grabbed, point) = if (ds <= de) HANDLE_START to sp!! else HANDLE_END to ep!!
                    gripDx = point.x - x
                    gripDy = point.y - y
                    return grabbed
                }
            }
            if (rectMode && !selRect.isEmpty) {
                val corners = listOf(
                    (EDGE_LEFT or EDGE_TOP) to PointF(selRect.left, selRect.top),
                    (EDGE_RIGHT or EDGE_TOP) to PointF(selRect.right, selRect.top),
                    (EDGE_LEFT or EDGE_BOTTOM) to PointF(selRect.left, selRect.bottom),
                    (EDGE_RIGHT or EDGE_BOTTOM) to PointF(selRect.right, selRect.bottom),
                )
                val near = corners.minByOrNull { (_, p) -> kotlin.math.hypot(x - p.x, y - p.y) }!!
                if (kotlin.math.hypot(x - near.second.x, y - near.second.y) < reach) return near.first
            }
            return 0
        }

        private fun chooseTouch(e: MotionEvent) {
            getLocationOnScreen(origin)
            val x = e.x + origin[0]
            val y = e.y + origin[1]
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = x
                    downY = y
                    moved = false
                    // On a handle: the choice is adjusted, not started again.
                    grip = gripAt(x, y)
                    if (grip != 0) {
                        hideTooltip()
                        if (card != null) hideCard(restoreTooltip = false)
                        invalidate()
                        return
                    }
                    hadChoice = hasSelection() || card != null || tooltip != null
                    hideTooltip()
                    if (card != null) hideCard(restoreTooltip = false)
                    if (regions) {
                        // "Khoanh vùng": every drag draws a region, on text or not.
                        rectMode = true
                        selFrom = -1
                        selRect.set(x, y, x, y)
                    } else {
                        // "Tự chọn": every drag picks text, from the word nearest where it starts
                        // (on a line, between its characters, or off the text).
                        offText = lineAt(y, x) < 0
                        val i = nearestWord(x, y)
                        rectMode = false
                        anchor = i
                        selFrom = if (offText) -1 else i
                        selTo = if (offText) -1 else i
                    }
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!moved && kotlin.math.hypot(x - downX, y - downY) > ViewConfiguration.get(context).scaledTouchSlop) moved = true
                    if (!moved) return
                    when {
                        grip == HANDLE_START || grip == HANDLE_END -> {
                            val j = nearestWord(x + gripDx, y + gripDy)
                            if (j < 0) return
                            if (grip == HANDLE_START) {
                                if (j > selTo) {
                                    // Dragged past the other end: the handles swap, as Android's do.
                                    selFrom = selTo
                                    selTo = j
                                    grip = HANDLE_END
                                } else {
                                    selFrom = j
                                }
                            } else {
                                if (j < selFrom) {
                                    selTo = selFrom
                                    selFrom = j
                                    grip = HANDLE_START
                                } else {
                                    selTo = j
                                }
                            }
                        }
                        grip != 0 -> {
                            val minSide = MIN_REGION_DP * density
                            if (grip and EDGE_LEFT != 0) selRect.left = min(x, selRect.right - minSide)
                            if (grip and EDGE_RIGHT != 0) selRect.right = max(x, selRect.left + minSide)
                            if (grip and EDGE_TOP != 0) selRect.top = min(y, selRect.bottom - minSide)
                            if (grip and EDGE_BOTTOM != 0) selRect.bottom = max(y, selRect.top + minSide)
                        }
                        rectMode -> selRect.set(min(downX, x), min(downY, y), max(downX, x), max(downY, y))
                        else -> {
                            val j = nearestWord(x, y)
                            if (j >= 0) {
                                selFrom = min(anchor, j)
                                selTo = max(anchor, j)
                            }
                        }
                    }
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    val wasGrip = grip
                    grip = 0
                    if (wasGrip != 0) {
                        invalidate()
                        if (hasSelection()) showTooltip()
                        return
                    }
                    // A tap off the choice drops it; the mode stays on (only ✕ or Back closes it),
                    // ready for the next one.
                    if (!moved && (rectMode || offText)) {
                        clearSelection()
                        if (!hadChoice) setStatus(if (regions) "Kéo để khoanh vùng cần dịch" else "Kéo qua chữ để chọn đoạn cần dịch", spinner = false)
                        return
                    }
                    if (rectMode && selectedWords().isEmpty()) {
                        clearSelection()
                        setStatus("Không có chữ nào trong vùng này", spinner = false)
                        return
                    }
                    invalidate()
                    showTooltip()
                }
                MotionEvent.ACTION_CANCEL -> {
                    grip = 0
                    invalidate()
                }
            }
        }

        /** The lines found, faintly; the chosen words, clearly; the region; the handles. */
        private fun drawChoice(canvas: Canvas) {
            val chosenStyle = this@TranslateOverlay.style
            val color = if (chosenStyle.custom) chosenStyle.box or 0xFF000000.toInt() else c.accent
            val radius = 4 * density
            boxPaint.color = (color and 0x00FFFFFF) or (0x16 shl 24)
            for (r in wordLines) canvas.drawRoundRect(r, radius, radius, boxPaint)
            val chosen = selectedWords()
            if (chosen.isNotEmpty()) {
                boxPaint.color = (color and 0x00FFFFFF) or (0x5C shl 24)
                for (r in lineRects(chosen)) canvas.drawRoundRect(r, radius, radius, boxPaint)
            }
            if (rectMode && !selRect.isEmpty) {
                boxPaint.color = (color and 0x00FFFFFF) or (0x1F shl 24)
                canvas.drawRect(selRect, boxPaint)
                framePaint.color = Color.WHITE
                framePaint.strokeWidth = 4f * density
                canvas.drawRect(selRect, framePaint)
                framePaint.color = color
                framePaint.strokeWidth = 2f * density
                canvas.drawRect(selRect, framePaint)
                // Corners to adjust it, once it is drawn.
                if (moved || grip != 0 || tooltip != null) {
                    val r = 8f * density
                    for ((hx, hy) in listOf(selRect.left to selRect.top, selRect.right to selRect.top, selRect.left to selRect.bottom, selRect.right to selRect.bottom)) {
                        handlePaint.style = Paint.Style.FILL
                        handlePaint.color = Color.WHITE
                        canvas.drawCircle(hx, hy, r, handlePaint)
                        handlePaint.style = Paint.Style.STROKE
                        handlePaint.strokeWidth = 2.5f * density
                        handlePaint.color = color
                        canvas.drawCircle(hx, hy, r, handlePaint)
                    }
                }
            }
            if (textHandles()) {
                startPoint()?.let { drawHandle(canvas, it, start = true, color = color) }
                endPoint()?.let { drawHandle(canvas, it, start = false, color = color) }
            }
            keepGesturesOffHandles()
        }

        private var excluded: List<Rect> = emptyList()

        /**
         * The system's Back swipe starts at the screen's edges, where a line of text and its start
         * handle often are: the handles, and the edge beside the chosen lines, are kept for
         * dragging (Android allows 200 dp of such room per edge).
         */
        private fun keepGesturesOffHandles() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            val rects = ArrayList<Rect>()
            val pad = (HANDLE_DP + 16) * density
            fun keep(cx: Float, cy: Float) {
                rects += Rect((cx - pad - origin[0]).toInt(), (cy - pad - origin[1]).toInt(), (cx + pad - origin[0]).toInt(), (cy + pad - origin[1]).toInt())
            }
            if (textHandles()) {
                startPoint()?.let { p -> handleCenter(p, true).let { keep(it.x, it.y) } }
                endPoint()?.let { p -> handleCenter(p, false).let { keep(it.x, it.y) } }
                // The edge strips beside the chosen lines, as far as the allowance goes.
                val edge = (EDGE_KEEP_DP * density).toInt()
                val budget = (190 * density).toInt()
                var used = 0
                for (r in lineRects(selectedWords())) {
                    val h = r.height().toInt()
                    if (used + h > budget) break
                    used += h
                    val top = (r.top - origin[1]).toInt()
                    rects += Rect(0, top, edge, top + h)
                    rects += Rect(width - edge, top, width, top + h)
                }
            } else if (rectMode && !selRect.isEmpty) {
                for ((x, y) in listOf(selRect.left to selRect.top, selRect.right to selRect.top, selRect.left to selRect.bottom, selRect.right to selRect.bottom)) keep(x, y)
            }
            if (rects == excluded) return
            excluded = rects
            systemGestureExclusionRects = rects
        }

        /** Android's text handle: a drop whose point touches the chosen text's corner. */
        private fun drawHandle(canvas: Canvas, p: PointF, start: Boolean, color: Int) {
            val r = HANDLE_DP * density
            val center = handleCenter(p, start)
            handlePath.reset()
            handlePath.addCircle(center.x, center.y, r, android.graphics.Path.Direction.CW)
            // The square corner towards the text: left handle points up-right, right handle up-left.
            if (start) handlePath.addRect(center.x, p.y, p.x, center.y, android.graphics.Path.Direction.CW)
            else handlePath.addRect(p.x, p.y, center.x, center.y, android.graphics.Path.Direction.CW)
            handlePaint.style = Paint.Style.FILL
            handlePaint.color = 0x33000000
            canvas.save()
            canvas.translate(0f, 1.5f * density)
            canvas.drawPath(handlePath, handlePaint)
            canvas.restore()
            handlePaint.color = color
            canvas.drawPath(handlePath, handlePaint)
        }

        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            // Every redraw is a change in what the overlay shows.
            visualVersion++
            getLocationOnScreen(origin)
            canvas.save()
            canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
            if (pending.isNotEmpty()) {
                pulsePaint.color = c.accent
                pulsePaint.alpha = (0x22 + 0x30 * pulse).roundToInt()
                for (b in pending) {
                    rectF.set(b.bounds)
                    canvas.drawRoundRect(rectF, 6 * density, 6 * density, pulsePaint)
                }
            }
            if (choosing) {
                drawChoice(canvas)
                canvas.restore()
                return
            }
            if (!laidOut && items.isNotEmpty()) layoutItems()
            if (!allOriginal) {
                for (item in items) {
                    if (item.showOriginal) continue
                    val layout = item.layout ?: continue
                    boxPaint.color = item.bg
                    canvas.drawRoundRect(item.box, BOX_RADIUS * density, BOX_RADIUS * density, boxPaint)
                    textPaint.color = item.fg
                    canvas.save()
                    val pad = BOX_PAD * density
                    val dy = ((item.box.height() - 2 * pad - layout.height) / 2f).coerceAtLeast(0f)
                    canvas.translate(item.box.left + pad, item.box.top + pad + dy)
                    layout.paint.color = item.fg
                    layout.draw(canvas)
                    canvas.restore()
                }
            }
            canvas.restore()
        }

        /** Fits every translation into its block: shrinks the text, then grows the box downwards if need be. */
        private fun layoutItems() {
            val screenBottom = context.resources.displayMetrics.heightPixels.toFloat()
            val screenRight = context.resources.displayMetrics.widthPixels.toFloat()
            val pad = BOX_PAD * density
            val minSize = MIN_TEXT_SP * density * context.resources.configuration.fontScale.coerceAtMost(1.3f)
            val maxSize = MAX_TEXT_SP * density
            for (item in items) {
                val b = item.block.bounds
                item.box.set(b)
                item.box.inset(-pad / 2f, -pad / 2f)
                val lines = item.block.lines
                // Start at the original's size: a recognised line's box hugs its letters, so its
                // height is about the text size; an app's box has padding round its text.
                var size = if (lines > 0) b.height().toFloat() / lines * 0.92f else min(b.height() * 0.72f, 17 * density)
                size = size.coerceIn(minSize, maxSize)
                // One line of text in a narrow box (a table cell, a short label) whose translation is
                // longer: the box widens to the right, up to the screen's edge or the next box on the
                // same line, rather than breaking the translation into a column of syllables.
                val oneLine = if (lines > 0) lines == 1 else b.height() < size * 1.8f
                if (oneLine) {
                    val needed = TextPaint(textPaint).apply { textSize = size }.measureText(item.translation) + 2 * pad
                    val next = items.filter { o ->
                        o !== item && o.block.bounds.left >= b.right - pad &&
                            minOf(o.block.bounds.bottom, b.bottom) - maxOf(o.block.bounds.top, b.top) > 0
                    }.minOfOrNull { it.block.bounds.left.toFloat() - pad }
                    val limit = min(screenRight - EDGE_MARGIN * density, next ?: Float.MAX_VALUE)
                    if (needed > item.box.width()) item.box.right = min(limit, max(item.box.right, item.box.left + needed))
                }
                val width = (item.box.width() - 2 * pad).roundToInt().coerceAtLeast(1)
                // Recognised lines also own the gap above and below their letters, which a line of
                // text needs: that much room is there, rather than a reason to shrink the text.
                val height = max(item.box.height() - 2 * pad, if (lines > 0) lines * size * 1.3f else 0f)
                val align = Layout.Alignment.ALIGN_NORMAL
                var layout = makeLayout(item.translation, size, width, align)
                while (layout.height > height && size > minSize) {
                    size = max(minSize, size - max(0.5f * density, size * 0.07f))
                    layout = makeLayout(item.translation, size, width, align)
                }
                val need = layout.height + 2 * pad
                if (need > item.box.height()) {
                    if (lines > 0) {
                        // Around the recognised lines, as the original's line spacing was.
                        val grow = (need - item.box.height()) / 2f
                        item.box.top -= grow
                        item.box.bottom += grow
                    } else {
                        item.box.bottom = min(screenBottom, item.box.top + need)
                    }
                }
                item.layout = layout
            }
            laidOut = true
        }

        private fun makeLayout(text: String, size: Float, width: Int, align: Layout.Alignment): StaticLayout {
            val paint = TextPaint(textPaint).apply { textSize = size }
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(align)
                .setLineSpacing(0f, 1f)
                .setIncludePad(false)
                .build()
        }
    }

    /** A floating action mode for the review field's selection: the menu as a row of pills over it. */
    private inner class SelectionBar(
        private val target: View,
        private val callback: android.view.ActionMode.Callback,
    ) : android.view.ActionMode() {
        private val menu: android.view.Menu = android.widget.PopupMenu(context, target).menu
        private var bar: LinearLayout? = null
        private var title: CharSequence? = null
        private var subtitle: CharSequence? = null
        private var custom: View? = null

        init {
            setType(TYPE_FLOATING)
        }

        fun start(): Boolean {
            if (!callback.onCreateActionMode(this, menu)) return false
            callback.onPrepareActionMode(this, menu)
            show()
            return true
        }

        /** Which page of items the bar shows (three per page, as phones do). */
        private var page = 0

        /**
         * Android's own text toolbar, as phones show it: one row of up to three items as plain
         * words; an arrow on the right pages on to the next ones, an arrow on the left back. Over
         * the selection, centred on it, kept on screen.
         */
        private fun show() {
            bar?.let { root.removeView(it) }
            val items = (0 until menu.size()).map { menu.getItem(it) }.filter { it.isVisible && !it.title.isNullOrBlank() }
            if (items.isEmpty()) {
                bar = null
                return
            }
            val pages = (items.size + MAX_TOOLBAR_ITEMS - 1) / MAX_TOOLBAR_ITEMS
            page = page.coerceIn(0, pages - 1)
            val shown = items.drop(page * MAX_TOOLBAR_ITEMS).take(MAX_TOOLBAR_ITEMS)
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(c.surface, 10 * density)
                // Above the review sheet (12 dp): a lower view would be drawn under it.
                elevation = 16 * density
                clipToOutline = true
            }
            if (page > 0) {
                box.addView(toolbarArrow(next = false) { page--; show() }, LinearLayout.LayoutParams(dp(44), dp(44)))
            }
            for (item in shown) {
                box.addView(toolbarButton(item.title.toString()) { callback.onActionItemClicked(this, item) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
            }
            if (page < pages - 1) {
                box.addView(toolbarArrow(next = true) { page++; show() }, LinearLayout.LayoutParams(dp(44), dp(44)))
            }
            // Over the selection, in screen coordinates, kept on screen.
            val content = Rect(0, 0, target.width, target.height)
            (callback as? android.view.ActionMode.Callback2)?.onGetContentRect(this, target, content)
            val at = IntArray(2)
            target.getLocationOnScreen(at)
            box.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val screenW = root.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
            val left = (at[0] + content.centerX() - box.measuredWidth / 2).coerceIn(dp(8), max(dp(8), screenW - box.measuredWidth - dp(8)))
            val above = at[1] + content.top - box.measuredHeight - dp(8)
            val top = if (above > statusBarHeight()) above else at[1] + content.bottom + dp(32)
            root.addView(
                box,
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
                    leftMargin = left
                    topMargin = top
                },
            )
            bar = box
        }

        /**
         * A word of the toolbar: plain text, a ripple when pressed. In the system's
         * font, as the phone's own toolbar: the app's font leaves room above for Vietnamese
         * accents, which sits words without them visibly low in a bar this thin.
         */
        private fun toolbarButton(text: String, onClick: () -> Unit) =
            TextView(context).apply {
                this.text = text
                typeface = Typeface.DEFAULT
                includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setTextColor(c.ink)
                maxLines = 1
                gravity = Gravity.CENTER
                setPadding(dp(14), 0, dp(14), 0)
                background = pressable(Color.TRANSPARENT, 0f)
                contentDescription = text
                isClickable = true
                setOnClickListener { onClick() }
            }

        /** The toolbar's arrow to the next page of items ([next]) or back: a drawn chevron, centred. */
        private fun toolbarArrow(next: Boolean, onClick: () -> Unit) =
            ImageView(context).apply {
                setImageDrawable(context.getDrawable(R.drawable.ic_halo_chevron)?.mutate()?.apply { setTint(c.ink) })
                rotation = if (next) 0f else 180f
                scaleType = ImageView.ScaleType.FIT_CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = pressable(Color.TRANSPARENT, 0f)
                contentDescription = if (next) "Thêm lựa chọn" else "Quay lại"
                isClickable = true
                setOnClickListener { onClick() }
            }

        override fun invalidate() {
            callback.onPrepareActionMode(this, menu)
            show()
        }

        override fun invalidateContentRect() = show()

        override fun finish() {
            bar?.let { root.removeView(it) }
            bar = null
            callback.onDestroyActionMode(this)
        }

        override fun setTitle(title: CharSequence?) { this.title = title }
        override fun setTitle(resId: Int) { title = context.getString(resId) }
        override fun setSubtitle(subtitle: CharSequence?) { this.subtitle = subtitle }
        override fun setSubtitle(resId: Int) { subtitle = context.getString(resId) }
        override fun getTitle(): CharSequence? = title
        override fun getSubtitle(): CharSequence? = subtitle
        override fun setCustomView(view: View?) { custom = view }
        override fun getCustomView(): View? = custom
        override fun getMenu(): android.view.Menu = menu
        override fun getMenuInflater(): android.view.MenuInflater = android.view.MenuInflater(context)
    }

    /** The overlay's root: Back closes (the list first), and so does losing focus. */
    @SuppressLint("ViewConstructor")
    private inner class Root(context: Context) : FrameLayout(context) {
        /**
         * Text selection in the review field: Android shows its handles and its Cut / Copy /
         * Paste bar only through an action mode, which an overlay (no activity) does not have.
         * This one gives it: the system's own items, in a small bar over the selection.
         */
        override fun startActionModeForChild(originalView: View, callback: android.view.ActionMode.Callback, type: Int): android.view.ActionMode? {
            if (type != android.view.ActionMode.TYPE_FLOATING) return null
            val mode = SelectionBar(originalView, callback)
            return if (mode.start()) mode else null
        }

        override fun startActionModeForChild(originalView: View, callback: android.view.ActionMode.Callback): android.view.ActionMode? = null
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) {
                    when {
                        card != null -> hideCard()
                        tooltip != null || blocksView.hasSelection() -> {
                            hideTooltip()
                            blocksView.clearSelection()
                        }
                        panel != null -> hideList()
                        else -> close()
                    }
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
            super.onWindowFocusChanged(hasWindowFocus)
            if (hasWindowFocus) hadFocus = true else if (hadFocus) post { close() }
        }
    }

    // ---- Helpers ---------------------------------------------------------------------------------

    /**
     * The colour behind [r] (the median of a ring just outside it) and the text's colour (the pixel
     * inside it that differs most from that, if it stands out enough; else black or white).
     */
    private fun sampleColors(shot: Bitmap?, r: Rect): Pair<Int, Int> {
        if (shot == null) return c.fallbackBox to c.ink
        val w = shot.width
        val h = shot.height
        fun px(x: Int, y: Int) = shot.getPixel(x.coerceIn(0, w - 1), y.coerceIn(0, h - 1))
        val ring = ArrayList<Int>()
        val o = 2
        val stepX = max(1, r.width() / 24)
        val stepY = max(1, r.height() / 8)
        for (x in r.left..r.right step stepX) { ring += px(x, r.top - o); ring += px(x, r.bottom + o) }
        for (y in r.top..r.bottom step stepY) { ring += px(r.left - o, y); ring += px(r.right + o, y) }
        fun median(shift: Int) = ring.map { it shr shift and 0xFF }.sorted()[ring.size / 2]
        val bg = Color.rgb(median(16), median(8), median(0))
        var best = bg
        var bestDistance = 0
        val gx = max(1, r.width() / 20)
        val gy = max(1, r.height() / 8)
        for (y in r.top + gy / 2 until r.bottom step gy) {
            for (x in r.left + gx / 2 until r.right step gx) {
                val p = px(x, y)
                val d = kotlin.math.abs(Color.red(p) - Color.red(bg)) + kotlin.math.abs(Color.green(p) - Color.green(bg)) + kotlin.math.abs(Color.blue(p) - Color.blue(bg))
                if (d > bestDistance) { bestDistance = d; best = p }
            }
        }
        val readable = contrast(best, bg) >= 3.0
        val fg = if (readable) best or 0xFF000000.toInt() else if (Color.luminance(bg) > 0.45f) 0xFF12141A.toInt() else Color.WHITE
        return bg to fg
    }

    /** The same text but for spacing and letter case. */
    private fun sameText(a: String, b: String): Boolean {
        fun norm(s: String) = s.filterNot { it.isWhitespace() }.lowercase()
        return norm(a) == norm(b)
    }

    private fun contrast(a: Int, b: Int): Double {
        val la = Color.luminance(a) + 0.05
        val lb = Color.luminance(b) + 0.05
        return max(la, lb) / min(la, lb)
    }

    private fun rounded(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }

    private fun pressable(color: Int, radius: Float) = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(c.ripple), rounded(color, radius), rounded(Color.BLACK, radius),
    )

    private fun dp(v: Int) = (v * density).roundToInt()

    private fun statusBarHeight(): Int = systemDimen("status_bar_height")
    private fun navBarHeight(): Int = systemDimen("navigation_bar_height")

    @SuppressLint("DiscouragedApi", "InternalInsetResource")
    private fun systemDimen(name: String): Int {
        val id = context.resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    private class Palette(
        val surface: Int, val surface2: Int, val ink: Int, val ink2: Int, val line: Int,
        val accent: Int, val onAccent: Int, val danger: Int, val ripple: Int,
        /** Box colour when there is no screenshot to sample (Android 10 and older). */
        val fallbackBox: Int,
    )

    private companion object {
        /** Where the user dragged the folded bar's button, from its corner (px), for the next ones too. */
        var toggleOffsetX = 0f
        var toggleOffsetY = 0f

        const val BOX_RADIUS = 4f
        const val BOX_PAD = 2f
        /** A box widened for its translation stops this far from the screen's edge. */
        const val EDGE_MARGIN = 6f
        const val MIN_TEXT_SP = 8.5f
        const val MAX_TEXT_SP = 30f
        /** "Khoanh vùng": the smallest region its corners can be dragged to (dp). */
        const val MIN_REGION_DP = 28f
        const val EDGE_LEFT = 1
        const val EDGE_TOP = 2
        const val EDGE_RIGHT = 4
        const val EDGE_BOTTOM = 8
        /** "Tự chọn": the text handles (their round part's radius, dp) and which one is held. */
        const val HANDLE_DP = 11f
        /** Items the text toolbar shows before its arrow, as phones do. */
        const val MAX_TOOLBAR_ITEMS = 3
        /** Width of the edge strip kept from the Back swipe beside chosen lines. */
        const val EDGE_KEEP_DP = 32f
        const val HANDLE_START = 101
        const val HANDLE_END = 102
        /** How long the "Tự chọn" / "Khoanh vùng" hint stays. */
        const val HINT_MS = 2600L

        // The Settings' "Halo" colours, so the overlay reads as part of the app.
        val LIGHT = Palette(
            surface = 0xFFFFFFFF.toInt(), surface2 = 0xFFEBEDF2.toInt(), ink = 0xFF12141A.toInt(), ink2 = 0xFF545B6B.toInt(),
            line = 0xFFDDE0E8.toInt(), accent = 0xFF2F45D1.toInt(), onAccent = 0xFFFFFFFF.toInt(), danger = 0xFFC4302B.toInt(),
            ripple = 0x1F12141A, fallbackBox = 0xF2FFFFFF.toInt(),
        )
        val DARK = Palette(
            surface = 0xFF181B22.toInt(), surface2 = 0xFF232731.toInt(), ink = 0xFFEEF0F5.toInt(), ink2 = 0xFFA3A9B8.toInt(),
            line = 0xFF2E333E.toInt(), accent = 0xFF9AA8FF.toInt(), onAccent = 0xFF10163F.toInt(), danger = 0xFFFF8A80.toInt(),
            ripple = 0x29FFFFFF, fallbackBox = 0xF2181B22.toInt(),
        )
    }
}

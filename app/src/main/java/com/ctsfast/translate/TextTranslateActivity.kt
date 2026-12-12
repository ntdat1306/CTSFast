// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ctsfast.R
import com.ctsfast.settings.Appearance
import com.ctsfast.settings.Halo
import com.ctsfast.settings.HaloSelect
import com.ctsfast.settings.HaloTheme
import com.ctsfast.settings.SelectOption
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import com.ctsfast.settings.SheetStyle
import com.ctsfast.settings.providerIcon
import com.ctsfast.settings.sheetStyle
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "Dịch câu" sheet ([TextTranslate]), over the app in use, so a sentence is translated and
 * copied without leaving that app. Its window is the sheet, a plain pane at
 * the bottom of the screen over the app.
 * Back, a swipe down or a touch beside it closes it; what was typed is kept for next time.
 */
class TextTranslateActivity : ComponentActivity() {
    /** Text handed over by another app (selected there, then "Dịch câu"): translated at once. A new one each time. */
    private var given by mutableStateOf<Pair<Int, String>?>(null)
    private var givenCount = 0

    /** The window's background: the sheet's pane. */
    private val pane = GradientDrawable()

    /** How far the sheet is pulled down by a finger. */
    private var pulled = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.sheet_in, 0)
        if (savedInstanceState == null) take(intent)
        setContent {
            HaloTheme(sheet = true) {
                TextTranslateSheet(given, bottom = bottomRoom(), onClose = ::finish, onPull = ::pull, onLetGo = ::letGo)
            }
        }
        // After the content: the window's frame (its decor) exists by then.
        setUpWindow()
    }

    /**
     * A bottom sheet as Android's own: the screen's full width, against its bottom edge, behind
     * the navigation bar, its top corners round. The window's background rounds all four of its
     * corners alike, so the window reaches below the screen by its corners' radius: the bottom
     * ones are off the screen.
     */
    private fun setUpWindow() {
        val density = resources.displayMetrics.density
        val corner = (CORNER_DP * density).roundToInt()
        window.setGravity(Gravity.BOTTOM)
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT)
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        window.attributes = window.attributes.apply {
            y = -corner
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Above the keyboard when it is up; over the navigation bar, not above it.
                fitInsetsTypes = WindowInsets.Type.statusBars() or WindowInsets.Type.ime()
            }
        }
        pane.cornerRadius = corner.toFloat()
        window.setBackgroundDrawable(pane)
        paintPane()
    }

    private fun paintPane() {
        Appearance.ensureLoaded(this)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        pane.setColor(sheetStyle(Appearance.palette, Appearance.isDark(systemDark)).pane.toArgb())
    }

    /**
     * The room the content leaves at the bottom: the part of the window below the screen, and the
     * navigation bar it lies behind.
     */
    private fun bottomRoom(): Dp {
        val density = resources.displayMetrics.density
        val bar = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.windowInsets
                .getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout()).bottom
        } else {
            @SuppressLint("DiscouragedApi", "InternalInsetResource")
            val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
            if (id != 0) resources.getDimensionPixelSize(id) else 0
        }
        return (CORNER_DP + bar / density).dp
    }

    /** The sheet follows a finger pulling it down. */
    private fun pull(dy: Float) {
        pulled = (pulled + dy).coerceAtLeast(0f)
        window.decorView.translationY = pulled
    }

    /** Let go: far or fast enough, the sheet goes; otherwise it springs back. */
    private fun letGo(velocity: Float) {
        val height = window.decorView.height.coerceAtLeast(1)
        if (pulled > height * 0.25f || (velocity > FLING && pulled > 0f)) {
            finish()
        } else {
            window.decorView.animate().translationY(0f).setDuration(180).start()
            pulled = 0f
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, R.anim.sheet_out)
    }

    private fun take(intent: Intent?) {
        val text = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) given = ++givenCount to text.take(MAX_GIVEN)
    }

    private companion object {
        /** A selection longer than this is cut: a sentence or a message is meant, not a page. */
        const val MAX_GIVEN = 4000
        /** The sheet's top corners, as Material 3's bottom sheets. */
        const val CORNER_DP = 28f
        /** A swipe down this fast (px/s) closes the sheet, however short. */
        const val FLING = 1500f
    }
}

/** The sheet's corners, as the window's (see [TextTranslateActivity]). */
private val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

@Composable
private fun TextTranslateSheet(
    given: Pair<Int, String>?,
    /** Kept clear below the content: the window's part off the screen and the navigation bar. */
    bottom: Dp,
    onClose: () -> Unit,
    onPull: (Float) -> Unit,
    onLetGo: (Float) -> Unit,
) {
    val context = LocalContext.current
    val c = Halo.colors
    val sheet = sheetStyle(Appearance.palette, Halo.dark)
    val scope = rememberCoroutineScope()
    val engine = remember { TranslateEngine() }
    // "Ghi nhớ câu cần dịch" off: every opening starts empty, the last text and translation forgotten.
    // Once per opening (saved across a rotation, which must not lose what is being typed).
    rememberSaveable {
        if (!TranslateSettings.remembersText(context)) {
            TextTranslate.lastText = ""
            TextTranslate.lastResult = ""
        }
        true
    }
    var text by remember { mutableStateOf(TextTranslate.lastText) }
    var result by remember { mutableStateOf(TextTranslate.lastResult) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    // "Đã sao chép" says so for a moment, then the button is "Sao chép" again, to copy once more.
    LaunchedEffect(copied) {
        if (copied) {
            delay(2_000)
            copied = false
        }
    }
    var target by remember { mutableStateOf(TranslateSettings.textTarget(context)) }
    val contexts = remember { TranslateSettings.contexts(context) }
    var picked by remember { mutableStateOf(TranslateSettings.pickedContext(context)) }
    val focus = LocalFocusManager.current
    val settings = remember { TranslateSettings.load(context) }
    val ready = TranslateSettings.configured(settings.provider)

    fun openSettings(page: SettingsPage = SettingsPage.AI_PROVIDER) {
        runCatching { context.startActivity(SettingsActivity.intent(context, page)) }
        onClose()
    }

    fun run() {
        val asked = text.trim()
        if (asked.isEmpty() || busy) return
        // The keyboard goes away, so the translation is in view.
        focus.clearFocus()
        busy = true
        error = null
        copied = false
        scope.launch {
            val out = withContext(Dispatchers.IO) {
                runCatching { TextTranslate.translate(engine, asked, settings.provider, target, picked) }
            }
            busy = false
            out.onSuccess {
                result = it
                TextTranslate.lastText = asked
                TextTranslate.lastResult = it
            }.onFailure {
                error = (it as? TranslateException)?.userMessage ?: "Không dịch được: ${it.message.orEmpty()}"
            }
        }
    }

    /** A language picked from the list: what is on the sheet follows it. */
    fun pickTarget(code: String) {
        if (code == target.code) return
        target = TextTranslate.targetByCode(code)
        TranslateSettings.setTextTarget(context, code)
        if (result.isNotEmpty()) run()
    }

    fun paste() {
        val pasted = clipboardText(context)
        if (pasted.isEmpty()) {
            Toast.makeText(context, "Chưa có chữ nào được sao chép", Toast.LENGTH_SHORT).show()
        } else {
            text = pasted
            TextTranslate.lastText = pasted
            error = null
        }
    }

    LaunchedEffect(given) {
        if (given != null) {
            text = given.second
            result = ""
            run()
        }
    }

    // The common type scale of Android (Material 3) and iOS, not the settings' larger one.
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, shapes = MaterialTheme.shapes, typography = sheetTypography(MaterialTheme.typography, Appearance.textSize.scale)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(SheetShape)
                // A hairline along the top, fading down the sides: the sheet's other edges are the screen's.
                .border(1.2.dp, Brush.verticalGradient(listOf(sheet.rim, Color.Transparent), endY = with(LocalDensity.current) { 72.dp.toPx() }), SheetShape)
                // A touch on the sheet itself, outside its fields and buttons, puts the keyboard away.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { focus.clearFocus() }
                .padding(bottom = bottom)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // The grabber and the title: pulled down, the sheet follows and goes.
            Column(
                Modifier
                    .fillMaxWidth()
                    .draggable(
                        rememberDraggableState { onPull(it) },
                        Orientation.Vertical,
                        onDragStopped = { onLetGo(it) },
                    ),
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 16.dp, bottom = 16.dp)
                        .size(width = 36.dp, height = 5.dp)
                        .clip(CircleShape)
                        .background(c.ink2.copy(alpha = 0.35f)),
                )
                // Title, and on its line the model that will translate (a tap opens its settings).
                Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Dịch câu", style = MaterialTheme.typography.titleMedium, color = c.ink)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        val preset = settings.provider.preset
                        Row(
                            Modifier
                                .sheetField(sheet, CircleShape)
                                .clickable { openSettings() }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                painterResource(providerIcon(preset.id)),
                                contentDescription = null,
                                // One-colour logos take the text's colour; the others keep their own.
                                tint = if (preset.id in setOf("openai", "openrouter", "groq", "custom")) c.ink else Color.Unspecified,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                listOf(preset.label, settings.provider.model).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium,
                                color = c.ink2,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (!ready) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .sheetField(sheet, RoundedCornerShape(20.dp), fill = c.dangerSoft)
                        .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Chưa nhập API key của AI", style = MaterialTheme.typography.bodyMedium, color = c.danger, modifier = Modifier.weight(1f))
                    TextButton(onClick = { openSettings() }) { Text("Cài đặt", color = c.danger, fontWeight = FontWeight.SemiBold) }
                }
            }
            // Into which language (the text's own is found by the AI) and the situation: everything
            // that decides how it is translated, in one card.
            Column(Modifier.fillMaxWidth().sheetField(sheet, RoundedCornerShape(20.dp))) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // The name keeps its one line; the pill takes what is left, at the end, and cuts a long language with "…".
                    Text("Dịch sang", style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = 1, softWrap = false)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { HaloSelect(
                        label = "Dịch sang",
                        options = TextTranslate.TARGETS.map { lang ->
                            SelectOption(lang.code, lang.label, emoji = TextTranslate.flag(lang), keywords = "${lang.promptName} ${lang.code}")
                        },
                        selected = target.code,
                        sheetTitle = "Dịch sang",
                        searchHint = "Tìm ngôn ngữ, ví dụ: Nhật, Thái",
                        trigger = { current, open -> LanguagePill(current?.emoji, current?.label.orEmpty(), open) },
                    ) { code -> pickTarget(code) } }
                }
                Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(0.5.dp).background(c.line))
                // None, the user's own (written on the settings' "Dịch câu" page), and the way there.
                HaloSelect(
                    label = "Ngữ cảnh",
                    options = listOf(SelectOption(NO_CONTEXT, "Không dùng ngữ cảnh")) +
                        contexts.mapIndexed { i, text -> SelectOption(i, text) } +
                        SelectOption(EDIT_CONTEXTS, if (contexts.isEmpty()) "Thêm ngữ cảnh…" else "Thêm, sửa ngữ cảnh…", icon = R.drawable.ic_halo_note, iconAccent = true),
                    selected = contexts.indexOf(picked).takeIf { it >= 0 } ?: NO_CONTEXT,
                    sheetTitle = "Bạn đang làm gì?",
                    trigger = { _, open -> ChoiceRow("Ngữ cảnh", picked.ifEmpty { "Không dùng" }, open) },
                ) { i ->
                    if (i == EDIT_CONTEXTS) {
                        openSettings(SettingsPage.TEXT_TRANSLATE)
                        return@HaloSelect
                    }
                    val chosen = contexts.getOrNull(i).orEmpty()
                    if (chosen != picked) {
                        picked = chosen
                        TranslateSettings.setPickedContext(context, chosen)
                        // As for the language: what is on the sheet follows it.
                        if (result.isNotEmpty()) run()
                    }
                }
            }
            // The text, with what is done to it underneath, in the same card: paste, clear, translate.
            SheetField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                    // Kept as it is typed: closing the sheet by a stray touch does not lose it.
                    TextTranslate.lastText = it
                },
                placeholder = "Nhập hoặc dán câu cần dịch",
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = ::paste) {
                        Icon(painterResource(R.drawable.ic_halo_paste), contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Dán", style = MaterialTheme.typography.labelLarge, color = c.accent)
                    }
                    if (text.isNotEmpty()) {
                        TextButton(onClick = {
                            text = ""
                            result = ""
                            error = null
                            TextTranslate.lastText = ""
                            TextTranslate.lastResult = ""
                        }) {
                            Text("Xoá", style = MaterialTheme.typography.labelLarge, color = c.ink2)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    TranslateButton(
                        sheet = sheet,
                        lit = busy || (ready && text.isNotBlank()),
                        busy = busy,
                        enabled = ready && !busy && text.isNotBlank(),
                        onClick = ::run,
                    )
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.danger, modifier = Modifier.padding(horizontal = 4.dp)) }
            // The translation, in a frame of the accent, under the language it is in; while it is
            // made, a light sweeping its place.
            val card = Modifier
                .fillMaxWidth()
                .sheetField(sheet, RoundedCornerShape(20.dp))
                .background(sheet.frame.copy(alpha = 0.06f))
            if (busy) {
                AiThinking(c.ink.copy(alpha = 0.07f), sheet.frame, card.padding(horizontal = 16.dp, vertical = 18.dp))
            } else if (result.isNotEmpty()) {
                // End 6, as the field above: the two scroll bars in one line.
                Column(card.padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 8.dp)) {
                    Text(
                        "${TextTranslate.flag(target)}  ${target.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = c.ink2,
                    )
                    // At most [VISIBLE_LINES]; a longer one scrolls inside, its bar on the right.
                    val style = MaterialTheme.typography.bodyLarge
                    val scroll = rememberScrollState()
                    SelectionContainer(
                        Modifier
                            .padding(top = 6.dp)
                            .fillMaxWidth()
                            .heightIn(max = lineHeight(style) * VISIBLE_LINES)
                            .scrollBar(scroll, c.ink2)
                            .verticalScroll(scroll)
                            .padding(end = 12.dp),
                    ) {
                        Text(result, style = style, color = c.ink)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = {
                            copy(context, result)
                            copied = true
                        }) {
                            Icon(
                                painterResource(if (copied) R.drawable.ic_halo_check else R.drawable.ic_halo_copy),
                                contentDescription = null,
                                tint = if (copied) c.success else c.accent,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (copied) "Đã sao chép" else "Sao chép",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (copied) c.success else c.accent,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The language picked, as a button: its flag and name in the accent, and an arrow down. */
@Composable
private fun LanguagePill(flag: String?, label: String, onClick: () -> Unit) {
    val c = Halo.colors
    Row(
        Modifier
            .clip(CircleShape)
            .background(c.accentSoft)
            .clickable(role = Role.DropdownList, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (flag != null) Text(flag, fontSize = 16.sp)
        Text(label, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(painterResource(R.drawable.ic_halo_chevron), contentDescription = null, tint = c.accent, modifier = Modifier.size(14.dp).rotate(90f))
    }
}

/** A row of the choices' card: its name, then the value picked and an arrow down. */
@Composable
private fun ChoiceRow(label: String, value: String, onClick: () -> Unit) {
    val c = Halo.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clickable(role = Role.DropdownList, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = 1, softWrap = false)
        Text(
            value,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = c.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
        )
        Icon(painterResource(R.drawable.ic_halo_chevron), contentDescription = null, tint = c.ink2, modifier = Modifier.size(14.dp).rotate(90f))
    }
}

/**
 * A field of the sheet, outlined as Material's text fields (the settings' too): a thin outline at
 * rest, a thicker one in the accent while typing, Material's own widths. Its corners are the
 * sheet's blocks' (20), as it is one, buttons and all. [VISIBLE_LINES] high: more text scrolls
 * inside, its bar on the right (so the sheet never outgrows the screen). [below]: buttons inside
 * the same outline, under the text.
 */
@Composable
private fun SheetField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    imeAction: ImeAction = ImeAction.Default,
    below: (@Composable () -> Unit)? = null,
) {
    val c = Halo.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val style = MaterialTheme.typography.bodyLarge.copy(color = c.ink)
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(
                if (focused) OutlinedTextFieldDefaults.FocusedBorderThickness else OutlinedTextFieldDefaults.UnfocusedBorderThickness,
                if (focused) MaterialTheme.colorScheme.primary else c.line,
                shape,
            ),
    ) {
        val scroll = rememberScrollState()
        // The field's own value, to know where the cursor is; the text set from outside (paste,
        // clear) replaces it, the cursor then at the end.
        var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
        if (field.text != value) field = TextFieldValue(value, TextRange(value.length))
        var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
        // Typing past the third line: the box scrolls along, so the cursor is always in sight.
        LaunchedEffect(field.text, field.selection, layout) {
            val l = layout ?: return@LaunchedEffect
            val at = field.selection.end.coerceIn(0, l.layoutInput.text.length)
            val cursor = l.getCursorRect(at)
            val view = scroll.viewportSize
            if (view <= 0) return@LaunchedEffect
            when {
                cursor.bottom > scroll.value + view -> scroll.scrollTo((cursor.bottom - view).toInt() + 1)
                cursor.top < scroll.value -> scroll.scrollTo(cursor.top.toInt())
            }
        }
        Box(
            Modifier
                .padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 14.dp)
                .heightIn(max = lineHeight(style) * VISIBLE_LINES)
                .scrollBar(scroll, c.ink2)
                .verticalScroll(scroll)
                .padding(end = 10.dp),
        ) {
            BasicTextField(
                value = field,
                onValueChange = {
                    field = it
                    if (it.text != value) onValueChange(it.text)
                },
                onTextLayout = { layout = it },
                textStyle = style,
                cursorBrush = SolidColor(c.accent),
                minLines = VISIBLE_LINES,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = true, imeAction = imeAction),
                interactionSource = interaction,
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (value.isEmpty()) {
                            Text(placeholder, style = style, color = c.ink2.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        inner()
                    }
                },
            )
        }
        below?.invoke()
    }
}

/** "Dịch": solid in the accent; a plain field, its text grey, when there is nothing to translate. */
@Composable
private fun TranslateButton(sheet: SheetStyle, lit: Boolean, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Halo.colors
    val content = if (lit) sheet.onButton else c.ink2
    Row(
        Modifier
            .height(44.dp)
            .widthIn(min = 112.dp)
            .then(if (lit) Modifier.sheetButton(sheet, CircleShape) else Modifier.sheetField(sheet, CircleShape))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(18.dp), color = content, strokeWidth = 2.dp)
        } else {
            Icon(painterResource(R.drawable.ic_halo_sparkle), contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Dịch", style = MaterialTheme.typography.labelLarge, color = content)
        }
    }
}

/** In the list of contexts: none, and the way to the page where they are written. */
private const val NO_CONTEXT = -1
private const val EDIT_CONTEXTS = -2

/** The most lines of the translation shown at once. */
/** The most lines the text and its translation show; the rest scrolls. */
private const val VISIBLE_LINES = 3

/**
 * The sheet's type scale, as Material 3 and iOS set it: text typed and read 16 in the regular
 * weight (M3 body large 16, iOS body 17), supporting text 14, small notes 12, buttons 14 medium
 * (M3 label large), the title 17 semibold (iOS headline); all times [k], the text size picked on
 * the "Giao diện" page ([base] is the app's scale, already at that size).
 */
private fun sheetTypography(base: Typography, k: Float) = base.copy(
    titleMedium = base.titleMedium.copy(fontSize = 17.sp * k, lineHeight = 22.sp * k, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(fontSize = 16.sp * k, lineHeight = 24.sp * k, fontWeight = FontWeight.Normal),
    bodyMedium = base.bodyMedium.copy(fontSize = 14.sp * k, lineHeight = 20.sp * k, fontWeight = FontWeight.Normal),
    bodySmall = base.bodySmall.copy(fontSize = 12.sp * k, lineHeight = 16.sp * k, fontWeight = FontWeight.Normal),
    labelLarge = base.labelLarge.copy(fontSize = 14.sp * k, lineHeight = 20.sp * k, fontWeight = FontWeight.Medium),
    labelMedium = base.labelMedium.copy(fontSize = 12.sp * k, lineHeight = 16.sp * k, fontWeight = FontWeight.Medium),
)

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Bản dịch", text))
    // Android 13+ confirms copies itself.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Đã sao chép bản dịch", Toast.LENGTH_SHORT).show()
}

private fun clipboardText(context: Context): String =
    runCatching {
        context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    }.getOrDefault("").trim()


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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ctsfast.R
import com.ctsfast.settings.Appearance
import com.ctsfast.settings.GlassStyle
import com.ctsfast.settings.Halo
import com.ctsfast.settings.HaloSelect
import com.ctsfast.settings.HaloTheme
import com.ctsfast.settings.SelectOption
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import com.ctsfast.settings.glassStyle
import com.ctsfast.settings.providerIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.function.Consumer
import kotlin.math.roundToInt

/**
 * The "Dịch câu" sheet ([TextTranslate]), over the app in use, so a sentence is translated and
 * copied without leaving that app. Its window is the sheet: a pane of liquid glass floating above
 * the bottom of the screen, the app behind blurred through it (Android 12+, where the phone
 * blurs). Back, a swipe down or a touch beside it closes it; what was typed is kept for next time.
 */
class TextTranslateActivity : ComponentActivity() {
    /** Text handed over by another app (selected there, then "Dịch câu"): translated at once. A new one each time. */
    private var given by mutableStateOf<Pair<Int, String>?>(null)
    private var givenCount = 0

    /** The glass: the window's background, which the phone blurs the screen behind. */
    private val pane = GradientDrawable()
    private var blurListener: Consumer<Boolean>? = null

    /** How far the sheet is pulled down by a finger. */
    private var pulled = 0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.sheet_in, 0)
        if (savedInstanceState == null) take(intent)
        setContent {
            HaloTheme(glass = true) {
                TextTranslateSheet(given, bottom = bottomRoom(), onClose = ::finish, onPull = ::pull, onLetGo = ::letGo)
            }
        }
        // After the content: the window's frame (its decor) exists by then, which the blur needs.
        setUpWindow()
    }

    /**
     * A bottom sheet as Android's own: the screen's full width, against its bottom edge, behind
     * the navigation bar, its top corners round. The blur behind a window rounds all four of its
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
        paintPane(blurred = false)
        // The glass turned off on the "Giao diện" page: a plain, solid sheet, nothing blurred.
        Appearance.ensureLoaded(this)
        if (Appearance.glass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setBackgroundBlurRadius((BLUR_DP * density).roundToInt())
            // Told now and whenever it changes (battery saver, the phone's settings): clear glass
            // where the screen behind is blurred, frosted nearly solid where it is not.
            val listener = Consumer<Boolean> { paintPane(blurred = it) }
            windowManager.addCrossWindowBlurEnabledListener(listener)
            blurListener = listener
        }
    }

    private fun paintPane(blurred: Boolean) {
        Appearance.ensureLoaded(this)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val style = glassStyle(Appearance.palette, Appearance.isDark(systemDark), Appearance.glass)
        pane.setColor((if (blurred) style.tint else style.solid).toArgb())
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

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) blurListener?.let { windowManager.removeCrossWindowBlurEnabledListener(it) }
        super.onDestroy()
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
        /** How much the screen behind is blurred. */
        const val BLUR_DP = 28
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
    val glass = glassStyle(Appearance.palette, Halo.dark, Appearance.glass)
    val scope = rememberCoroutineScope()
    val engine = remember { TranslateEngine() }
    var text by remember { mutableStateOf(TextTranslate.lastText) }
    var result by remember { mutableStateOf(TextTranslate.lastResult) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(TranslateSettings.textTarget(context)) }
    var about by remember { mutableStateOf(TranslateSettings.textContext(context)) }
    var situation by remember { mutableStateOf(TranslateSettings.textContextChoice(context)) }
    val focus = LocalFocusManager.current
    val settings = remember { TranslateSettings.load(context) }
    val ready = TranslateSettings.configured(settings.provider)

    fun openSettings() {
        runCatching { context.startActivity(SettingsActivity.intent(context, SettingsPage.AI_PROVIDER)) }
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
                runCatching { TextTranslate.translate(engine, asked, settings.provider, target, TranslateSettings.slang(context), TextTranslate.contextNote(situation, about)) }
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
                // The pane's edge catching the light, and a sheen across its top.
                // Lit along the top, fading down the sides: the sheet's other edges are the screen's.
                .border(1.2.dp, Brush.verticalGradient(listOf(glass.rimLight, Color.Transparent), endY = with(LocalDensity.current) { 72.dp.toPx() }), SheetShape)
                .drawBehind {
                    drawRect(Brush.verticalGradient(listOf(glass.sheen, Color.Transparent), endY = 64.dp.toPx()))
                }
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
                                .glass(glass, CircleShape)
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
                        .glass(glass, RoundedCornerShape(20.dp), fill = c.dangerSoft)
                        .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Chưa có API cho Dịch AI", style = MaterialTheme.typography.bodyMedium, color = c.danger, modifier = Modifier.weight(1f))
                    TextButton(onClick = ::openSettings) { Text("Cài đặt", color = c.danger, fontWeight = FontWeight.SemiBold) }
                }
            }
            // The two choices as one group of rows, as iOS lists them: the name, then the value.
            Column(Modifier.fillMaxWidth().glass(glass, RoundedCornerShape(20.dp))) {
                HaloSelect(
                    label = "Dịch sang",
                    options = TextTranslate.TARGETS.map { lang ->
                        SelectOption(lang.code, lang.label, emoji = TextTranslate.flag(lang))
                    },
                    selected = target.code,
                    sheetTitle = "Dịch sang",
                    trigger = { current, open -> ChoiceRow("Dịch sang", current?.label.orEmpty(), current?.emoji, open) },
                ) { code ->
                    if (code != target.code) {
                        target = TextTranslate.targetByCode(code)
                        TranslateSettings.setTextTarget(context, code)
                        // What is on the sheet follows the choice.
                        if (result.isNotEmpty()) run()
                    }
                }
                Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(0.5.dp).background(c.line))
                HaloSelect(
                    label = "Ngữ cảnh",
                    // Words only: the situations need no pictures.
                    options = TextTranslate.CONTEXTS.mapIndexed { i, label -> SelectOption(i, label) },
                    selected = situation,
                    sheetTitle = "Bạn đang làm gì?",
                    trigger = { current, open -> ChoiceRow("Ngữ cảnh", current?.label.orEmpty(), null, open) },
                ) { i ->
                    if (i != situation) {
                        situation = i
                        TranslateSettings.setTextContextChoice(context, i)
                        // As for the language; "Tuỳ chọn" waits for the words to be typed.
                        if (result.isNotEmpty() && i != TextTranslate.CONTEXT_CUSTOM) run()
                    }
                }
            }
            // "Tuỳ chọn": the user's own words about the situation.
            if (situation == TextTranslate.CONTEXT_CUSTOM) {
                GlassField(
                    value = about,
                    onValueChange = {
                        about = it.take(TextTranslate.CONTEXT_MAX)
                        TranslateSettings.setTextContext(context, about)
                    },
                    placeholder = "Ví dụ: hỏi về phí vận chuyển",
                    glass = glass,
                    lines = 1,
                    imeAction = ImeAction.Done,
                )
            }
            GlassField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                    // Kept as it is typed: closing the sheet by a stray touch does not lose it.
                    TextTranslate.lastText = it
                },
                placeholder = "Nhập hoặc dán câu cần dịch",
                glass = glass,
                lines = 3,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    Modifier
                        .height(48.dp)
                        .glass(glass, CircleShape)
                        .clickable(role = Role.Button) {
                            val pasted = clipboardText(context)
                            if (pasted.isEmpty()) {
                                Toast.makeText(context, "Chưa có chữ nào được sao chép", Toast.LENGTH_SHORT).show()
                            } else {
                                text = pasted
                                TextTranslate.lastText = pasted
                                error = null
                            }
                        }
                        .padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_halo_paste), contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Dán", style = MaterialTheme.typography.labelLarge, color = c.accent)
                }
                TranslateButton(
                    glass = glass,
                    lit = busy || (ready && text.isNotBlank()),
                    busy = busy,
                    enabled = ready && !busy && text.isNotBlank(),
                    onClick = ::run,
                    modifier = Modifier.weight(1f),
                )
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.danger, modifier = Modifier.padding(horizontal = 4.dp)) }
            // The translation on glass tinted with the accent; while it is made, a light sweeping its place.
            val card = Modifier
                .fillMaxWidth()
                .glass(glass, RoundedCornerShape(20.dp))
                .background(glass.frame.copy(alpha = 0.06f))
            if (busy) {
                AiThinking(c.ink.copy(alpha = 0.07f), glass.frame, card.padding(horizontal = 16.dp, vertical = 18.dp))
            } else if (result.isNotEmpty()) {
                Row(card.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)) {
                    // At most 3 lines, like the fields above; a longer one scrolls inside.
                    val style = MaterialTheme.typography.bodyLarge
                    val line = with(LocalDensity.current) {
                        (if (style.lineHeight.isSp) style.lineHeight else style.fontSize * 1.5f).toDp()
                    }
                    SelectionContainer(Modifier.weight(1f).padding(vertical = 8.dp).heightIn(max = line * RESULT_LINES).verticalScroll(rememberScrollState())) {
                        Text(result, style = style, color = c.ink)
                    }
                    IconButton(onClick = {
                        copy(context, result)
                        copied = true
                    }) {
                        Icon(
                            painterResource(if (copied) R.drawable.ic_halo_check else R.drawable.ic_halo_copy),
                            contentDescription = if (copied) "Đã sao chép" else "Sao chép",
                            tint = if (copied) c.success else c.accent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

/** A row of the choices' group: its name, then the value picked and the up-down arrows of a menu. */
@Composable
private fun ChoiceRow(label: String, value: String, emoji: String?, onClick: () -> Unit) {
    val c = Halo.colors
    // The name the left half, the value (flag, words, arrows) the right half: a long value
    // starts at the middle of the box and is cut with "…".
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clickable(role = Role.DropdownList, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            if (emoji != null) Text(emoji, fontSize = 16.sp)
            Text(
                value,
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodyLarge,
                color = c.ink2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Column {
            Icon(painterResource(R.drawable.ic_halo_chevron), contentDescription = null, tint = c.ink2, modifier = Modifier.size(12.dp).rotate(-90f))
                Icon(painterResource(R.drawable.ic_halo_chevron), contentDescription = null, tint = c.ink2, modifier = Modifier.size(12.dp).rotate(90f))
            }
        }
    }
}

/** A field of clear glass, its rim taking the accent while it has the keyboard. [lines]: its height, in lines. */
@Composable
private fun GlassField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    glass: GlassStyle,
    lines: Int,
    imeAction: ImeAction = ImeAction.Default,
) {
    val c = Halo.colors
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = RoundedCornerShape(20.dp)
    val style = MaterialTheme.typography.bodyLarge.copy(color = c.ink)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        textStyle = style,
        cursorBrush = SolidColor(c.accent),
        singleLine = lines == 1,
        minLines = lines,
        maxLines = lines,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = true, imeAction = imeAction),
        interactionSource = interaction,
        modifier = Modifier
            .fillMaxWidth()
            // Typing: the lit rim gives way to an even one in the accent (one over the other looked patchy).
            .glass(glass, shape, rim = if (focused) 1.5.dp else 1.dp, edge = if (focused) SolidColor(c.accent) else null),
        decorationBox = { inner ->
            Box(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                if (value.isEmpty()) {
                    Text(placeholder, style = style, color = c.ink2.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                inner()
            }
        },
    )
}

/**
 * "Dịch": glass tinted with the accent, lit along its top; clear glass, its text grey, when there
 * is nothing to translate.
 */
@Composable
private fun TranslateButton(glass: GlassStyle, lit: Boolean, busy: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val c = Halo.colors
    val content = if (lit) glass.onButton else c.ink2
    Row(
        modifier
            .height(48.dp)
            .then(
                if (lit) {
                    Modifier.glassButton(glass, CircleShape)
                } else {
                    Modifier.glass(glass, CircleShape)
                },
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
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

/** The most lines of the translation shown at once. */
private const val RESULT_LINES = 3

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


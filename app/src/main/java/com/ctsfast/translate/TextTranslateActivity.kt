// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ctsfast.R
import com.ctsfast.settings.Halo
import com.ctsfast.settings.HaloTheme
import com.ctsfast.settings.HaloSelect
import com.ctsfast.settings.SelectOption
import com.ctsfast.settings.providerIcon
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "Dịch câu" sheet ([TextTranslate]): a see-through activity holding a bottom sheet, over the
 * app in use, so a sentence is translated and copied without leaving that app. Back, a swipe
 * down or a touch beside the sheet closes it; what was typed is kept for the next time.
 */
class TextTranslateActivity : ComponentActivity() {
    /** Text handed over by another app (selected there, then "Dịch câu"): translated at once. A new one each time. */
    private var given by mutableStateOf<Pair<Int, String>?>(null)
    private var givenCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        setContent { HaloTheme { TextTranslateSheet(given, onClose = ::finish) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    /** The sheet has slid away by then: the window goes at once, with no animation of its own. */
    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun take(intent: Intent?) {
        val text = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) given = ++givenCount to text.take(MAX_GIVEN)
    }

    private companion object {
        /** A selection longer than this is cut: a sentence or a message is meant, not a page. */
        const val MAX_GIVEN = 4000
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TextTranslateSheet(given: Pair<Int, String>?, onClose: () -> Unit) {
    val context = LocalContext.current
    val c = Halo.colors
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
    // The sheet is a window of its own, with its own focus: it is taken from inside it.
    var focus by remember { mutableStateOf<FocusManager?>(null) }
    val settings = remember { TranslateSettings.load(context) }
    val ready = TranslateSettings.configured(settings.provider)

    fun openSettings() {
        runCatching { context.startActivity(SettingsActivity.intent(context, SettingsPage.TRANSLATE)) }
        onClose()
    }

    fun run() {
        val asked = text.trim()
        if (asked.isEmpty() || busy) return
        // The keyboard goes away, so the translation is in view.
        focus?.clearFocus()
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

    // Always at its full height: there is nothing to peek at.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        // Back, a swipe down or a touch on the dimmed screen: the sheet has slid away by then.
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = c.surface,
        scrimColor = Color.Black.copy(alpha = 0.32f),
        dragHandle = { BottomSheetDefaults.DragHandle(color = c.line) },
    ) {
        val inSheet = LocalFocusManager.current
        SideEffect { focus = inSheet }
        Column(
            Modifier
                .fillMaxWidth()
                // A touch on the sheet itself, outside its fields and buttons, puts the keyboard away.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { focus?.clearFocus() }
                .imePadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Title, and on its line the model that will translate (a tap opens its settings).
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Dịch câu", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.ink)
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    val preset = settings.provider.preset
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.surface2)
                            .clickable { openSettings() }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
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
            if (!ready) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.dangerSoft)
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Chưa có API cho Dịch AI", style = MaterialTheme.typography.bodyMedium, color = c.danger, modifier = Modifier.weight(1f))
                    TextButton(onClick = ::openSettings) { Text("Cài đặt", color = c.danger, fontWeight = FontWeight.SemiBold) }
                }
            }
            HaloSelect(
                label = "Dịch sang",
                options = TextTranslate.TARGETS.map { lang ->
                    SelectOption(lang.code, lang.label, leading = { Text(TextTranslate.flag(lang), fontSize = 22.sp) })
                },
                selected = target.code,
                sheetTitle = "Dịch sang",
            ) { code ->
                if (code != target.code) {
                    target = TextTranslate.targetByCode(code)
                    TranslateSettings.setTextTarget(context, code)
                    // What is on the sheet follows the choice.
                    if (result.isNotEmpty()) run()
                }
            }
            HaloSelect(
                label = "Ngữ cảnh",
                options = TextTranslate.CONTEXTS.mapIndexed { i, label ->
                    // Each its coloured tile (Taobao's and Douyin's own logos), filling the icon's place.
                    SelectOption(i, label, leading = {
                        Image(painterResource(CONTEXT_LOGOS[i]), contentDescription = null, modifier = Modifier.fillMaxSize())
                    })
                },
                selected = situation,
                sheetTitle = "Bạn đang làm gì?",
            ) { i ->
                if (i != situation) {
                    situation = i
                    TranslateSettings.setTextContextChoice(context, i)
                    // As for the language; "Tuỳ chọn" waits for the words to be typed.
                    if (result.isNotEmpty() && i != TextTranslate.CONTEXT_CUSTOM) run()
                }
            }
            // "Tuỳ chọn": the user's own words about the situation.
            if (situation == TextTranslate.CONTEXT_CUSTOM) {
                OutlinedTextField(
                    value = about,
                    onValueChange = {
                        about = it.take(TextTranslate.CONTEXT_MAX)
                        TranslateSettings.setTextContext(context, about)
                    },
                    placeholder = { Text("Ví dụ: Tôi đang hỏi về phí vận chuyển", color = c.ink2.copy(alpha = 0.7f)) },
                    // Like the text to translate below (Enter starts a new line), up to 3 lines; a
                    // longer one scrolls up and down inside the field.
                    minLines = 1,
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = true),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
                    shape = RoundedCornerShape(14.dp),
                    colors = fieldColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = text,
                onValueChange = {
                    text = it
                    error = null
                    // Kept as it is typed: closing the sheet by a stray touch does not lose it.
                    TextTranslate.lastText = it
                },
                placeholder = { Text("Nhập hoặc dán câu cần dịch", color = c.ink2.copy(alpha = 0.7f)) },
                minLines = 3,
                maxLines = 3,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = true),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
                shape = RoundedCornerShape(14.dp),
                colors = fieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = {
                        val pasted = clipboardText(context)
                        if (pasted.isEmpty()) {
                            Toast.makeText(context, "Chưa có chữ nào được sao chép", Toast.LENGTH_SHORT).show()
                        } else {
                            text = pasted
                            TextTranslate.lastText = pasted
                            error = null
                        }
                    },
                    border = BorderStroke(1.dp, c.line),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_halo_paste), contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                    Text("  Dán", color = c.accent, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = ::run,
                    enabled = ready && !busy && text.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = c.onAccent, strokeWidth = 2.dp)
                    } else {
                        Text("Dịch", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.danger) }
            if (result.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(c.surface2)
                        .padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                ) {
                    // At most 3 lines, like the fields above; a longer one scrolls inside.
                    val style = MaterialTheme.typography.titleMedium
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

/** The most lines of the translation shown at once. */
private const val RESULT_LINES = 3

/** The tiles of [TextTranslate.CONTEXTS], in order. */
private val CONTEXT_LOGOS = listOf(R.drawable.ic_ctx_taobao, R.drawable.ic_ctx_chat, R.drawable.ic_ctx_douyin, R.drawable.ic_ctx_custom)

@Composable
private fun fieldColors() = Halo.colors.let { c ->
    OutlinedTextFieldDefaults.colors(
        focusedBorderColor = c.accent,
        unfocusedBorderColor = c.line,
        cursorColor = c.accent,
        focusedContainerColor = c.surface,
        unfocusedContainerColor = c.surface,
    )
}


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

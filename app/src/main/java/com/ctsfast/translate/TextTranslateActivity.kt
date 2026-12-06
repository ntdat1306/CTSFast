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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import com.ctsfast.settings.Halo
import com.ctsfast.settings.HaloTheme
import com.ctsfast.settings.Segmented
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
    // The sheet is a window of its own, with its own focus: it is taken from inside it.
    var focus by remember { mutableStateOf<FocusManager?>(null) }
    val settings = remember { TranslateSettings.load(context) }
    val ready = TranslateSettings.configured(settings.provider)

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
                runCatching { TextTranslate.translate(engine, asked, settings.provider, target, TranslateSettings.slang(context), about) }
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column {
                Text("Dịch câu", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.ink)
                Text(
                    "Sang ${target.label} · ${settings.provider.preset.label}",
                    style = MaterialTheme.typography.bodySmall, color = c.ink2,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!ready) {
                    Text("Chưa cấu hình API cho Dịch AI.", style = MaterialTheme.typography.bodyMedium, color = c.danger)
                    Button(
                        onClick = {
                            runCatching { context.startActivity(SettingsActivity.intent(context, SettingsPage.TRANSLATE)) }
                            onClose()
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    ) { Text("Mở cài đặt Dịch AI") }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Dịch sang", style = MaterialTheme.typography.labelMedium, color = c.ink2)
                    Segmented(TextTranslate.TARGETS.map { it.code to it.label }, selected = target.code) { code ->
                        if (code != target.code) {
                            target = TextTranslate.targetByCode(code)
                            TranslateSettings.setTextTarget(context, code)
                            // What is on the sheet follows the choice.
                            if (result.isNotEmpty()) run()
                        }
                    }
                }
                OutlinedTextField(
                    value = about,
                    onValueChange = {
                        about = it.take(TextTranslate.CONTEXT_MAX)
                        TranslateSettings.setTextContext(context, about)
                    },
                    label = { Text("Ngữ cảnh (tuỳ chọn, tiếng nào cũng được)") },
                    placeholder = { Text("Ví dụ: Tôi đang chat với nhà bán hàng", color = c.ink2.copy(alpha = 0.7f)) },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = c.ink),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = c.line,
                        focusedLabelColor = c.accent,
                        unfocusedLabelColor = c.ink2,
                        cursorColor = c.accent,
                        focusedContainerColor = c.surface,
                        unfocusedContainerColor = c.surface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        error = null
                        // Kept as it is typed: closing the sheet by a stray touch does not lose it.
                        TextTranslate.lastText = it
                    },
                    placeholder = { Text("Nhập hoặc dán câu cần dịch, ngôn ngữ nào cũng được", color = c.ink2.copy(alpha = 0.7f)) },
                    minLines = 2,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = true),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = c.ink),
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = c.line,
                        cursorColor = c.accent,
                        focusedContainerColor = c.surface,
                        unfocusedContainerColor = c.surface,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = {
                        val pasted = clipboardText(context)
                        if (pasted.isEmpty()) {
                            Toast.makeText(context, "Chưa có chữ nào được sao chép", Toast.LENGTH_SHORT).show()
                        } else {
                            text = pasted
                            error = null
                        }
                    }) { Text("Dán", color = c.accent) }
                    if (text.isNotEmpty()) {
                        TextButton(onClick = { text = ""; result = ""; error = null; copied = false }) { Text("Xoá", color = c.ink2) }
                    }
                    Box(Modifier.weight(1f))
                    Button(
                        onClick = ::run,
                        enabled = ready && !busy && text.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 12.dp),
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
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(c.surface2)
                            .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
                    ) {
                        SelectionContainer(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                            Text(result, style = MaterialTheme.typography.titleMedium, color = c.ink, modifier = Modifier.padding(end = 8.dp))
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                copy(context, result)
                                copied = true
                            }) {
                                Icon(
                                    painterResource(if (copied) R.drawable.ic_halo_check else R.drawable.ic_halo_copy),
                                    contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp),
                                )
                                Text(if (copied) "  Đã sao chép" else "  Sao chép", color = c.accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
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

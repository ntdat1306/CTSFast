// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ctsfast.R
import com.ctsfast.translate.ApiFormat
import com.ctsfast.translate.Providers
import com.ctsfast.translate.TextTranslate
import com.ctsfast.translate.TranslateEngine
import com.ctsfast.translate.TranslateException
import com.ctsfast.translate.TranslateSettings
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "AI": the provider "Dịch câu" translates with (its API key, model and URL), and what is left of its quota. */
internal fun LazyListScope.aiPage(refreshTick: Int) {
    item { ProviderSection() }
    item { QuotaSection(refreshTick) }
    item {
        Hint(
            "Khi bạn bấm Dịch ở bảng Dịch câu, câu đó được gửi tới nhà cung cấp AI đã chọn, bằng API key của bạn. " +
                "Không có gì được gửi đi khi bạn không dịch.",
        )
    }
}

// ---- Provider -----------------------------------------------------------------------------------

@Composable
private fun ProviderSection() {
    val context = LocalContext.current
    val prefs = remember { TranslateSettings.prefs(context) }
    var providerId by remember { mutableStateOf(TranslateSettings.load(context).provider.preset.id) }
    val preset = Providers.byId(providerId)
    // Fields follow the chosen provider: each keeps its own key, model and URL.
    val saved = remember(providerId) { TranslateSettings.providerConfig(prefs, preset) }
    var key by remember(providerId) { mutableStateOf(saved.apiKey) }
    var model by remember(providerId) { mutableStateOf(saved.model) }
    var url by remember(providerId) { mutableStateOf(saved.url) }
    var headers by remember { mutableStateOf(saved.headers) }
    var body by remember { mutableStateOf(saved.bodyTemplate) }
    var path by remember { mutableStateOf(saved.responsePath) }
    var showKey by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember(providerId) { mutableStateOf<Pair<Boolean, String>?>(null) }
    val scope = rememberCoroutineScope()
    val custom = preset.format == ApiFormat.CUSTOM

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HaloCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // A select rather than a row of chips: the list is long, and each entry says more.
            HaloSelect(
                label = "Nhà cung cấp",
                options = Providers.ALL.map { p ->
                    val saved = TranslateSettings.providerConfig(prefs, p)
                    val custom = p.format == ApiFormat.CUSTOM
                    val ready = if (custom) saved.url.isNotBlank() else saved.apiKey.isNotBlank()
                    SelectOption(
                        value = p.id,
                        label = p.label,
                        detail = if (custom) "Tự nhập URL, headers và body" else "Model mặc định: ${p.model}",
                        badge = if (!ready) null else if (custom) "Đã cấu hình" else "Đã có key",
                        icon = providerIcon(p.id),
                        // OpenAI, OpenRouter and Groq have one-colour logos (and "Tuỳ chỉnh" a line icon).
                        iconTinted = p.id in setOf("openai", "openrouter", "groq", "custom"),
                    )
                },
                selected = providerId,
                sheetTitle = "Chọn nhà cung cấp AI",
            ) { id ->
                providerId = id
                TranslateSettings.setProvider(context, id)
            }
            HaloField(
                label = if (custom) "API key (không bắt buộc)" else "API key",
                value = key,
                onChange = { key = it; TranslateSettings.setKey(context, providerId, it.trim()) },
                placeholder = if (custom) "Dùng trong headers/URL bằng {{api_key}}" else "Dán API key vào đây",
                password = !showKey,
                trailing = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            painterResource(if (showKey) R.drawable.ic_halo_eye_off else R.drawable.ic_halo_eye),
                            contentDescription = if (showKey) "Ẩn API key" else "Hiện API key",
                            tint = Halo.colors.ink2,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                },
            )
            preset.keyPage?.let { Hint("Lấy API key tại $it") }
            HaloField(
                label = "Model",
                value = model,
                onChange = { model = it; TranslateSettings.setModel(context, providerId, it.trim()) },
                placeholder = preset.model.ifBlank { "Tên model, ví dụ gpt-4o-mini" },
            )
            HaloField(
                label = "URL của API",
                value = url,
                onChange = { url = it; TranslateSettings.setUrl(context, providerId, it.trim()) },
                placeholder = preset.url.ifBlank { "https://…/v1/chat/completions" },
                keyboard = KeyboardType.Uri,
            )
            if (preset.format == ApiFormat.GEMINI) Hint("{model} trong URL được thay bằng tên model.")
            if (url.trim().startsWith("http://") && !isLocal(url)) {
                Hint("Địa chỉ http:// không mã hoá: API key có thể bị lộ trên mạng. Chỉ nên dùng cho máy chủ trong mạng nhà.")
            }
            if (custom) {
                HaloField(
                    label = "Headers (mỗi dòng: Tên: giá trị)",
                    value = headers,
                    onChange = { headers = it; TranslateSettings.setCustomHeaders(context, it) },
                    singleLine = false,
                    mono = true,
                )
                HaloField(
                    label = "Body (JSON)",
                    value = body,
                    onChange = { body = it; TranslateSettings.setCustomBody(context, it) },
                    singleLine = false,
                    mono = true,
                )
                HaloField(
                    label = "Đường dẫn tới bản dịch trong phản hồi",
                    value = path,
                    onChange = { path = it; TranslateSettings.setCustomPath(context, it.trim()) },
                    placeholder = Providers.CUSTOM_PATH,
                    mono = true,
                )
                CustomGuide { t ->
                    headers = t.headers
                    body = t.body
                    path = t.path
                    TranslateSettings.setCustomHeaders(context, headers)
                    TranslateSettings.setCustomBody(context, body)
                    TranslateSettings.setCustomPath(context, path)
                    // The template's URL only replaces an empty one or another template's.
                    if (url.isBlank() || Providers.CUSTOM_TEMPLATES.any { it.url == url.trim() }) {
                        url = t.url
                        TranslateSettings.setUrl(context, providerId, t.url)
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        testing = true
                        testResult = null
                        val config = TranslateSettings.providerConfig(prefs, preset)
                        scope.launch {
                            val t0 = SystemClock.uptimeMillis()
                            val result = withContext(Dispatchers.IO) {
                                runCatching { TextTranslate.translate(TranslateEngine(), TEST_TEXT, config, TextTranslate.VIETNAMESE) }
                            }
                            val seconds = String.format(Locale("vi"), "%.1f", (SystemClock.uptimeMillis() - t0) / 1000f)
                            testResult = result.fold(
                                { out -> true to "Thành công sau ${seconds}s: \"$out\"" },
                                { e -> false to ((e as? TranslateException)?.userMessage ?: "Lỗi: ${e.message}") },
                            )
                            testing = false
                        }
                    },
                    enabled = !testing,
                    modifier = Modifier.heightIn(min = 44.dp),
                ) { Text(if (testing) "Đang kiểm tra…" else "Kiểm tra kết nối", style = MaterialTheme.typography.labelLarge) }
            }
            testResult?.let { (ok, message) ->
                Text(message, style = MaterialTheme.typography.bodyMedium, color = if (ok) Halo.colors.success else Halo.colors.danger)
            }
        }
    }
}

private const val TEST_TEXT = "Hello! The translation is working."

private fun isLocal(url: String): Boolean {
    val host = url.substringAfter("://").substringBefore('/').substringBefore(':')
    return host == "localhost" || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.") ||
        Regex("^172\\.(1[6-9]|2\\d|3[01])\\.").containsMatchIn(host) || host.endsWith(".local")
}

/**
 * Under the "Tuỳ chỉnh" fields, folded by default (one line to tap): ready-made templates, the
 * variables the app fills in and where, how to write the reply's path, what the AI must answer,
 * and the system prompt itself.
 */
@Composable
private fun CustomGuide(onTemplate: (com.ctsfast.translate.CustomTemplate) -> Unit) {
    val c = Halo.colors
    var showSystem by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    val mono = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface2),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { open = !open }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Hướng dẫn tuỳ chỉnh", style = MaterialTheme.typography.titleSmall, color = c.ink)
                if (!open) Text("Mẫu có sẵn, các biến dùng được, cách viết đường dẫn", style = MaterialTheme.typography.bodySmall, color = c.ink2)
            }
            Icon(
                painterResource(R.drawable.ic_halo_chevron),
                contentDescription = if (open) "Thu gọn" else "Mở rộng",
                tint = c.ink2,
                modifier = Modifier.size(20.dp).rotate(if (open) 270f else 90f),
            )
        }
        if (open) GuideBody(onTemplate, mono, showSystem) { showSystem = it }
    }
}

@Composable
private fun GuideBody(
    onTemplate: (com.ctsfast.translate.CustomTemplate) -> Unit,
    mono: androidx.compose.ui.text.TextStyle,
    showSystem: Boolean,
    onShowSystem: (Boolean) -> Unit,
) {
    val c = Halo.colors
    Column(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Dùng mẫu có sẵn (điền headers, body, đường dẫn):", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Providers.CUSTOM_TEMPLATES.forEach { t -> ChoiceChip(t.name, false) { onTemplate(t) } }
        }
        Text("Biến app thay vào khi gửi", style = MaterialTheme.typography.labelLarge, color = c.ink)
        GuideVariable("{{api_key}}", "URL · headers · body", "API key ở ô trên.", mono)
        GuideVariable("{{model}}", "URL · headers · body", "Tên model ở ô trên, ví dụ deepseek-chat.", mono)
        GuideVariable(
            "{{system}}", "body",
            "Câu lệnh hệ thống: hướng dẫn dịch câu (kèm ngữ cảnh đã chọn ở bảng Dịch câu) cộng quy tắc trả về mảng JSON cố định (xem nguyên văn bên dưới).", mono,
        )
        GuideVariable(
            "{{prompt}}", "body",
            "Tin nhắn gửi cho AI: câu cần dịch, viết trong một mảng JSON, ví dụ [\"Shop ơi, bao giờ giao hàng?\"], " +
                "rồi tới một câu yêu cầu dịch sang ngôn ngữ đích. App tự thêm câu này vì có nó ở cuối thì AI ít khi trả lại nguyên chữ gốc.", mono,
        )
        Text(
            "Trong body, đặt biến KHÔNG có ngoặc kép, ví dụ \"content\": {{prompt}}: app tự thêm ngoặc kép và xử lý ký tự " +
                "đặc biệt, nên body luôn là JSON hợp lệ. Trong URL và headers, biến được thay thẳng bằng giá trị.",
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
        Text("Đường dẫn tới bản dịch", style = MaterialTheme.typography.labelLarge, color = c.ink)
        Text(
            "Chỉ chỗ chứa câu trả lời của AI trong JSON phản hồi: dấu chấm để vào một khoá, [số] để chọn phần tử của mảng " +
                "(đếm từ 0).",
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
        listOf(
            "OpenAI, DeepSeek, Groq, LM Studio…" to "choices[0].message.content",
            "Gemini" to "candidates[0].content.parts[0].text",
            "Claude" to "content[0].text",
            "Ollama (/api/chat)" to "message.content",
        ).forEach { (api, example) ->
            Column {
                Text(api, style = MaterialTheme.typography.labelSmall, color = c.ink2)
                Text(example, style = mono, color = c.ink)
            }
        }
        Text("AI cần trả về", style = MaterialTheme.typography.labelLarge, color = c.ink)
        Text(
            "Ở chỗ đường dẫn trỏ tới: một mảng JSON có một chuỗi là bản dịch, ví dụ " +
                "[\"老板，什么时候发货？\"]. Câu lệnh hệ thống đã yêu cầu sẵn điều này; app tự bỏ khối ```json hay câu " +
                "dẫn thừa nếu có. Có thể thêm Content-Type riêng trong headers, mặc định là application/json.",
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
        TextButton(onClick = { onShowSystem(!showSystem) }, contentPadding = PaddingValues(0.dp)) {
            Text(if (showSystem) "Ẩn câu lệnh hệ thống" else "Xem câu lệnh hệ thống ({{system}})")
        }
        if (showSystem) {
            val context = LocalContext.current
            Text(TranslateEngine.systemPrompt(TranslateSettings.textTarget(context), TextTranslate.instructions("")), style = mono, color = c.ink)
        }
    }
}

/** One variable of the custom request: its name, where it can go, what it becomes. */
@Composable
private fun GuideVariable(name: String, where: String, what: String, mono: androidx.compose.ui.text.TextStyle) {
    val c = Halo.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = mono.copy(fontWeight = FontWeight.SemiBold), color = c.accent)
            Text(where, style = MaterialTheme.typography.labelSmall, color = c.ink2)
        }
        Text(what, style = MaterialTheme.typography.bodySmall, color = c.ink2)
    }
}

// ---- Building blocks ----------------------------------------------------------------------------

/** A pill to pick one of several: accent-tinted when chosen, outlined otherwise. */
@Composable
internal fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val c = Halo.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) c.accentSoft else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) c.accent else c.line),
        modifier = Modifier.semantics {
            role = Role.RadioButton
            this.selected = selected
        },
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) c.accent else c.ink,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
        )
    }
}

/** A text field of the settings: Material's outlined field, as every one in the app. */
@Composable
private fun HaloField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String? = null,
    password: Boolean = false,
    singleLine: Boolean = true,
    mono: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Halo.colors
    OutlinedTextField(
        colors = haloFieldColors(),
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, color = c.ink2.copy(alpha = 0.7f)) } },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 3,
        maxLines = if (singleLine) 1 else 12,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else keyboard,
            autoCorrectEnabled = false,
        ),
        textStyle = MaterialTheme.typography.bodyLarge.copy(
            color = c.ink,
            fontFamily = if (mono) FontFamily.Monospace else MaterialTheme.typography.bodyLarge.fontFamily,
            fontSize = if (mono) 13.sp else MaterialTheme.typography.bodyLarge.fontSize,
        ),
        trailingIcon = trailing,
        modifier = Modifier.fillMaxWidth(),
    )
}

/** The logo shown for a provider in the picker. */
internal fun providerIcon(id: String): Int = when (id) {
    "deepseek" -> R.drawable.ic_provider_deepseek
    "openai" -> R.drawable.ic_provider_openai
    "gemini" -> R.drawable.ic_provider_gemini
    "claude" -> R.drawable.ic_provider_claude
    "openrouter" -> R.drawable.ic_provider_openrouter
    "groq" -> R.drawable.ic_provider_groq
    else -> R.drawable.ic_halo_sliders
}

/**
 * Material's outlined field colours, but for the outline at rest: the soft [HaloColors.line] the
 * cards use, not the theme's darker outline (kept for switches). Focused stays Material's accent.
 */
@Composable
internal fun haloFieldColors() = OutlinedTextFieldDefaults.colors(
    unfocusedBorderColor = Halo.colors.line,
    disabledBorderColor = Halo.colors.line,
)

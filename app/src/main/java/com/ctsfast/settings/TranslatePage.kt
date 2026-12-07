// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.entry.bubble.QsTiles
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.navigationBarsPadding
import com.ctsfast.translate.AiApi
import com.ctsfast.translate.ApiFormat
import com.ctsfast.translate.Languages
import com.ctsfast.translate.Providers
import com.ctsfast.translate.OverlayStyle
import com.ctsfast.translate.ScreenCaptureService
import com.ctsfast.translate.ScreenReader
import com.ctsfast.translate.ScreenTranslate
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.ctsfast.translate.TranslateEngine
import com.ctsfast.translate.TranslateException
import com.ctsfast.translate.TranslateSettings
import com.ctsfast.trigger.TriggerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * "Dịch AI": what it still needs, then its settings in four groups, each a page of its own (the AI
 * provider and its API; the language and the prompt; how the translation shows; how the screen
 * is read), so none is a long scroll.
 */
internal fun LazyListScope.translateMenu(refreshTick: Int, onNavigate: (SettingsPage?) -> Unit) {
    item { TranslateReadiness(refreshTick) }
    item { TranslateMenu(refreshTick, onNavigate) }
    item {
        Hint(
            "Khi bạn yêu cầu dịch, chữ đang hiện trên màn hình được gửi tới nhà cung cấp AI đã chọn, " +
                "bằng API key của bạn. Ô mật khẩu luôn được bỏ qua. Không có gì được gửi đi khi bạn không dịch.",
        )
    }
}

internal fun LazyListScope.aiProviderPage(refreshTick: Int) {
    item { ProviderSection() }
    item { QuotaSection(refreshTick) }
}

internal fun LazyListScope.aiLanguagePage() {
    item { LanguageSection() }
    item { PromptSection() }
}

internal fun LazyListScope.aiLookPage() {
    item { LookSection() }
}

internal fun LazyListScope.aiScreenPage(refreshTick: Int) {
    item { SourceSection() }
    item { ModelsSection(refreshTick) }
}

/** The four groups, each with what is set in it now. */
@Composable
private fun TranslateMenu(refreshTick: Int, onNavigate: (SettingsPage?) -> Unit) {
    val context = LocalContext.current
    // Re-read on coming back from a group (navigating bumps the tick).
    val s = remember(refreshTick) { TranslateSettings.load(context) }
    val promptEdited = remember(refreshTick) { TranslateSettings.prompt(context) != TranslateEngine.DEFAULT_PROMPT }
    val display = remember(refreshTick) {
        when (TranslateSettings.overlayStyle(context).display) {
            OverlayStyle.DISPLAY_SELECT -> "Tự chọn đoạn cần dịch"
            OverlayStyle.DISPLAY_REGION -> "Khoanh vùng"
            else -> "Ghi đè lên chữ gốc"
        }
    }
    val script = when (s.ocrScript) {
        TranslateSettings.SCRIPT_LATIN -> "Đọc chữ Latin, ngay trên máy"
        TranslateSettings.SCRIPT_CHINESE -> "Đọc chữ Trung, ngay trên máy"
        else -> "Tự nhận loại chữ, đọc ngay trên máy"
    }
    // Titled, as the checklist above it is.
    MenuGroup(
        "Cài đặt",
        listOf(
            MenuEntry(
                R.drawable.ic_halo_sparkle, true, SettingsPage.AI_PROVIDER.title,
                if (TranslateSettings.configured(s.provider)) {
                    "${s.provider.preset.label} · ${s.provider.model.ifBlank { "không đặt model" }}"
                } else {
                    "Chưa nhập API key"
                },
            ) { onNavigate(SettingsPage.AI_PROVIDER) },
            MenuEntry(
                R.drawable.ic_halo_translate, true, SettingsPage.AI_LANGUAGE.title,
                "Sang ${s.target.label} · câu lệnh ${if (promptEdited) "đã sửa" else "mặc định"}",
            ) { onNavigate(SettingsPage.AI_LANGUAGE) },
            MenuEntry(R.drawable.ic_halo_eye, true, SettingsPage.AI_LOOK.title, "$display · màu và độ đậm") {
                onNavigate(SettingsPage.AI_LOOK)
            },
            MenuEntry(R.drawable.ic_halo_notes, true, SettingsPage.AI_SCREEN.title, script) {
                onNavigate(SettingsPage.AI_SCREEN)
            },
        ),
    )
}

// ---- Readiness ----------------------------------------------------------------------------------

@Composable
private fun TranslateReadiness(refreshTick: Int) {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    // Follows the provider fields below as they are edited on this page.
    var configTick by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val translatePrefs = TranslateSettings.prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> configTick++ }
        translatePrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { translatePrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val config = remember(refreshTick, configTick) { TranslateSettings.load(context).provider }
    val apiReady = TranslateSettings.configured(config)
    var tapAction by remember(refreshTick) {
        mutableIntStateOf(prefs.getInt(BubbleSettings.KEY_TAP_ACTION, BubbleSettings.DEFAULT_TAP_ACTION))
    }
    var longPress by remember(refreshTick) {
        mutableIntStateOf(prefs.getInt(BubbleSettings.KEY_LONG_PRESS, BubbleSettings.DEFAULT_LONG_PRESS))
    }
    val onBubble = tapAction == BubbleSettings.ACTION_TRANSLATE || longPress == BubbleSettings.ACTION_TRANSLATE
    val canDraw = remember(refreshTick) { Settings.canDrawOverlays(context) }
    val session = remember(refreshTick, configTick) { ScreenCaptureService.instance != null }
    val checks = listOf(canDraw, apiReady)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Sẵn sàng", trailing = "${checks.count { it }}/${checks.size}")
        HaloCard(contentPadding = PaddingValues(vertical = 6.dp)) {
            CheckRow(
                "Hiển thị trên ứng dụng khác",
                if (canDraw) "Đã cho phép: bản dịch hiện đè lên app đang mở" else "Cần để hiện bản dịch đè lên app đang mở",
                canDraw,
            ) {
                if (!canDraw) SmallTonalButton("Cấp quyền") { SystemChecks.openOverlayPermissionSettings(context) }
            }
            CheckRow(
                "Quyền chụp màn hình",
                if (session) {
                    "Đang giữ phiên: chỉ chụp khi bạn bấm dịch, giữ tới khi tắt nút nổi hoặc bấm Dừng"
                } else {
                    "Android sẽ hỏi ở lần dịch đầu tiên, rồi giữ tới khi tắt nút nổi"
                },
                if (session) true else null,
            ) {
                if (session) SmallTonalButton("Dừng") { ScreenCaptureService.stop(context) }
            }
            CheckRow(
                "API của AI",
                if (apiReady) "${config.preset.label} · ${config.model.ifBlank { "không đặt model" }}" else "Chưa nhập API key: mở Nhà cung cấp AI bên dưới",
                apiReady,
            )
            CheckRow(
                "Dịch bằng nút nổi",
                when {
                    tapAction == BubbleSettings.ACTION_TRANSLATE && longPress == BubbleSettings.ACTION_TRANSLATE -> "Chạm hoặc giữ bong bóng để dịch"
                    tapAction == BubbleSettings.ACTION_TRANSLATE -> "Chạm bong bóng để dịch"
                    longPress == BubbleSettings.ACTION_TRANSLATE -> "Giữ bong bóng để dịch"
                    else -> "Chạm: ${BubbleSettings.actionVerb(tapAction)} · Giữ: ${BubbleSettings.actionVerb(longPress)} (đổi ở trang Bong bóng)"
                },
                if (onBubble) true else null,
            ) {
                if (!onBubble) {
                    SmallTonalButton("Giữ để dịch") {
                        longPress = BubbleSettings.ACTION_TRANSLATE
                        prefs.edit().putInt(BubbleSettings.KEY_LONG_PRESS, BubbleSettings.ACTION_TRANSLATE).apply()
                    }
                }
            }
            if (QsTiles.canRequestAdd) {
                CheckRow("Ô \"Dịch màn hình\" ở Trung tâm điều khiển", "Dịch được cả khi không bật nút nổi", null) {
                    SmallTonalButton("Thêm ô") {
                        QsTiles.requestAddTranslateTile(context) { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }
                    }
                }
            }
        }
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
                CustomGuide(TranslateSettings.load(context).target) { t ->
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
                        val settings = TranslateSettings.load(context)
                        val target = settings.target
                        scope.launch {
                            val t0 = SystemClock.uptimeMillis()
                            val result = withContext(Dispatchers.IO) {
                                runCatching { TranslateEngine().translate(TEST_TEXTS, config, target, settings.prompt) }
                            }
                            val seconds = String.format(Locale("vi"), "%.1f", (SystemClock.uptimeMillis() - t0) / 1000f)
                            testResult = result.fold(
                                { out -> true to "Thành công sau ${seconds}s: \"${out.firstOrNull() ?: "?"}\"" },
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

private val TEST_TEXTS = listOf("Hello! The translation is working.", "Settings")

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
private fun CustomGuide(target: com.ctsfast.translate.Language, onTemplate: (com.ctsfast.translate.CustomTemplate) -> Unit) {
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
        if (open) GuideBody(target, onTemplate, mono, showSystem) { showSystem = it }
    }
}

@Composable
private fun GuideBody(
    target: com.ctsfast.translate.Language,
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
            "Câu lệnh hệ thống: hướng dẫn dịch (sửa ở mục \"Câu lệnh gửi cho AI\") cộng quy tắc trả về mảng JSON cố định (xem nguyên văn bên dưới).", mono,
        )
        GuideVariable(
            "{{prompt}}", "body",
            "Tin nhắn gửi cho AI: các đoạn chữ trên màn hình theo thứ tự đọc, là một mảng JSON, ví dụ [\"Hello\",\"Settings\"], " +
                "rồi tới một câu yêu cầu dịch cả mảng sang ngôn ngữ đích. App tự thêm câu này vì có nó ở cuối thì AI ít khi trả lại nguyên chữ gốc.", mono,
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
            "Ở chỗ đường dẫn trỏ tới: một mảng JSON các chuỗi, đúng số lượng và thứ tự các đoạn đã gửi, ví dụ " +
                "[\"Xin chào\",\"Cài đặt\"]. Câu lệnh hệ thống đã yêu cầu sẵn điều này; app tự bỏ khối ```json hay câu " +
                "dẫn thừa nếu có. Có thể thêm Content-Type riêng trong headers, mặc định là application/json.",
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
        TextButton(onClick = { onShowSystem(!showSystem) }, contentPadding = PaddingValues(0.dp)) {
            Text(if (showSystem) "Ẩn câu lệnh hệ thống" else "Xem câu lệnh hệ thống ({{system}})")
        }
        if (showSystem) Text(TranslateEngine.systemPrompt(target, TranslateSettings.load(LocalContext.current).prompt), style = mono, color = c.ink)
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

// ---- Language and source -----------------------------------------------------------------------

@Composable
private fun LanguageSection() {
    val context = LocalContext.current
    var target by remember {
        mutableStateOf(TranslateSettings.load(context).target.code.let { if (it.startsWith(TranslateSettings.TARGET_CUSTOM)) TranslateSettings.TARGET_CUSTOM else it })
    }
    var typed by remember { mutableStateOf(TranslateSettings.targetCustom(context)) }
    val custom = target == TranslateSettings.TARGET_CUSTOM
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline(
            "Dịch sang",
            trailing = if (custom) typed.trim().ifEmpty { "Tự nhập" } else Languages.byCode(target).label,
            trailingColor = Halo.colors.ink,
        )
        HaloCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Languages.ALL.forEach { lang ->
                    ChoiceChip(lang.label, lang.code == target) {
                        target = lang.code
                        TranslateSettings.setTarget(context, lang.code)
                    }
                }
                ChoiceChip("Khác…", custom) {
                    target = TranslateSettings.TARGET_CUSTOM
                    TranslateSettings.setTarget(context, TranslateSettings.TARGET_CUSTOM)
                }
            }
            if (custom) {
                HaloField(
                    label = "Dịch sang (tự nhập)",
                    value = typed,
                    onChange = { typed = it; TranslateSettings.setTargetCustom(context, it) },
                    placeholder = "Ví dụ: tiếng Việt, văn phong trang trọng",
                )
                Hint(
                    "Ghi tên ngôn ngữ, có thể kèm yêu cầu (văn phong, giữ nguyên thuật ngữ…): nội dung được đưa nguyên " +
                        "vào câu lệnh gửi cho AI. Để trống thì dịch sang tiếng Việt.",
                )
            }
        }
    }
}

/**
 * "Câu lệnh gửi cho AI": the system prompt sent with every request (whatever the provider; in a
 * custom body it is {{system}}). Its instructions are the user's to rewrite ({{language}} becomes
 * the target language), saved as they are typed; the reply format the app needs comes after them,
 * shown read-only ([TranslateEngine.FORMAT_RULES]).
 */
@Composable
private fun PromptSection() {
    val context = LocalContext.current
    var prompt by remember { mutableStateOf(TranslateSettings.prompt(context)) }
    val edited = prompt.isNotBlank() && prompt != TranslateEngine.DEFAULT_PROMPT
    var open by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var slang by remember { mutableStateOf(TranslateSettings.slang(context)) }
    val c = Halo.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Câu lệnh gửi cho AI", trailing = if (edited) "Đã sửa" else "Mặc định", trailingColor = if (edited) c.accent else c.ink2)
        HaloCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SwitchRow(
                title = "Dịch tiếng lóng",
                subtitle = "Tiếng lóng, từ mạng và từ riêng của sàn mua bán được dịch theo nghĩa thật. " +
                    "Ví dụ 宝贝 trên Taobao là \"sản phẩm\", không phải \"em bé\".",
                checked = slang,
                onChange = { slang = it; TranslateSettings.setSlang(context, it) },
            )
            androidx.compose.material3.HorizontalDivider(color = c.line)
            FoldRow("Hướng dẫn dịch", "Chạm để xem và sửa câu lệnh", open) { open = !open }
            if (open) PromptEditor(prompt, edited) { prompt = it; TranslateSettings.setPrompt(context, it) }
            androidx.compose.material3.HorizontalDivider(color = c.line)
            OpenRow("App gửi gì cho AI", "Xem giải thích và một yêu cầu mẫu") { sent = true }
        }
    }
    if (sent) SentSheet(onClose = { sent = false }, onShowPrompt = { sent = false; open = true })
}

/** A row that opens and closes what is under it. */
@Composable
private fun FoldRow(title: String, closed: String, open: Boolean, onToggle: () -> Unit) {
    val c = Halo.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.ink)
            Text(if (open) "Chạm để thu gọn" else closed, style = MaterialTheme.typography.bodySmall, color = c.ink2)
        }
        Icon(
            painterResource(R.drawable.ic_halo_chevron),
            contentDescription = if (open) "Thu gọn" else "Mở rộng",
            tint = c.ink2,
            modifier = Modifier.size(20.dp).rotate(if (open) 270f else 90f),
        )
    }
}

/** A row that opens something to read: a title, a line under it, a chevron. */
@Composable
private fun OpenRow(title: String, detail: String, onClick: () -> Unit) {
    val c = Halo.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.ink)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.ink2)
        }
        Icon(painterResource(R.drawable.ic_halo_chevron), contentDescription = null, tint = c.ink2, modifier = Modifier.size(20.dp).rotate(90f))
    }
}

/** [SentExample] in a sheet over the page: read, then swiped away, with the page left where it was. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun SentSheet(onClose: () -> Unit, onShowPrompt: () -> Unit) {
    val c = Halo.colors
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        dragHandle = { androidx.compose.material3.BottomSheetDefaults.DragHandle(color = c.line) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("App gửi gì cho AI", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.ink)
            SentExample(onShowPrompt)
        }
    }
}

/** A titled box on the second surface, as the notes of this section are. */
@Composable
private fun NoteBox(title: String, tag: String? = null, content: @Composable () -> Unit) {
    val c = Halo.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface2)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.ink, modifier = Modifier.weight(1f))
            if (tag != null) Text(tag, style = MaterialTheme.typography.labelSmall, color = c.ink2)
        }
        content()
    }
}

/** The snippets of the example in [SentExample], and what a model answers for them. */
private val EXAMPLE_SNIPPETS = listOf("，三件套", "评价", "详情")
private const val EXAMPLE_REPLY = "[\"，bộ ba món\",\"Đánh giá\",\"Chi tiết\"]"

/**
 * What goes to the AI for one translation, explained on an example: the two parts (the system
 * prompt, the user's turn), the body as the chosen provider gets it, and the reply.
 */
@Composable
private fun SentExample(onShowPrompt: () -> Unit) {
    val settings = TranslateSettings.load(LocalContext.current)
    val c = Halo.colors
    val small = MaterialTheme.typography.bodySmall
    val mono = small.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)
    val turn = TranslateEngine.userTurn(EXAMPLE_SNIPPETS, settings.target)
    // The body as it is built for real, with the long system prompt named instead of written out.
    val body = remember(settings.provider) {
        runCatching {
            val request = AiApi.build(settings.provider.copy(apiKey = "API_KEY"), "<Hướng dẫn dịch + Quy tắc trả về>", turn)
            runCatching { org.json.JSONObject(request.body).toString(2).replace("\\/", "/") }.getOrDefault(request.body)
        }.getOrNull()
    }
    Hint(
        "Mỗi lần dịch, app gửi cho AI hai phần, nằm ở hai chỗ khác nhau trong cùng một yêu cầu. " +
            "Ví dụ dưới đây: màn hình có ba đoạn chữ ${EXAMPLE_SNIPPETS.joinToString(", ") { "\"$it\"" }}.",
    )
    NoteBox("1. Lệnh hệ thống", "system") {
        Text(
            "Luật chung, lần nào cũng gửi y như nhau, giống bản mô tả công việc giao cho AI. Gồm các đoạn nối liền nhau:",
            style = small, color = c.ink2,
        )
        Text(
            "• Hướng dẫn dịch: nội dung ô \"Nội dung\", bạn sửa được.\n" +
                "• Dịch tiếng lóng: thêm vào khi bật công tắc \"Dịch tiếng lóng\", không sửa được.\n" +
                "• Quy tắc trả về: khung \"Quy tắc trả về · Cố định\" ngay bên dưới ô đó, không sửa được.",
            style = small, color = c.ink,
        )
        Text(
            "Xem ở: Dịch AI › Câu lệnh gửi cho AI › chạm dòng \"Hướng dẫn dịch\" để mở.",
            style = small, color = c.ink2,
        )
        TextButton(onClick = onShowPrompt, contentPadding = PaddingValues(0.dp)) { Text("Mở Hướng dẫn dịch") }
    }
    NoteBox("2. Tin nhắn", "user") {
        Text(
            "Việc của lần này: các đoạn chữ vừa đọc được trên màn hình, viết thành một mảng JSON theo thứ tự đọc, " +
                "rồi tới một câu nhắc dịch cả mảng. Câu nhắc nằm sau mảng vì AI đọc nó cuối cùng trước khi trả lời: " +
                "thiếu nó, gặp đoạn mở đầu không phải chữ (dấu phẩy, đồng hồ, ký hiệu) AI dễ chép lại nguyên chữ gốc thay vì dịch.",
            style = small, color = c.ink2,
        )
        Text(turn, style = mono, color = c.ink)
    }
    if (body != null) {
        NoteBox("Yêu cầu gửi đi", settings.provider.preset.label) {
            Text(
                "Tên chỗ đặt hai phần tuỳ nhà cung cấp (OpenAI, DeepSeek: messages với role system và user; " +
                    "Gemini: systemInstruction và contents; Claude: system và messages). Đây là yêu cầu với nhà cung cấp đang chọn:",
                style = small, color = c.ink2,
            )
            Text(body, style = mono, color = c.ink)
            Text(
                "Chỗ ghi <Hướng dẫn dịch + Quy tắc trả về> là nguyên văn lệnh hệ thống ở mục 1 (viết tắt ở đây cho gọn).",
                style = small, color = c.ink2,
            )
        }
    }
    NoteBox("AI trả về") {
        Text(
            "Một mảng JSON cùng số đoạn, cùng thứ tự; app đặt từng bản dịch vào đúng chỗ đoạn gốc. Ví dụ khi dịch sang tiếng Việt:",
            style = small, color = c.ink2,
        )
        Text(EXAMPLE_REPLY, style = mono, color = c.ink)
    }
}

/** The opened prompt section: the editable instructions, what {{language}} becomes, the fixed rules. */
@Composable
private fun PromptEditor(prompt: String, edited: Boolean, onChange: (String) -> Unit) {
    val target = TranslateSettings.load(LocalContext.current).target
    val c = Halo.colors
    Hint("Gửi kèm mỗi lần dịch, với mọi nhà cung cấp. Sửa phần hướng dẫn để đổi văn phong, giữ nguyên thuật ngữ, cách xưng hô…")
    HaloField(
        label = "Nội dung",
        value = prompt,
        onChange = onChange,
        singleLine = false,
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface2)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(TranslateEngine.LANGUAGE_VAR, style = MaterialTheme.typography.titleSmall, color = c.accent)
        Text(
            "Chỗ nào ghi ${TranslateEngine.LANGUAGE_VAR} là ngôn ngữ bạn chọn ở mục \"Dịch sang\" phía trên " +
                "(hiện là ${target.label}). Khi gửi đi, app tự thay nó bằng \"${target.promptName}\", nên đổi " +
                "ngôn ngữ ở mục đó là xong, không phải sửa lại hướng dẫn.",
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
    }
    Hint("Để trống thì dùng hướng dẫn mặc định.")
    FormatRules()
    if (edited) {
        TextButton(
            onClick = { onChange(TranslateEngine.DEFAULT_PROMPT) },
            contentPadding = PaddingValues(0.dp),
        ) { Text("Khôi phục mặc định") }
    }
}

/** The reply format, appended to every prompt: shown so the user knows, not editable. */
@Composable
private fun FormatRules() {
    val c = Halo.colors
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surface2)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Quy tắc trả về", style = MaterialTheme.typography.titleSmall, color = c.ink, modifier = Modifier.weight(1f))
            Text("Cố định", style = MaterialTheme.typography.labelSmall, color = c.ink2)
        }
        Text(
            "App luôn nối phần này vào cuối câu lệnh: gửi các đoạn chữ dạng mảng JSON và yêu cầu AI trả về mảng JSON " +
                "đúng số lượng, đúng thứ tự. Thiếu phần này thì app không đọc được bản dịch, nên không sửa được.",
            style = MaterialTheme.typography.bodySmall, color = c.ink2,
        )
        Text(TranslateEngine.FORMAT_RULES, style = MaterialTheme.typography.bodySmall, color = c.ink)
    }
}

@Composable
private fun SourceSection() {
    val context = LocalContext.current
    val initial = remember { TranslateSettings.load(context) }
    var script by remember { mutableIntStateOf(initial.ocrScript) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HaloCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // One way only: the screen capture (no choice to make, just how it works).
            Hint(
                "Màn hình được lấy bằng quyền chụp màn hình: lần dịch đầu tiên Android hỏi, phiên được giữ tới khi tắt nút nổi " +
                    "(có biểu tượng chia sẻ màn hình trên thanh trạng thái). Chỉ chụp đúng lúc bạn bấm dịch; chữ được nhận dạng trên ảnh, ngay trên máy.",
            )
            Text("Loại chữ cần nhận dạng", style = MaterialTheme.typography.bodyLarge, color = Halo.colors.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    TranslateSettings.SCRIPT_AUTO to "Tự động",
                    TranslateSettings.SCRIPT_LATIN to "Latin (Anh, Pháp…)",
                    TranslateSettings.SCRIPT_CHINESE to "中文",
                ).forEach { (value, label) ->
                    ChoiceChip(label, value == script) {
                        script = value
                        TranslateSettings.setOcrScript(context, value)
                    }
                }
            }
            Hint(
                if (script == TranslateSettings.SCRIPT_AUTO) {
                    "Đọc cả chữ Latin và chữ Trung trên ảnh chụp (chậm hơn một chút so với chọn đúng một loại)."
                } else {
                    "Chỉ nhận dạng loại chữ đã chọn (bộ chữ Trung đọc được cả chữ Latin): nhanh nhất khi bạn biết trước ngôn ngữ."
                },
            )
        }
    }
}

// ---- Recognition models -------------------------------------------------------------------------

/**
 * Which text recognition models are on this phone (Play services keeps them, shared with other
 * apps, outside the APK), with a button to download a missing one and its progress. The Latin one
 * comes with the app's install; the Chinese one only when the user downloads it here.
 */
@Composable
private fun ModelsSection(refreshTick: Int) {
    val context = LocalContext.current
    val models = listOf(TranslateSettings.SCRIPT_LATIN to "Chữ Latin", TranslateSettings.SCRIPT_CHINESE to "Chữ Trung")
    // null: still checking; true / false: there or not; a progress while it downloads.
    val available = remember { mutableStateMapOf<Int, Boolean?>() }
    val progress = remember { mutableStateMapOf<Int, ScreenReader.ModelProgress>() }
    LaunchedEffect(refreshTick) {
        for ((script, _) in models) {
            if (progress[script]?.let { downloading(it.state) } == true) continue
            ScreenReader.modelAvailable(context, script) { available[script] = it }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Mô hình nhận dạng chữ trên máy")
        HaloCard(contentPadding = PaddingValues(vertical = 6.dp)) {
            models.forEach { (script, name) ->
                val p = progress[script]
                val there = available[script]
                val (detail, ok) = when {
                    p != null && downloading(p.state) -> downloadText(p) to null
                    p != null && p.state == ModuleInstallStatusUpdate.InstallState.STATE_FAILED -> "Tải không được: cần mạng và tài khoản Google trên máy" to false
                    there == true -> "Đã có trên máy" to true
                    there == false && script == TranslateSettings.SCRIPT_CHINESE -> "Chưa tải: bấm Tải về khi cần đọc chữ Trung trên ảnh" to null
                    there == false -> "Chưa có: Google Play services sẽ tự tải, hoặc tải ngay" to false
                    available.containsKey(script) -> "Không kiểm tra được (Google Play services?)" to null
                    else -> "Đang kiểm tra…" to null
                }
                CheckRow(name, detail, ok) {
                    // The Chinese one can be removed again (Play services deletes it once no app needs it).
                    if (there == true && script == TranslateSettings.SCRIPT_CHINESE && (p == null || !downloading(p.state))) {
                        SmallTonalButton("Gỡ") {
                            available[script] = false
                            ScreenReader.releaseModel(context, script) { taken ->
                                if (!taken) Toast.makeText(context, "Đã ngừng dùng bộ chữ Trung; Google Play services sẽ xoá khi có thể", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    if (there == false && (p == null || !downloading(p.state))) {
                        SmallTonalButton("Tải về") {
                            progress[script] = ScreenReader.ModelProgress(ModuleInstallStatusUpdate.InstallState.STATE_PENDING)
                            ScreenReader.downloadModel(context, script) { update ->
                                progress[script] = update
                                if (update.state == ModuleInstallStatusUpdate.InstallState.STATE_COMPLETED) {
                                    progress.remove(script)
                                    available[script] = true
                                }
                            }
                        }
                    }
                }
            }
        }
        Hint(
            "Các mô hình do Google Play services tải và lưu riêng, không nằm trong app (dùng chung với các app khác của " +
                "Google), cần mạng và tài khoản Google. Chữ Latin được tải tự động; chữ Trung chỉ tải khi bạn bấm Tải về, " +
                "và bấm Gỡ để bỏ đi (Play services xoá khi không app nào khác dùng). Play services tự cập nhật mô hình khi có bản mới. " +
                "Khi chưa có, chưa đọc được loại chữ đó trên màn hình.",
        )
    }
}

private fun downloading(state: Int) = state == ModuleInstallStatusUpdate.InstallState.STATE_PENDING ||
    state == ModuleInstallStatusUpdate.InstallState.STATE_DOWNLOADING ||
    state == ModuleInstallStatusUpdate.InstallState.STATE_INSTALLING ||
    state == ModuleInstallStatusUpdate.InstallState.STATE_DOWNLOAD_PAUSED

private fun downloadText(p: ScreenReader.ModelProgress): String {
    fun mb(bytes: Long) = String.format(Locale("vi"), "%.1f", bytes / 1_048_576.0)
    return when {
        p.state == ModuleInstallStatusUpdate.InstallState.STATE_INSTALLING -> "Đang cài…"
        p.state == ModuleInstallStatusUpdate.InstallState.STATE_DOWNLOAD_PAUSED -> "Tạm dừng (chờ mạng)"
        p.total > 0 -> "Đang tải ${p.downloaded * 100 / p.total}% · ${mb(p.downloaded)}/${mb(p.total)} MB"
        else -> "Đang chờ tải…"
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

/** A text field in the Settings' colours. */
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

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
import com.ctsfast.translate.ApiFormat
import com.ctsfast.translate.Languages
import com.ctsfast.translate.Providers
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

/** "Dịch AI": readiness, the AI provider and its API, the language, and how the screen is read. */
internal fun LazyListScope.translatePage(refreshTick: Int) {
    item { TranslateReadiness(refreshTick) }
    item { ProviderSection() }
    item { QuotaSection(refreshTick) }
    item { LanguageSection() }
    item { LookSection() }
    item { SourceSection() }
    item { ModelsSection(refreshTick) }
    item {
        Hint(
            "Khi bạn yêu cầu dịch, chữ đang hiện trên màn hình được gửi tới nhà cung cấp AI đã chọn, " +
                "bằng API key của bạn. Ô mật khẩu luôn được bỏ qua. Không có gì được gửi đi khi bạn không dịch.",
        )
    }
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
                if (apiReady) "${config.preset.label} · ${config.model.ifBlank { "không đặt model" }}" else "Chưa nhập API key (phần bên dưới)",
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
        Overline("Nhà cung cấp AI", trailing = preset.label, trailingColor = Halo.colors.ink)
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
                        val target = TranslateSettings.load(context).target
                        scope.launch {
                            val t0 = SystemClock.uptimeMillis()
                            val result = withContext(Dispatchers.IO) {
                                runCatching { TranslateEngine().translate(TEST_TEXTS, config, target) }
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
            "Câu lệnh hệ thống app soạn sẵn: dịch sang ngôn ngữ đã chọn, trả về mảng JSON (xem nguyên văn bên dưới).", mono,
        )
        GuideVariable(
            "{{prompt}}", "body",
            "Các đoạn chữ trên màn hình theo thứ tự đọc, là một mảng JSON viết thành chuỗi, ví dụ \"[\\\"Hello\\\",\\\"Settings\\\"]\".", mono,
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
        if (showSystem) Text(TranslateEngine.systemPrompt(target), style = mono, color = c.ink)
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

@Composable
private fun SourceSection() {
    val context = LocalContext.current
    val initial = remember { TranslateSettings.load(context) }
    var script by remember { mutableIntStateOf(initial.ocrScript) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Đọc màn hình")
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
private fun providerIcon(id: String): Int = when (id) {
    "deepseek" -> R.drawable.ic_provider_deepseek
    "openai" -> R.drawable.ic_provider_openai
    "gemini" -> R.drawable.ic_provider_gemini
    "claude" -> R.drawable.ic_provider_claude
    "openrouter" -> R.drawable.ic_provider_openrouter
    "groq" -> R.drawable.ic_provider_groq
    else -> R.drawable.ic_halo_sliders
}

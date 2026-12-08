// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.Context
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
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ctsfast.BuildConfig
import com.ctsfast.R
import com.ctsfast.diagnostics.GOOGLE_PACKAGE
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.diagnostics.TriggerHistory
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.trigger.TriggerConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** What the home page shows about the system and the settings, read once per refresh (see [rememberHomeStatus]). */
internal class HomeStatus(context: Context) {
    val translate = com.ctsfast.translate.TranslateSettings.load(context)
    /** The translation shows over other apps: it needs that permission (the floating button's too). */
    val translateCanShow = android.provider.Settings.canDrawOverlays(context)
    val assistant = SystemChecks.assistant(context)
    val google = SystemChecks.googleApp(context)
    val bubble = BubbleSettings.load(context)
    val config = TriggerConfig.load(context)
    val a11y = SystemChecks.accessibilityServiceEnabled(context)
    val historyCount = TriggerHistory.load(context).size
}

/** Read again on every [refreshTick] (resume, test trigger), and shared by every card of the home page. */
@Composable
internal fun rememberHomeStatus(refreshTick: Int): HomeStatus {
    val context = LocalContext.current
    return remember(refreshTick) { HomeStatus(context) }
}

internal fun LazyListScope.homePage(
    status: HomeStatus,
    power: BubblePower,
    onTestTrigger: () -> Unit,
    onNavigate: (SettingsPage?) -> Unit,
) {
    item {
        // The update card, when there is one, sits above the first card; nothing when there is none.
        Column {
            UpdateBanner()
            BubbleCard(status.bubble, power, onTestTrigger, onNavigate)
        }
    }
    item { ReadinessCard(status, power) }
    item { HomeMenu(status, onNavigate) }
    item { VersionLine() }
}

internal fun LazyListScope.assistantPage(refreshTick: Int) {
    item { AssistantCard(refreshTick) }
    item { GoogleCard(refreshTick) }
}

internal fun LazyListScope.guidePage() {
    item { GuideCard() }
}

/** The floating button at a glance: its orb, state and switch, a test call and the way to customise it. */
@Composable
private fun BubbleCard(bubble: BubbleSettings, power: BubblePower, onTestTrigger: () -> Unit, onNavigate: (SettingsPage?) -> Unit) {
    HaloCard(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // At rest the orb is dimmed, as the real button is when idle.
            Orb(56.dp, bubble, alpha = if (power.on) 1f else 0.6f)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Nút nổi", style = MaterialTheme.typography.titleMedium, color = Halo.colors.ink)
                if (power.on) StatusChip("Đang bật", Tone.SUCCESS) else StatusChip("Đang tắt · không tốn pin", Tone.NEUTRAL)
            }
            HaloSwitch(power.on, power::set, Modifier.semantics { contentDescription = "Bật nút nổi" })
        }
        Text(
            when (bubble.tapAction) {
                BubbleSettings.ACTION_CTS -> "Chạm bong bóng để mở Circle to Search ở bất kỳ đâu."
                BubbleSettings.ACTION_TRANSLATE -> "Chạm bong bóng để dịch màn hình bằng AI."
                BubbleSettings.ACTION_TEXT -> "Chạm bong bóng để dịch một câu bằng AI."
                BubbleSettings.ACTION_GEMINI -> "Chạm bong bóng để mở Gemini."
                else -> "Chạm bong bóng để mở cài đặt."
            } + " Giữ: ${BubbleSettings.actionVerb(bubble.longPress)}. Kéo xuống dấu X để tắt.",
            style = MaterialTheme.typography.bodyMedium,
            color = Halo.colors.ink2,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onTestTrigger,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) {
                Icon(painterResource(R.drawable.ic_halo_play), contentDescription = null, modifier = Modifier.size(18.dp))
                Text("Mở thử", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp))
            }
            FilledTonalButton(
                onClick = { onNavigate(SettingsPage.BUBBLE) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            ) { Text("Tuỳ chỉnh", style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** At-a-glance checklist: is everything in place for a fast CTS? */
@Composable
private fun ReadinessCard(status: HomeStatus, power: BubblePower) {
    val assistant = status.assistant
    val google = status.google
    val googleOk = google.installed && google.enabled
    val checks = listOf(assistant.isGoogle, googleOk, google.ignoringBatteryOptimizations, power.on)

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Sẵn sàng", trailing = "${checks.count { it == true }}/${checks.size}")
        HaloCard(contentPadding = PaddingValues(vertical = 6.dp)) {
            CheckRow(
                "Google là trợ lý mặc định",
                when (assistant.isGoogle) {
                    true -> null
                    false -> "Bắt buộc — CTS sẽ không mở được"
                    null -> "Không đọc được, hãy tự kiểm tra"
                },
                assistant.isGoogle,
            )
            CheckRow(
                "Google app",
                when {
                    !google.installed -> "Chưa cài"
                    !google.enabled -> "Đang bị tắt"
                    else -> google.versionName
                },
                googleOk,
            )
            CheckRow(
                "Google được chạy nền",
                when (google.ignoringBatteryOptimizations) {
                    true -> "Đã bỏ qua tối ưu pin"
                    false -> "Đang bị tối ưu pin — CTS có thể mở chậm"
                    null -> "Không xác định"
                },
                google.ignoringBatteryOptimizations,
            )
            CheckRow(
                "Nút nổi",
                if (power.on) "Đang bật" else "Đang tắt",
                if (power.on) true else null,
                action = if (power.on) null else {
                    { SmallTonalButton("Bật") { power.set(true) } }
                },
            )
        }
    }
}

@Composable
private fun HomeMenu(status: HomeStatus, onNavigate: (SettingsPage?) -> Unit) {
    val bubble = status.bubble
    val config = status.config
    val assistant = status.assistant
    val a11y = status.a11y
    val historyCount = status.historyCount

    val look = if (bubble.style == BubbleSettings.STYLE_CIRCLE) {
        when {
            bubble.edgeHidePct > 0 -> "ẩn vào mép"
            bubble.edgeHidePct < 0 -> "cách mép"
            else -> "bám mép"
        }
    } else {
        "thanh mép"
    }
    var resetting by rememberSaveable { mutableStateOf(false) }
    if (resetting) ResetSettingsDialog(onClose = { resetting = false })
    // Two groups like the system settings list: everyday settings, then history/help/advanced.
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        MenuGroup(
            "Cấu hình",
            listOf(
                MenuEntry(
                    R.drawable.ic_halo_bubble, true, SettingsPage.BUBBLE.title,
                    "${colorName(bubble.color) ?: "Màu tuỳ chỉnh"} · ${bubble.sizePct}% · $look",
                ) { onNavigate(SettingsPage.BUBBLE) },
                MenuEntry(
                    R.drawable.ic_halo_translate, true, SettingsPage.TRANSLATE.title,
                    when {
                        !status.translateCanShow -> "Dịch màn hình bằng AI · cần quyền hiển thị trên app khác"
                        !com.ctsfast.translate.TranslateSettings.configured(status.translate.provider) -> "Chưa nhập API key"
                        else -> "${status.translate.provider.preset.label} · sang ${status.translate.target.label}"
                    },
                ) { onNavigate(SettingsPage.TRANSLATE) },
                MenuEntry(
                    R.drawable.ic_halo_sparkle, true, SettingsPage.ASSISTANT.title,
                    when (assistant.isGoogle) {
                        true -> "Google là trợ lý mặc định"
                        false -> "Chưa đặt Google làm trợ lý mặc định"
                        null -> "Kiểm tra trợ lý mặc định và Google app"
                    },
                ) { onNavigate(SettingsPage.ASSISTANT) },
                MenuEntry(
                    R.drawable.ic_halo_bolt, true, SettingsPage.TRIGGER.title,
                    "${if (config.vibrate) "Rung nhẹ" else "Không rung"} · trễ tile ${config.tileDelayMs} ms",
                ) { onNavigate(SettingsPage.TRIGGER) },
                MenuEntry(
                    R.drawable.ic_halo_battery, true, SettingsPage.ACCESSIBILITY.title,
                    if (a11y) "Dịch vụ trợ năng đang bật" else "Không bắt buộc khi dùng nút nổi",
                ) { onNavigate(SettingsPage.ACCESSIBILITY) },
                MenuEntry(
                    R.drawable.ic_halo_palette, true, SettingsPage.APPEARANCE.title,
                    appearanceSummary(),
                ) { onNavigate(SettingsPage.APPEARANCE) },
            ),
        )
        MenuGroup(
            "Khác",
            listOf(
                MenuEntry(
                    R.drawable.ic_halo_history, false, SettingsPage.HISTORY.title,
                    if (historyCount == 0) "Chưa có lần gọi nào" else "$historyCount lần gần nhất",
                ) { onNavigate(SettingsPage.HISTORY) },
                MenuEntry(
                    R.drawable.ic_halo_info, false, SettingsPage.GUIDE.title,
                    "Cách gọi CTS nhanh nhất, đo độ trễ",
                ) { onNavigate(SettingsPage.GUIDE) },
                MenuEntry(
                    R.drawable.ic_halo_sliders, false, SettingsPage.ADVANCED.title,
                    "Attribution tag, flags · thử nghiệm",
                ) { onNavigate(SettingsPage.ADVANCED) },
                MenuEntry(
                    R.drawable.ic_halo_reset, false, "Đặt lại cài đặt",
                    "Đưa mọi cài đặt về mặc định",
                ) { resetting = true },
            ),
        )
    }
}

@Composable
private fun AssistantCard(refreshTick: Int) {
    val context = LocalContext.current
    val status = remember(refreshTick) { SystemChecks.assistant(context) }
    var details by rememberSaveable { mutableStateOf(false) }
    Section("Trợ lý số mặc định", "Bắt buộc là Google thì CTS mới mở được") {
        when (status.isGoogle) {
            true -> StatusLine("Trạng thái", "Google", true)
            false -> StatusLine("Trạng thái", "KHÔNG phải Google", false)
            null -> StatusLine("Trạng thái", "Không đọc được (ROM chặn)", null)
        }
        if (details) {
            Text(
                "assistant = ${status.assistant ?: "—"}\nvoice_interaction_service = ${status.voiceInteractionService ?: "—"}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (status.isGoogle != true) {
                Button(onClick = { SystemChecks.openDefaultAppsSettings(context) }) { Text("Chọn trợ lý mặc định") }
            }
            TextButton(onClick = { details = !details }) { Text(if (details) "Ẩn chi tiết" else "Xem chi tiết") }
        }
    }
}

@Composable
private fun GoogleCard(refreshTick: Int) {
    val context = LocalContext.current
    val g = remember(refreshTick) { SystemChecks.googleApp(context) }
    val df = remember { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()) }
    Section("Google app", "Yếu tố quyết định tốc độ mở CTS") {
        if (!g.installed) {
            StatusLine("Google app", "Chưa cài", false)
            return@Section
        }
        StatusLine("Phiên bản", "${g.versionName} · ${df.format(Date(g.lastUpdateTime))}", g.enabled)
        StatusLine(
            "Đang chạy",
            when (g.running) {
                true -> "Có"
                false -> "Không"
                null -> "Không xác định"
            },
            g.running,
        )
        StatusLine("Bị force-stop", if (g.stopped) "Có" else "Không", !g.stopped)
        StatusLine(
            "Bỏ qua tối ưu pin",
            when (g.ignoringBatteryOptimizations) {
                true -> "Có"
                false -> "Không"
                null -> "Không xác định"
            },
            g.ignoringBatteryOptimizations,
        )
        Hint(
            "Trong chi tiết app Google: pin \"Không hạn chế\", bật Tự khởi động, cho phép chạy nền. " +
                "Nếu Google bị điện thoại dọn khỏi bộ nhớ, lần mở CTS đầu tiên sẽ chậm."
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { SystemChecks.openAppDetails(context, GOOGLE_PACKAGE) }) { Text("Chi tiết app Google") }
            OutlinedButton(onClick = { SystemChecks.openBatteryOptimizationSettings(context) }) { Text("Tối ưu pin") }
        }
    }
}

@Composable
private fun GuideCard() = Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
    Section("Các cách gọi CTS, từ nhanh đến chậm") {
        Text(
            "1. Nút nổi (hoặc nút trợ năng): không mở activity nào, app luôn sẵn sàng. Nút nổi không cần trợ năng " +
                "nên không làm app ngân hàng chặn.\n\n" +
                "2. Gán mở app \"CTS Fast\" vào cử chỉ, phím tắt hoặc quả cầu nổi: CTS chụp đúng màn hình đang mở. " +
                "Thanh cạnh bên của một số điện thoại có thể mở app chậm từ lần thứ hai.\n\n" +
                "3. Tile Quick Settings: phải chờ panel thu lại (delay tile trong \"Khi gọi CTS\").\n\n" +
                "Bấm icon ở màn hình chính thì CTS sẽ chụp launcher.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Section("Nút nổi") {
        Text(
            "Chạm: mở CTS · Giữ: mở cài đặt, hoặc mở bảng Gemini (Ask Gemini, có nút Live) nếu chọn ở Bong bóng → Hành vi · " +
                "Kéo: di chuyển (tự hít vào mép gần nhất).\n\n" +
                "Kéo nút xuống dấu X hiện ở cuối màn hình rồi thả (hoặc hất mạnh nút về phía X) để tắt nút nổi, " +
                "giống bong bóng chat Messenger. Bỏ được ở Bong bóng → Hành vi.\n\n" +
                "Khi bật, nút không chạy timer hay quét gì, chỉ giữ app trong bộ nhớ; tắt là giải phóng hoàn toàn. " +
                "Bật/tắt nhanh: nút \"Tắt\" trên thông báo, ô \"Nút nổi CTS\" trong Trung tâm điều khiển, " +
                "hoặc giữ icon app → \"Bật/tắt nút nổi\".\n\n" +
                "App ngân hàng thường chỉ tự ẩn nút nổi khi bạn ở trong app đó, không chặn như với trợ năng.",
            style = MaterialTheme.typography.bodyMedium,
            color = Halo.colors.ink,
        )
    }
    Section("Mở màn hình cài đặt này") {
        Text(
            "Giữ icon app → \"Cài đặt\", giữ nút nổi (khi chưa đổi thành Gemini), chạm vào thông báo của nút nổi, hoặc giữ tile.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Section("Đo độ trễ phía Google") {
        Text(
            "adb logcat | grep -iE \"omni|CTSFast|VoiceInteraction\"",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        Hint("\"Omni invocation failed: not enabled\" nghĩa là Google chưa bật CTS cho máy/tài khoản này (có thể chỉ tạm thời sau khi Google vừa cập nhật).")
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ctsfast.diagnostics.GOOGLE_PACKAGE
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.diagnostics.TriggerHistory
import com.ctsfast.entry.bubble.Bubble
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.trigger.TriggerConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.homePage(
    refreshTick: Int,
    onTestTrigger: () -> Unit,
    onNavigate: (SettingsPage?) -> Unit,
) {
    item { ReadinessCard(refreshTick, onTestTrigger, onNavigate) }
    item { HomeMenu(refreshTick, onNavigate) }
}

internal fun LazyListScope.assistantPage(refreshTick: Int) {
    item { AssistantCard(refreshTick) }
    item { GoogleCard(refreshTick) }
}

internal fun LazyListScope.guidePage() {
    item { GuideCard() }
}

/** At-a-glance checklist: is everything in place for a fast CTS? */
@Composable
private fun ReadinessCard(refreshTick: Int, onTestTrigger: () -> Unit, onNavigate: (SettingsPage?) -> Unit) {
    val context = LocalContext.current
    val assistant = remember(refreshTick) { SystemChecks.assistant(context) }
    val google = remember(refreshTick) { SystemChecks.googleApp(context) }
    val bubbleOn = remember(refreshTick) { Bubble.isRunning }

    Section("Sẵn sàng?") {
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
                else -> "Phiên bản ${google.versionName}"
            },
            google.installed && google.enabled,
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
            if (bubbleOn) "Đang bật" else "Đang tắt — bật để gọi CTS nhanh nhất",
            if (bubbleOn) true else null,
        )
        HorizontalDivider()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onTestTrigger) { Text("Test trigger") }
            if (!bubbleOn) OutlinedButton(onClick = { onNavigate(SettingsPage.BUBBLE) }) { Text("Thiết lập nút nổi") }
        }
        Hint("Test trigger gọi CTS ngay trên màn hình này. Kết quả xem ở Lịch sử trigger.")
    }
}

@Composable
private fun HomeMenu(refreshTick: Int, onNavigate: (SettingsPage?) -> Unit) {
    val context = LocalContext.current
    val bubbleOn = remember(refreshTick) { Bubble.isRunning }
    val bubble = remember(refreshTick) { BubbleSettings.load(context) }
    val config = remember(refreshTick) { TriggerConfig.load(context) }
    val assistant = remember(refreshTick) { SystemChecks.assistant(context) }
    val a11y = remember(refreshTick) { SystemChecks.accessibilityServiceEnabled(context) }
    val historyCount = remember(refreshTick) { TriggerHistory.load(context).size }

    val styleName = if (bubble.style == BubbleSettings.STYLE_CIRCLE) "Bong bóng tròn" else "Thanh mép"
    // Two groups like the system settings list: everyday settings, then history/help/advanced.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    MenuGroup(
        listOf(
            MenuEntry(
                Icons.Filled.Search, Color(0xFF1A73E8), SettingsPage.BUBBLE.title,
                if (bubbleOn) "Đang bật · $styleName" else "Đang tắt · $styleName",
            ) { onNavigate(SettingsPage.BUBBLE) },
            MenuEntry(
                Icons.Filled.Star, Color(0xFFF5A00F), SettingsPage.ASSISTANT.title,
                when (assistant.isGoogle) {
                    true -> "Google là trợ lý mặc định"
                    false -> "Chưa đặt Google làm trợ lý mặc định"
                    null -> "Kiểm tra trợ lý mặc định và Google app"
                },
            ) { onNavigate(SettingsPage.ASSISTANT) },
            MenuEntry(
                Icons.Filled.PlayArrow, Color(0xFFE8505B), SettingsPage.TRIGGER.title,
                "Rung ${if (config.vibrate) "bật" else "tắt"} · delay tile ${config.tileDelayMs} ms",
            ) { onNavigate(SettingsPage.TRIGGER) },
            MenuEntry(
                Icons.Filled.Person, Color(0xFF34A853), SettingsPage.ACCESSIBILITY.title,
                if (a11y) "Dịch vụ trợ năng đang bật" else "Không bắt buộc khi dùng nút nổi",
            ) { onNavigate(SettingsPage.ACCESSIBILITY) },
        )
    )
    MenuGroup(
        listOf(
            MenuEntry(
                Icons.AutoMirrored.Filled.List, Color(0xFF8E59D9), SettingsPage.HISTORY.title,
                if (historyCount == 0) "Chưa có lần gọi nào" else "$historyCount lần gần nhất",
            ) { onNavigate(SettingsPage.HISTORY) },
            MenuEntry(
                Icons.Filled.Info, Color(0xFF14A3B8), SettingsPage.GUIDE.title,
                "Cách gọi CTS nhanh nhất, đo độ trễ",
            ) { onNavigate(SettingsPage.GUIDE) },
            MenuEntry(
                Icons.Filled.Build, Color(0xFF7A869A), SettingsPage.ADVANCED.title,
                "Attribution tag, flags — chỉ để thử nghiệm",
            ) { onNavigate(SettingsPage.ADVANCED) },
        )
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
            null -> StatusLine("Trạng thái", "không đọc được (ROM chặn)", null)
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
            StatusLine("Google app", "chưa cài", false)
            return@Section
        }
        StatusLine("Phiên bản", "${g.versionName} · ${df.format(Date(g.lastUpdateTime))}", g.enabled)
        StatusLine(
            "Đang chạy",
            when (g.running) {
                true -> "có"
                false -> "không"
                null -> "không xác định"
            },
            g.running,
        )
        StatusLine("Bị force-stop", if (g.stopped) "có" else "không", !g.stopped)
        StatusLine(
            "Bỏ qua tối ưu pin",
            when (g.ignoringBatteryOptimizations) {
                true -> "có"
                false -> "không"
                null -> "không xác định"
            },
            g.ignoringBatteryOptimizations,
        )
        Hint(
            "Trong chi tiết app Google: pin \"Không hạn chế\", bật Tự khởi động, cho phép chạy nền. " +
                "Nếu Google bị OriginOS đóng băng, lần mở CTS đầu tiên sẽ chậm."
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { SystemChecks.openAppDetails(context, GOOGLE_PACKAGE) }) { Text("Chi tiết app Google") }
            OutlinedButton(onClick = { SystemChecks.openBatteryOptimizationSettings(context) }) { Text("Tối ưu pin") }
        }
    }
}

@Composable
private fun GuideCard() = Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Section("Các cách gọi CTS, từ nhanh đến chậm") {
        Text(
            "1. Nút nổi (hoặc nút trợ năng): không mở activity nào, app luôn sẵn sàng. Nút nổi không cần trợ năng " +
                "nên không làm app ngân hàng chặn.\n\n" +
                "2. Gán mở app \"CTS Fast\" vào cử chỉ, phím tắt hoặc quả cầu nổi: CTS chụp đúng màn hình đang mở. " +
                "Thanh cạnh bên của OriginOS có thể mở app chậm từ lần thứ hai.\n\n" +
                "3. Tile Quick Settings: phải chờ panel thu lại (delay tile trong \"Khi gọi CTS\").\n\n" +
                "Bấm icon ở màn hình chính thì CTS sẽ chụp launcher.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Section("Mở màn hình cài đặt này") {
        Text(
            "Giữ icon app → \"Cài đặt\", giữ nút nổi, chạm vào thông báo của nút nổi, hoặc giữ tile.",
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

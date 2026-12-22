// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import com.ctsfast.diagnostics.GOOGLE_PACKAGE
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.diagnostics.TriggerHistory
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.trigger.TriggerConfig

/** What the home page shows about the system and the settings, read once per refresh (see [rememberHomeStatus]). */
internal class HomeStatus(context: Context) {
    /** The AI "Dịch câu" translates with. */
    val ai = com.ctsfast.translate.TranslateSettings.load(context).provider
    /** How many contexts "Dịch câu" has to pick from. */
    val contexts = com.ctsfast.translate.TranslateSettings.contexts(context).size
    /** "Ghi nhớ câu cần dịch". */
    val remembersText = com.ctsfast.translate.TranslateSettings.remembersText(context)
    val assistant = SystemChecks.assistant(context)
    val google = SystemChecks.googleApp(context)
    val bubble = BubbleSettings.load(context)
    val config = TriggerConfig.load(context)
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
    item { ReadinessCard(status, power, onNavigate) }
    item { HomeMenu(status, onNavigate) }
    item { VersionLine() }
}

/** The floating button at a glance: its orb, state and switch, a test call and the way to customise it. */
/** In the card's line of what a tap does: "Menu nhanh" (not an action of its own). */
private const val MENU = -1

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
            when (if (bubble.menu) MENU else bubble.tapAction) {
                MENU -> "Chạm bong bóng để mở menu nhanh."
                BubbleSettings.ACTION_CTS -> "Chạm bong bóng để mở Circle to Search ở bất kỳ đâu."
                BubbleSettings.ACTION_TEXT -> "Chạm bong bóng để dịch một câu bằng AI."
                BubbleSettings.ACTION_GEMINI -> "Chạm bong bóng để mở Gemini."
                BubbleSettings.ACTION_NONE -> "Chạm bong bóng: không làm gì."
                else -> "Chạm bong bóng để mở cài đặt."
            } + (if (bubble.doubleTap != BubbleSettings.ACTION_NONE) " Chạm đúp: ${BubbleSettings.actionVerb(bubble.doubleTap)}." else "") +
                " Giữ: ${BubbleSettings.actionVerb(bubble.longPress)}. Kéo xuống dấu X để tắt.",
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

/**
 * At-a-glance checklist: is everything in place for a fast CTS? Each row has the button to its own
 * settings: the fix when something is wrong ("Chọn", "Cài", "Bật", "Sửa"), "Mở" otherwise.
 */
@Composable
private fun ReadinessCard(status: HomeStatus, power: BubblePower, onNavigate: (SettingsPage?) -> Unit) {
    val context = LocalContext.current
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
                action = {
                    SmallTonalButton(if (assistant.isGoogle == true) "Mở" else "Chọn") { SystemChecks.openDefaultAppsSettings(context) }
                },
            )
            CheckRow(
                "Google app",
                when {
                    !google.installed -> "Chưa cài"
                    !google.enabled -> "Đang bị tắt"
                    else -> google.versionName
                },
                googleOk,
                action = {
                    when {
                        !google.installed -> SmallTonalButton("Cài") { SystemChecks.openPlayStore(context, GOOGLE_PACKAGE) }
                        !google.enabled -> SmallTonalButton("Bật") { SystemChecks.openAppDetails(context, GOOGLE_PACKAGE) }
                        // Its page on Play: where it is updated.
                        else -> SmallTonalButton("Mở") { SystemChecks.openPlayStore(context, GOOGLE_PACKAGE) }
                    }
                },
            )
            CheckRow(
                "Google được chạy nền",
                when (google.ignoringBatteryOptimizations) {
                    true -> "Đã bỏ qua tối ưu pin"
                    false -> "Đang bị tối ưu pin — CTS có thể mở chậm"
                    null -> "Không xác định"
                },
                google.ignoringBatteryOptimizations,
                // The Google app's own page, where its battery use is set ("Không hạn chế").
                action = if (google.installed) {
                    {
                        SmallTonalButton(if (google.ignoringBatteryOptimizations == false) "Sửa" else "Mở") {
                            SystemChecks.openAppDetails(context, GOOGLE_PACKAGE)
                        }
                    }
                } else {
                    null
                },
            )
            CheckRow(
                "Nút nổi",
                if (power.on) "Đang bật" else "Đang tắt",
                if (power.on) true else null,
                action = {
                    if (power.on) SmallTonalButton("Mở") { onNavigate(SettingsPage.BUBBLE) } else SmallTonalButton("Bật") { power.set(true) }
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
    val historyCount = status.historyCount

    val look = if (BubbleSettings.isRound(bubble.style)) {
        when {
            bubble.edgeHidePct > 0 -> "ẩn vào mép"
            bubble.edgeHidePct < 0 -> "cách mép"
            else -> "bám mép"
        }
    } else {
        "thanh mép"
    }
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
                    R.drawable.ic_halo_translate, true, SettingsPage.AI_PROVIDER.title,
                    if (com.ctsfast.translate.TranslateSettings.configured(status.ai)) {
                        "${status.ai.preset.label} · ${status.ai.model.ifBlank { "không đặt model" }} · cho Dịch câu"
                    } else {
                        "Chưa nhập API key: cần cho Dịch câu"
                    },
                ) { onNavigate(SettingsPage.AI_PROVIDER) },
                MenuEntry(
                    R.drawable.ic_halo_note, true, SettingsPage.TEXT_TRANSLATE.title,
                    (if (status.remembersText) "Ghi nhớ câu" else "Không ghi nhớ câu") + " · " +
                        (if (status.contexts == 0) "chưa có ngữ cảnh" else "${status.contexts} ngữ cảnh"),
                ) { onNavigate(SettingsPage.TEXT_TRANSLATE) },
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
                    "${if (config.vibrate) "Rung nhẹ" else "Không rung"} · chờ ô ${config.tileDelayMs} ms",
                ) { onNavigate(SettingsPage.TRIGGER) },
                MenuEntry(
                    R.drawable.ic_halo_tiles, true, SettingsPage.TILES.title,
                    "Thêm ô CTS, Dịch câu, Gemini, Nút nổi",
                ) { onNavigate(SettingsPage.TILES) },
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
                    "Cách gọi CTS, dùng nút nổi, câu hỏi hay gặp",
                ) { onNavigate(SettingsPage.GUIDE) },
                MenuEntry(
                    R.drawable.ic_halo_sliders, false, SettingsPage.ADVANCED.title,
                    "Nút nổi gọi như mở app, attribution tag, flags",
                ) { onNavigate(SettingsPage.ADVANCED) },
                MenuEntry(
                    R.drawable.ic_halo_download, false, SettingsPage.ABOUT.title,
                    "Phiên bản ${com.ctsfast.BuildConfig.VERSION_NAME}" +
                        (com.ctsfast.update.Updater.available?.let { " · có bản mới ${it.version}" } ?: ""),
                ) { onNavigate(SettingsPage.ABOUT) },
                MenuEntry(
                    R.drawable.ic_halo_reset, false, SettingsPage.RESET.title,
                    "Đưa mọi cài đặt về mặc định",
                ) { onNavigate(SettingsPage.RESET) },
            ),
        )
    }
}


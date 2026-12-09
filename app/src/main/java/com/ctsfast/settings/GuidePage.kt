// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ctsfast.entry.bubble.BubbleSettings

internal fun LazyListScope.guidePage(onNavigate: (SettingsPage?) -> Unit) {
    item { GuideCard(onNavigate) }
}

/**
 * "Hướng dẫn": short rows, one idea each. The ways to call CTS ranked by speed, what the floating
 * button does (as set now), where to turn it on and off and open these settings, and two common
 * questions. The latency command for developers comes last.
 */
@Composable
private fun GuideCard(onNavigate: (SettingsPage?) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
    val context = LocalContext.current
    val bubble = remember { BubbleSettings.load(context) }

    GuideGroup("Cách gọi CTS") {
        GuideStep(1, "Nút nổi", "Chạm bong bóng trên bất kỳ màn hình nào", "Nhanh nhất", Tone.SUCCESS)
        GroupDivider()
        GuideStep(2, "Cử chỉ hoặc phím tắt", "Gán \"mở app CTS Fast\" vào cử chỉ, phím tắt của máy", "Nhanh", Tone.SUCCESS)
        GroupDivider()
        GuideStep(3, "Ô Circle to Search", "Trong Trung tâm điều khiển, phải chờ bảng thu lại", "Chậm hơn", Tone.NEUTRAL)
        GroupDivider()
        GuideNote("Đừng bấm icon app ở màn hình chính: CTS sẽ tìm trên chính màn hình chính.")
    }

    GuideGroup("Dùng nút nổi") {
        GuideLine("Chạm", BubbleSettings.actionVerb(bubble.tapAction))
        GuideLine("Chạm đúp", BubbleSettings.actionVerb(bubble.doubleTap))
        GuideLine("Giữ", BubbleSettings.actionVerb(bubble.longPress))
        GuideLine("Kéo", "di chuyển nút")
        GuideLine("Kéo xuống dấu X", "tắt nút nổi")
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
            SmallTonalButton("Đổi thao tác") { onNavigate(SettingsPage.BUBBLE_ACTIONS) }
        }
    }

    GuideGroup("Bật, tắt nút nổi") {
        GuideBullet("Nút \"Tắt\" trên thông báo của nút nổi")
        GuideBullet("Ô \"Nút nổi CTS\" trong Trung tâm điều khiển")
        GuideBullet("Giữ icon app → \"Bật/tắt nút nổi\"")
    }

    GuideGroup("Mở trang cài đặt này") {
        GuideBullet("Giữ icon app → \"Cài đặt\"")
        GuideBullet("Chạm vào thông báo của nút nổi")
        GuideBullet("Giữ ô Circle to Search")
    }

    GuideGroup("Hay hỏi") {
        GuideAnswer("Nút nổi có tốn pin không?", "Không. Nút không chạy gì ngầm, chỉ giữ app sẵn sàng. Tắt nút là app nghỉ hẳn.")
        GroupDivider()
        GuideAnswer("App ngân hàng có chặn không?", "Không. CTS Fast không dùng trợ năng. Có app chỉ tự ẩn nút nổi khi bạn đang ở trong app đó.")
    }

    Section("Đo độ trễ (cho nhà phát triển)") {
        Text(
            "adb logcat | grep -iE \"omni|CTSFast|VoiceInteraction\"",
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        Hint("\"Omni invocation failed: not enabled\": Google chưa bật CTS cho máy này, thường chỉ tạm thời sau khi Google cập nhật.")
    }
}

/** A heading, then a card of rows. */
@Composable
private fun GuideGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline(title)
        HaloCard(contentPadding = PaddingValues(vertical = 6.dp)) { content() }
    }
}

/** A way to call CTS: its rank in a round badge, what it is, a line on it, and how fast it is. */
@Composable
private fun GuideStep(rank: Int, title: String, detail: String, speed: String, tone: Tone) {
    val c = Halo.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(c.accentSoft), contentAlignment = Alignment.Center) {
            Text("$rank", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = c.accent)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = c.ink)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.ink2)
        }
        StatusChip(speed, tone)
    }
}

/** A gesture and what it does: "Chạm" on the left, "mở CTS" on the right. */
@Composable
private fun GuideLine(gesture: String, does: String) {
    val c = Halo.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(gesture, style = MaterialTheme.typography.bodyMedium, color = c.ink2, modifier = Modifier.weight(1f))
        Text(
            does.replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = c.ink,
            textAlign = TextAlign.End,
        )
    }
}

/** One short item of a list. */
@Composable
private fun GuideBullet(text: String) {
    val c = Halo.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("•", style = MaterialTheme.typography.bodyMedium, color = c.accent)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = c.ink)
    }
}

/** A question in bold, its short answer under it. */
@Composable
private fun GuideAnswer(question: String, answer: String) {
    val c = Halo.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(question, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = c.ink)
        Text(answer, style = MaterialTheme.typography.bodyMedium, color = c.ink2)
    }
}

/** A tip at the foot of a card, in small type. */
@Composable
private fun GuideNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Halo.colors.ink2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
}

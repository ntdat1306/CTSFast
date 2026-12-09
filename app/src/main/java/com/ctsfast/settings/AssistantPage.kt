// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ctsfast.diagnostics.GOOGLE_PACKAGE
import com.ctsfast.diagnostics.SystemChecks
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.assistantPage(refreshTick: Int) {
    item { AssistantCard(refreshTick) }
    item { GoogleCard(refreshTick) }
}

/**
 * "Trợ lý mặc định": one row that says whether Google is it, with the button to change it. The
 * system's raw values are behind "Xem giá trị hệ thống" for when something looks off.
 */
@Composable
private fun AssistantCard(refreshTick: Int) {
    val context = LocalContext.current
    val status = remember(refreshTick) { SystemChecks.assistant(context) }
    var details by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Trợ lý mặc định")
        HaloCard(contentPadding = PaddingValues(vertical = 6.dp)) {
            CheckRow(
                when (status.isGoogle) {
                    true -> "Google là trợ lý mặc định"
                    false -> "Trợ lý mặc định chưa phải Google"
                    null -> "Không đọc được trợ lý mặc định"
                },
                when (status.isGoogle) {
                    true -> "CTS mở được"
                    false -> "Bắt buộc phải là Google thì CTS mới mở"
                    null -> "Máy này chặn việc đọc, hãy tự kiểm tra"
                },
                status.isGoogle,
                action = {
                    SmallTonalButton(if (status.isGoogle == true) "Mở" else "Chọn") { SystemChecks.openDefaultAppsSettings(context) }
                },
            )
            GroupDivider()
            if (details) {
                Text(
                    "assistant\n${status.assistant ?: "—"}\n\nvoice_interaction_service\n${status.voiceInteractionService ?: "—"}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = Halo.colors.ink2,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                )
            }
            TextButton(onClick = { details = !details }, modifier = Modifier.padding(horizontal = 6.dp)) {
                Text(if (details) "Ẩn giá trị hệ thống" else "Xem giá trị hệ thống")
            }
        }
    }
}

/**
 * "Google app": what decides how fast CTS opens, one row each with its fix: the version (updated on
 * Play), the battery limit and whether it was force-stopped (both on the app's own page).
 */
@Composable
private fun GoogleCard(refreshTick: Int) {
    val context = LocalContext.current
    val g = remember(refreshTick) { SystemChecks.googleApp(context) }
    val df = remember { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Google app")
        HaloCard(contentPadding = PaddingValues(vertical = 6.dp)) {
            if (!g.installed) {
                CheckRow("Chưa cài Google app", "Cần có Google app thì CTS mới mở", false, action = {
                    SmallTonalButton("Cài") { SystemChecks.openPlayStore(context, GOOGLE_PACKAGE) }
                })
                return@HaloCard
            }
            CheckRow(
                if (g.enabled) "Phiên bản ${shortVersion(g.versionName.orEmpty())}" else "Google app đang bị tắt",
                if (g.enabled) "Cập nhật ngày ${df.format(Date(g.lastUpdateTime))}" else "Bật lại thì CTS mới mở",
                g.enabled,
                action = {
                    if (g.enabled) {
                        SmallTonalButton("Cập nhật") { SystemChecks.openPlayStore(context, GOOGLE_PACKAGE) }
                    } else {
                        SmallTonalButton("Bật") { SystemChecks.openAppDetails(context, GOOGLE_PACKAGE) }
                    }
                },
            )
            GroupDivider()
            CheckRow(
                "Chạy nền",
                when (g.ignoringBatteryOptimizations) {
                    true -> "Không bị hạn chế pin"
                    false -> "Đang bị tối ưu pin, CTS có thể mở chậm"
                    null -> "Không đọc được"
                },
                g.ignoringBatteryOptimizations,
                action = {
                    SmallTonalButton(if (g.ignoringBatteryOptimizations == false) "Sửa" else "Mở") {
                        SystemChecks.openAppDetails(context, GOOGLE_PACKAGE)
                    }
                },
            )
            GroupDivider()
            CheckRow(
                "Bị buộc dừng",
                if (g.stopped) "Có, lần mở CTS tới sẽ chậm hơn" else "Không",
                !g.stopped,
                action = if (g.stopped) {
                    { SmallTonalButton("Mở") { SystemChecks.openAppDetails(context, GOOGLE_PACKAGE) } }
                } else {
                    null
                },
            )
        }
        Hint(
            "Để CTS mở nhanh: trong trang của Google app, đặt pin là \"Không hạn chế\". " +
                "Máy Xiaomi, Oppo, vivo… bật thêm \"Tự khởi động\".",
        )
    }
}

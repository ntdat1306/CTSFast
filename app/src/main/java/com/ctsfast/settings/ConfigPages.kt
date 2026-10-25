// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.TriggerAccessibilityService
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TriggerConfig
import kotlin.math.roundToInt

internal fun LazyListScope.triggerPage() {
    item { TriggerCard() }
}

internal fun LazyListScope.accessibilityPage(refreshTick: Int) {
    item { AccessibilityCard(refreshTick) }
}

internal fun LazyListScope.advancedPage() {
    item { AdvancedCard() }
}

@Composable
private fun TriggerCard() {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    var launchDelay by remember {
        mutableFloatStateOf(prefs.getInt(TriggerConfig.KEY_LAUNCH_DELAY, TriggerConfig.DEFAULT_LAUNCH_DELAY).toFloat())
    }
    var tileDelay by remember {
        mutableFloatStateOf(prefs.getInt(TriggerConfig.KEY_TILE_DELAY, TriggerConfig.DEFAULT_TILE_DELAY).toFloat())
    }
    var vibrate by remember { mutableStateOf(prefs.getBoolean(TriggerConfig.KEY_VIBRATE, TriggerConfig.DEFAULT_VIBRATE)) }
    val delayRange = 0..TriggerConfig.MAX_DELAY

    Section("Khi gọi CTS") {
        SwitchRow(
            title = "Rung nhẹ khi thành công",
            checked = vibrate,
            onChange = {
                vibrate = it
                prefs.edit().putBoolean(TriggerConfig.KEY_VIBRATE, it).apply()
            },
        )
        SliderRow(
            "Delay khi mở app", "${launchDelay.roundToInt()} ms", launchDelay, delayRange, step = 10f,
            onChange = { launchDelay = it },
            onDone = { prefs.edit().putInt(TriggerConfig.KEY_LAUNCH_DELAY, launchDelay.roundToInt()).apply() },
        )
        SliderRow(
            "Delay của tile", "${tileDelay.roundToInt()} ms", tileDelay, delayRange, step = 10f,
            onChange = { tileDelay = it },
            onDone = { prefs.edit().putInt(TriggerConfig.KEY_TILE_DELAY, tileDelay.roundToInt()).apply() },
        )
        Hint("Delay của tile là thời gian chờ panel Quick Settings thu lại trước khi CTS chụp màn hình.")
    }
}

@Composable
private fun AccessibilityCard(refreshTick: Int) {
    val context = LocalContext.current
    val a11yEnabled = remember(refreshTick) { SystemChecks.accessibilityServiceEnabled(context) }
    val battery = remember(refreshTick) { SystemChecks.ignoringBatteryOptimizations(context, context.packageName) }
    Section("Trợ năng & chạy nền", "Không bắt buộc nếu dùng nút nổi") {
        StatusLine(
            "Dịch vụ trợ năng",
            when {
                a11yEnabled && TriggerAccessibilityService.running -> "đã bật, đang chạy"
                a11yEnabled -> "đã bật"
                else -> "chưa bật"
            },
            if (a11yEnabled) true else null,
        )
        StatusLine(
            "CTS Fast bỏ qua tối ưu pin",
            when (battery) {
                true -> "có"
                false -> "không"
                null -> "không xác định"
            },
            battery,
        )
        Hint(
            "Trợ năng cho phép gọi CTS bằng nút/phím tắt trợ năng, nhưng nhiều app ngân hàng từ chối chạy khi nó bật. " +
                "Dù dùng cách nào, hãy tắt tối ưu pin, bật Tự khởi động và khoá CTS Fast trong đa nhiệm."
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { SystemChecks.openAccessibilitySettings(context) }) { Text("Cài đặt trợ năng") }
            OutlinedButton(onClick = { SystemChecks.openAppDetails(context, context.packageName) }) { Text("Chi tiết app này") }
        }
    }
}

@Composable
private fun AdvancedCard() {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    var tag by remember {
        mutableStateOf(prefs.getString(TriggerConfig.KEY_ATTRIBUTION_TAG, TriggerConfig.DEFAULT_ATTRIBUTION_TAG).orEmpty())
    }
    var flagsText by remember { mutableStateOf(prefs.getInt(TriggerConfig.KEY_FLAGS, TriggerConfig.DEFAULT_FLAGS).toString()) }

    Section("Thử nghiệm", "Chỉ đổi khi biết mình đang làm gì") {
        StatusLine("Chữ ký đã resolve", CtsTrigger.signature ?: "chưa (resolve ở lần gọi đầu)", CtsTrigger.signature != null)
        OutlinedTextField(
            value = tag,
            onValueChange = {
                tag = it.trim()
                prefs.edit().putString(TriggerConfig.KEY_ATTRIBUTION_TAG, tag).apply()
            },
            label = { Text("Attribution tag (để trống = null)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = flagsText,
            onValueChange = { input ->
                flagsText = input.filter(Char::isDigit).take(4)
                flagsText.toIntOrNull()?.let { prefs.edit().putInt(TriggerConfig.KEY_FLAGS, it).apply() }
            },
            label = { Text("Flags") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(onClick = {
            prefs.edit()
                .putInt(TriggerConfig.KEY_LAUNCH_DELAY, TriggerConfig.DEFAULT_LAUNCH_DELAY)
                .putInt(TriggerConfig.KEY_TILE_DELAY, TriggerConfig.DEFAULT_TILE_DELAY)
                .putBoolean(TriggerConfig.KEY_VIBRATE, TriggerConfig.DEFAULT_VIBRATE)
                .putString(TriggerConfig.KEY_ATTRIBUTION_TAG, TriggerConfig.DEFAULT_ATTRIBUTION_TAG)
                .putInt(TriggerConfig.KEY_FLAGS, TriggerConfig.DEFAULT_FLAGS)
                .apply()
            tag = TriggerConfig.DEFAULT_ATTRIBUTION_TAG
            flagsText = TriggerConfig.DEFAULT_FLAGS.toString()
        }) { Text("Khôi phục mặc định (cả delay và rung)") }
    }
}

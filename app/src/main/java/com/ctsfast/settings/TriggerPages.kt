// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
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
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TriggerConfig
import kotlin.math.roundToInt

internal fun LazyListScope.triggerPage() {
    item { TriggerCard() }
}

internal fun LazyListScope.advancedPage() {
    item { BubbleViaAppCard() }
    item { AdvancedCard() }
}

/** "Nút nổi gọi CTS như mở app" ([TriggerConfig.bubbleViaApp]), for ROMs where the button opens nothing. */
@Composable
private fun BubbleViaAppCard() {
    val context = LocalContext.current
    val prefs = remember { TriggerConfig.prefs(context) }
    var on by remember { mutableStateOf(prefs.getBoolean(TriggerConfig.KEY_BUBBLE_VIA_APP, TriggerConfig.DEFAULT_BUBBLE_VIA_APP)) }
    Section("Nút nổi") {
        SwitchRow(
            title = "Nút nổi gọi CTS như mở app",
            subtitle = "Dùng khi nút nổi không mở được CTS nhưng icon app thì được. Chậm hơn một chút",
            checked = on,
            onChange = {
                on = it
                prefs.edit().putBoolean(TriggerConfig.KEY_BUBBLE_VIA_APP, it).apply()
            },
        )
    }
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
            title = "Rung nhẹ khi mở được CTS",
            checked = vibrate,
            onChange = {
                vibrate = it
                prefs.edit().putBoolean(TriggerConfig.KEY_VIBRATE, it).apply()
            },
        )
        SliderRow(
            "Chờ khi gọi từ app, cử chỉ", "${launchDelay.roundToInt()} ms", launchDelay, delayRange, step = 10f,
            onChange = { launchDelay = it },
            onDone = { prefs.edit().putInt(TriggerConfig.KEY_LAUNCH_DELAY, launchDelay.roundToInt()).apply() },
        )
        SliderRow(
            "Chờ khi gọi từ ô Circle to Search", "${tileDelay.roundToInt()} ms", tileDelay, delayRange, step = 10f,
            onChange = { tileDelay = it },
            onDone = { prefs.edit().putInt(TriggerConfig.KEY_TILE_DELAY, tileDelay.roundToInt()).apply() },
        )
        Hint(
            "Thời gian chờ trước khi gọi CTS. Ô Circle to Search trong Trung tâm điều khiển cần chờ bảng thu lại hết, " +
                "nếu không CTS sẽ chụp dính cả bảng: tăng lên nếu thấy vậy. Nút nổi không cần chờ.",
        )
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
        StatusLine("Hàm hệ thống đang dùng", CtsTrigger.signature ?: "Chưa tìm (tìm ở lần gọi đầu)", CtsTrigger.signature != null)
        OutlinedTextField(
            colors = haloFieldColors(),
            value = tag,
            onValueChange = {
                tag = it.trim()
                prefs.edit().putString(TriggerConfig.KEY_ATTRIBUTION_TAG, tag).apply()
            },
            label = { Text("Attribution tag (để trống là không gửi)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            colors = haloFieldColors(),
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
        // Only what this page sets: the delays and vibration have their own page.
        TextButton(onClick = {
            prefs.edit()
                .putString(TriggerConfig.KEY_ATTRIBUTION_TAG, TriggerConfig.DEFAULT_ATTRIBUTION_TAG)
                .putInt(TriggerConfig.KEY_FLAGS, TriggerConfig.DEFAULT_FLAGS)
                .apply()
            tag = TriggerConfig.DEFAULT_ATTRIBUTION_TAG
            flagsText = TriggerConfig.DEFAULT_FLAGS.toString()
        }) { Text("Khôi phục mặc định") }
    }
}

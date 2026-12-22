// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ctsfast.entry.QsTiles
import com.ctsfast.entry.bubble.BubbleSettings
import com.ctsfast.entry.bubble.OverlayNoticeHider
import com.ctsfast.translate.TranslateSettings
import com.ctsfast.trigger.TriggerConfig

/**
 * "Đặt lại cài đặt": every setting back to its default, by taking the saved values away (each
 * setting reads its default when nothing is saved). What is not a setting stays: the history of
 * calls, the AI usage counts, and whether the floating button is on (turning it off is its own
 * switch). The API keys stay too unless the user chooses otherwise.
 */
object ResetSettings {
    /** Keys of the trigger and bubble file ([TriggerConfig.FILE]) that are not settings. */
    private val CONFIG_KEPT = setOf(BubbleSettings.KEY_ENABLED)

    /**
     * Keys of the AI file kept with the API keys: the keys themselves, the provider they are for,
     * and the request the user wrote for "Tuỳ chỉnh" (its headers usually carry the key).
     */
    private val TRANSLATE_KEPT_WITH_KEYS = setOf("provider", "custom_url", "custom_headers", "custom_body", "custom_path")

    /** [key] of the trigger and bubble file is reset. */
    fun resetsConfig(key: String): Boolean = key !in CONFIG_KEPT && !key.startsWith(QsTiles.KEY_ADDED_PREFIX)

    /** [key] of the AI file is reset; with [keepKeys], what connects to the AI is not. */
    fun resetsTranslate(key: String, keepKeys: Boolean): Boolean =
        !(keepKeys && (key.endsWith("_key") || key in TRANSLATE_KEPT_WITH_KEYS))

    fun reset(context: Context, keepKeys: Boolean) {
        // Key by key rather than clear(): a running floating button hears each change and redraws.
        TriggerConfig.prefs(context).let { p ->
            p.edit().apply { p.all.keys.filter(::resetsConfig).forEach(::remove) }.commit()
        }
        TranslateSettings.prefs(context).let { p ->
            p.edit().apply { p.all.keys.filter { resetsTranslate(it, keepKeys) }.forEach(::remove) }.commit()
        }
        // The look is kept with the config: read it again, so the screens drawn next follow it.
        Appearance.reload(context)
        AppIcon.apply(context, AppIcon.DEFAULT)
        OverlayNoticeHider.sync(context)
    }
}

/**
 * The "Đặt lại cài đặt" page: what goes back to default, what stays, a switch for the API keys
 * (kept by default), then the button. Done, the app starts again on the home page.
 */
internal fun LazyListScope.resetPage(onNavigate: (SettingsPage?) -> Unit) {
    item { ResetCard(onNavigate) }
}

@Composable
private fun ResetCard(onNavigate: (SettingsPage?) -> Unit) {
    val context = LocalContext.current
    val c = Halo.colors
    var keepKeys by rememberSaveable { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Section("Về mặc định", spacing = 10.dp) {
            ResetLine("Bong bóng: kiểu dáng, thao tác, hành vi")
            ResetLine("Dịch câu và ngữ cảnh")
            ResetLine("Nhà cung cấp AI, giao diện, icon app")
            ResetLine("Khi gọi CTS, Nâng cao")
        }
        Section("Giữ nguyên", spacing = 10.dp) {
            ResetLine("Lịch sử gọi CTS, số lần dùng AI")
            ResetLine("Nút nổi đang bật hay tắt")
        }
        Section {
            SwitchRow(
                title = "Giữ lại API key",
                subtitle = if (keepKeys) "Không phải nhập lại key" else "Key cũng bị xoá",
                checked = keepKeys,
                onChange = { keepKeys = it },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    ResetSettings.reset(context, keepKeys)
                    Toast.makeText(context, "Đã đặt lại cài đặt", Toast.LENGTH_SHORT).show()
                    // Back home, every page drawn again from what is saved now.
                    onNavigate(null)
                    context.findActivity()?.recreate()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.danger, contentColor = c.onAccent),
            ) { Text("Đặt lại cài đặt", fontWeight = FontWeight.SemiBold) }
            Hint("Không hoàn tác được.")
        }
    }
}

/** One item of a list: a dot, then the words. */
@Composable
private fun ResetLine(text: String) {
    val c = Halo.colors
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("•", style = MaterialTheme.typography.bodyLarge, color = c.ink2)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = c.ink)
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

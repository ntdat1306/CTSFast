// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ctsfast.entry.bubble.BubbleSettings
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
    fun resetsConfig(key: String): Boolean = key !in CONFIG_KEPT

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
    }
}

/** The question before resetting: what goes back to default, what stays, and the API keys' choice. */
@Composable
internal fun ResetSettingsDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val c = Halo.colors
    var keepKeys by rememberSaveable { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = c.surface,
        title = { Text("Đặt lại cài đặt?", color = c.ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Nút nổi, Dịch câu, nhà cung cấp AI, giao diện và cách gọi CTS trở về như lúc mới cài. " +
                        "Lịch sử gọi và số lần dùng AI vẫn giữ nguyên.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.ink2,
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Checkbox) { keepKeys = !keepKeys },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Its box in line with the text above: the row is the touch target, so the
                    // checkbox needs no 48 dp of its own around it.
                    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 0.dp) {
                        Checkbox(
                            checked = keepKeys,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(checkedColor = c.accent),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text("Giữ lại API key", style = MaterialTheme.typography.bodyLarge, color = c.ink)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ResetSettings.reset(context, keepKeys)
                onClose()
                // Every page shows what is saved now.
                context.findActivity()?.recreate()
            }) { Text("Đặt lại", color = c.danger, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Huỷ", color = c.ink2) } },
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.QsTile
import com.ctsfast.entry.QsTiles
import com.ctsfast.trigger.TriggerConfig

/** "Trung tâm điều khiển": the app's Quick Settings tiles, each with a button that adds it. */
internal fun LazyListScope.tilesPage(refreshTick: Int) {
    item { TilesCard(refreshTick) }
    item { TilesHelp() }
}

@Composable
private fun TilesCard(refreshTick: Int) {
    val context = LocalContext.current
    // The system calls a tile while this page is on screen: right after adding it, or under the open panel.
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val prefs = TriggerConfig.prefs(context)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key?.startsWith(QsTiles.KEY_ADDED_PREFIX) == true) changes++
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val added = remember(refreshTick, changes) { QsTile.entries.filter { QsTiles.isAdded(context, it) } }
    val geminiProblem = remember(refreshTick) { SystemChecks.gemini(context).problem }
    HaloCard {
        QsTile.entries.forEachIndexed { index, tile ->
            if (index > 0) GroupDivider(start = 70.dp)
            Row(
                Modifier.fillMaxWidth().padding(RowPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                IconTile(tile.icon, accent = true)
                val removable = tile in added && QsTiles.canRemove
                RowText(
                    stringResource(tile.label),
                    (if (removable) "Đã thêm · " else "") + when (tile) {
                        QsTile.CTS -> "Khoanh để tìm trên màn hình đang mở"
                        QsTile.TEXT -> "Mở bảng dịch bằng AI"
                        QsTile.GEMINI -> geminiProblem ?: "Mở bảng Gemini"
                        QsTile.BUBBLE -> "Bật hoặc tắt nút nổi"
                    },
                    Modifier.weight(1f),
                )
                if (removable) {
                    SmallTonalButton("Gỡ") { QsTiles.remove(context, tile) }
                } else if (tile in added) {
                    StatusChip("Đã thêm", Tone.SUCCESS)
                } else if (QsTiles.canRequestAdd) {
                    SmallTonalButton("Thêm") {
                        QsTiles.requestAdd(context, tile) { message ->
                            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TilesHelp() {
    Section("Tự thêm hoặc gỡ ô") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Hint("Mở Trung tâm điều khiển → bút chỉnh sửa, rồi kéo ô vào hoặc ra.")
            if (QsTiles.canRemove) Hint("Ô gỡ bằng nút Gỡ ở trên cũng biến khỏi danh sách chỉnh sửa. Bấm Thêm để có lại.")
            Hint("Giữ một ô để mở cài đặt của CTS Fast.")
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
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

/** "Trung tâm điều khiển": the app's Quick Settings tiles, each with a button that adds it. */
internal fun LazyListScope.tilesPage(refreshTick: Int) {
    item { TilesCard(refreshTick) }
    item { TilesHelp() }
}

@Composable
private fun TilesCard(refreshTick: Int) {
    val context = LocalContext.current
    // Bumped by the system's answer, which comes while the page stays on screen.
    var answers by remember { mutableIntStateOf(0) }
    val added = remember(refreshTick, answers) { QsTile.entries.filter { QsTiles.isAdded(context, it) } }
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
                RowText(
                    stringResource(tile.label),
                    when (tile) {
                        QsTile.CTS -> "Khoanh để tìm trên màn hình đang mở"
                        QsTile.TEXT -> "Mở bảng dịch bằng AI"
                        QsTile.GEMINI -> geminiProblem ?: "Mở bảng Gemini"
                        QsTile.BUBBLE -> "Bật hoặc tắt nút nổi"
                    },
                    Modifier.weight(1f),
                )
                if (tile in added) {
                    StatusChip("Đã thêm", Tone.SUCCESS)
                } else if (QsTiles.canRequestAdd) {
                    SmallTonalButton("Thêm") {
                        QsTiles.requestAdd(context, tile) { message ->
                            answers++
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
            Hint("Mở Trung tâm điều khiển → bút chỉnh sửa, rồi kéo ô vào hoặc ra. Android không cho app tự gỡ ô.")
            Hint("Giữ một ô để mở cài đặt của CTS Fast.")
        }
    }
}

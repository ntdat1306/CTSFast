// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.QsTile
import com.ctsfast.entry.QsTiles

/** "Trung tâm điều khiển": tap a feature to put its tile in the panel. */
internal fun LazyListScope.tilesPage(refreshTick: Int) {
    item { TilesCard(refreshTick) }
    item { Hint("Thêm rồi mà không thấy ô: mở Trung tâm điều khiển → bút chỉnh sửa, rồi kéo ô vào. Gỡ ô cũng ở đó.") }
}

@Composable
private fun TilesCard(refreshTick: Int) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { QsTiles.enableAll(context) }
    val geminiProblem = remember(refreshTick) { SystemChecks.gemini(context).problem }
    // Only the latest answer on screen: many taps would otherwise queue up their toasts.
    val lastToast = remember { arrayOfNulls<Toast>(1) }
    // The system draws a toast and keeps it after the page, even the app, is gone: take it along.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { lastToast[0]?.cancel() }
    DisposableEffect(Unit) { onDispose { lastToast[0]?.cancel() } }
    HaloCard {
        QsTile.entries.forEachIndexed { index, tile ->
            if (index > 0) GroupDivider(start = 70.dp)
            val add = {
                QsTiles.add(context, tile) { message ->
                    lastToast[0]?.cancel()
                    lastToast[0] = Toast.makeText(context, message, Toast.LENGTH_LONG).also { it.show() }
                }
            }
            Row(
                Modifier.fillMaxWidth().clickable(onClick = add).padding(RowPadding),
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
                SmallTonalButton("Thêm", add)
            }
        }
    }
}

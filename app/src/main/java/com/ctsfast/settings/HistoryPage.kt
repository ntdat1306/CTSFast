// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ctsfast.diagnostics.TriggerHistory
import com.ctsfast.diagnostics.TriggerRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.historyPage(refreshTick: Int) {
    item { HistoryList(refreshTick) }
}

@Composable
private fun HistoryList(refreshTick: Int) {
    val context = LocalContext.current
    val history = remember(refreshTick) { mutableStateListOf<TriggerRecord>().apply { addAll(TriggerHistory.load(context)) } }

    // At most TriggerHistory.MAX (20) rows, so a plain Column is fine inside the tab's LazyColumn.
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section("Lịch sử trigger", "${history.size}/${TriggerHistory.MAX} lần gần nhất") {
            Hint(
                "t1−t0: từ lúc bấm đến trước khi gọi hệ thống (gồm delay, ẩn nút, resolve lần đầu). " +
                    "t2−t1: thời gian gọi hệ thống. Thời gian Google dựng giao diện CTS không nằm ở đây."
            )
            if (history.isEmpty()) {
                Text("Chưa có lần trigger nào.", style = MaterialTheme.typography.bodyMedium)
            } else {
                TextButton(onClick = {
                    TriggerHistory.clear(context)
                    history.clear()
                }) { Text("Xoá lịch sử") }
            }
        }
        history.forEach { HistoryRow(it) }
    }
}

@Composable
private fun HistoryRow(r: TriggerRecord) {
    val df = remember { SimpleDateFormat("HH:mm:ss dd/MM", Locale.getDefault()) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${df.format(Date(r.wallTimeMs))} · ${r.source.label} · ${if (r.cold) "cold" else "warm"}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (r.success) "OK" else "LỖI",
                    color = if (r.success) OkColor else BadColor,
                    fontWeight = FontWeight.Bold,
                )
            }
            val details = buildString {
                append("t1−t0 ").append(r.entryToCallMs).append(" ms")
                if (r.delayMs > 0 || r.resolveMs > 0) {
                    append(" (delay ").append(r.delayMs).append(", resolve ").append(r.resolveMs).append(")")
                }
                append(" · t2−t1 ").append(r.callMs).append(" ms")
                if (r.cold && r.procToEntryMs >= 0) append(" · khởi động ").append(r.procToEntryMs).append(" ms")
            }
            Text(details, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            r.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = BadColor) }
        }
    }
}

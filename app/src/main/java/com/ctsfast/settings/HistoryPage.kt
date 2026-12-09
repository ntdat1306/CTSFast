// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ctsfast.diagnostics.HistorySummary
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.diagnostics.TriggerHistory
import com.ctsfast.diagnostics.TriggerRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun LazyListScope.historyPage(refreshTick: Int) {
    item { HistoryList(refreshTick) }
}

/**
 * "Lịch sử gọi CTS": the last calls at a glance (how often CTS opened, how fast), then each call.
 * Everything here is worked out when the page opens: nothing is added to the call itself.
 */
@Composable
private fun HistoryList(refreshTick: Int) {
    val context = LocalContext.current
    val history = remember(refreshTick) { mutableStateListOf<TriggerRecord>().apply { addAll(TriggerHistory.load(context)) } }
    // What stops CTS now (for the failed calls' "how to fix"): read once per visit.
    val problem = remember(refreshTick) { SystemChecks.problem(context) }

    // At most TriggerHistory.MAX (20) rows, so a plain Column is fine inside the tab's LazyColumn.
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (history.isNotEmpty()) {
            SummaryCard(HistorySummary.of(history), problem)
            // 8 dp more between the summary and the list, on top of the column's 10.
            Spacer(Modifier.height(8.dp))
        }
        Section("Các lần gọi", "${history.size}/${TriggerHistory.MAX} lần gần nhất") {
            Hint(
                "t1−t0: từ lúc bấm đến trước khi gọi hệ thống (gồm delay, ẩn nút, resolve lần đầu). " +
                    "t2−t1: thời gian gọi hệ thống. Thời gian Google dựng giao diện CTS không nằm ở đây."
            )
            if (history.isEmpty()) {
                Text("Chưa có lần gọi nào.", style = MaterialTheme.typography.bodyMedium)
            } else {
                TextButton(onClick = {
                    TriggerHistory.clear(context)
                    history.clear()
                }) { Text("Xoá lịch sử") }
            }
        }
        history.forEachIndexed { i, r -> HistoryRow(r, older = history.getOrNull(i + 1), problem) }
    }
}

/** How often CTS opened, how fast, the slowest call, and what stops it now if something does. */
@Composable
private fun SummaryCard(s: HistorySummary, problem: SystemChecks.Problem?) {
    val context = LocalContext.current
    val df = remember { SimpleDateFormat("HH:mm dd/MM", Locale.getDefault()) }
    Section("Tóm tắt", spacing = 10.dp) {
        SummaryLine("Mở được CTS", "${s.successes}/${s.count} lần · ${s.successPercent}%", if (s.successes == s.count) Tone.SUCCESS else Tone.WARNING)
        if (s.medianEntryToCallMs >= 0) {
            SummaryLine("Bấm → gọi hệ thống", "thường ${s.medianEntryToCallMs} ms")
            SummaryLine("Gọi hệ thống", "thường ${s.medianCallMs} ms")
        }
        s.slowest?.let { r ->
            SummaryLine("Chậm nhất", "${r.entryToCallMs + r.callMs} ms · ${r.source.label} · ${df.format(Date(r.wallTimeMs))}")
        }
        SummaryLine("Phải khởi động app", if (s.coldStarts == 0) "không lần nào" else "${s.coldStarts} lần")
        if (problem != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusChip("Hiện tại: ${problem.message}", Tone.DANGER, Modifier.weight(1f, fill = false))
                SmallTonalButton("Sửa") { SystemChecks.fix(context, problem) }
            }
        }
        Hint("\"Thường\" là giá trị ở giữa của các lần thành công: ít bị lệch bởi một lần chậm bất thường.")
    }
}

@Composable
private fun SummaryLine(label: String, value: String, tone: Tone? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = Halo.colors.ink, modifier = Modifier.weight(1f))
        if (tone != null) {
            StatusChip(value, tone)
        } else {
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = Halo.colors.ink, textAlign = TextAlign.End)
        }
    }
}

/**
 * One call: when, from where, cold or warm, its times and the Google app's version ([older] is the
 * call before it, to point out an update in between). A failed one says how to fix it.
 */
@Composable
private fun HistoryRow(r: TriggerRecord, older: TriggerRecord?, problem: SystemChecks.Problem?) {
    val context = LocalContext.current
    val df = remember { SimpleDateFormat("HH:mm:ss dd/MM", Locale.getDefault()) }
    HaloCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${df.format(Date(r.wallTimeMs))} · ${r.source.label} · ${if (r.cold) "cold" else "warm"}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (r.success) StatusChip("OK", Tone.SUCCESS) else StatusChip("Lỗi", Tone.DANGER)
        }
        val details = buildString {
            append("t1−t0 ").append(r.entryToCallMs).append(" ms")
            if (r.delayMs > 0 || r.resolveMs > 0) {
                append(" (delay ").append(r.delayMs).append(", resolve ").append(r.resolveMs).append(")")
            }
            append(" · t2−t1 ").append(r.callMs).append(" ms")
            if (r.cold && r.procToEntryMs >= 0) append(" · khởi động ").append(r.procToEntryMs).append(" ms")
        }
        Text(details, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = Halo.colors.ink2)
        r.googleVersion?.let { v ->
            val updated = older?.googleVersion != null && older.googleVersion != v
            Text(
                "Google ${shortVersion(v)}" + if (updated) " · mới cập nhật từ ${shortVersion(older!!.googleVersion!!)}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (updated) Halo.colors.accent else Halo.colors.ink2,
                fontWeight = if (updated) FontWeight.Medium else null,
            )
        }
        if (!r.success) {
            r.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Halo.colors.danger) }
            Row(
                Modifier.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    problem?.let { "Cách sửa: ${it.message.replaceFirstChar { c -> c.lowercase() }}" }
                        ?: "Hiện mọi thứ đã ổn. Nếu vẫn lỗi, thử cập nhật Google app.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Halo.colors.ink,
                    modifier = Modifier.weight(1f),
                )
                SmallTonalButton(if (problem != null) "Sửa" else "Cập nhật") { SystemChecks.fix(context, problem) }
            }
        }
    }
}

/** "17.11.56.ve.x86_64" → "17.11.56": the numbers people compare. */
internal fun shortVersion(version: String): String =
    version.split('.').takeWhile { part -> part.all { it.isDigit() } && part.isNotEmpty() }.joinToString(".").ifEmpty { version }

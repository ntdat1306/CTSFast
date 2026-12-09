// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ctsfast.BuildConfig
import com.ctsfast.R
import com.ctsfast.update.Releases
import com.ctsfast.update.Updater

/**
 * "Thông tin phiên bản": the version installed, a check for a newer one (which, when there is one,
 * turns into the button that updates), and what is new in the version installed.
 */
internal fun LazyListScope.aboutPage() {
    item { VersionCard() }
    item { InstalledNotes() }
}

@Composable
private fun VersionCard() {
    val context = LocalContext.current
    val c = Halo.colors
    val state = Updater.state
    val release = Updater.available
    Section {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconTile(R.drawable.ic_halo_bubble, accent = true)
            Column(Modifier.weight(1f)) {
                Text("CTS Fast", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.ink)
                Text("Phiên bản ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
            }
        }
        when {
            state is Updater.State.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = c.ink2, strokeWidth = 2.dp)
                Text("  Đang kiểm tra bản mới…", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
            }
            release != null -> StatusChip("Có bản mới ${release.version}", Tone.WARNING)
            state is Updater.State.UpToDate -> StatusChip("Đã là bản mới nhất", Tone.SUCCESS)
            state is Updater.State.Failed -> Text(state.message, style = MaterialTheme.typography.bodyMedium, color = c.danger)
        }
        if (release != null) {
            WideButton("Cập nhật lên ${release.version}") { sheetOpen = true }
        } else {
            FilledTonalButton(
                onClick = { Updater.startCheck(context) },
                enabled = state !is Updater.State.Checking,
                contentPadding = PaddingValues(vertical = 14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Kiểm tra cập nhật", fontWeight = FontWeight.SemiBold) }
        }
    }
    if (sheetOpen) UpdateSheet(onClose = { sheetOpen = false })
}

/** "Có gì mới" of the version installed: its release notes on GitHub. */
@Composable
private fun InstalledNotes() {
    val context = LocalContext.current
    val c = Halo.colors
    var attempt by remember { mutableIntStateOf(0) }
    val notes by produceState<Result<String?>?>(null, attempt) {
        value = null
        value = runCatching { Updater.installedNotes() }
    }
    Section("Nhật ký cập nhật") {
        val result = notes
        val lines = remember(result) { Releases.lines(result?.getOrNull().orEmpty()) }
        when {
            result == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), color = c.ink2, strokeWidth = 2.dp)
                Text("  Đang tải…", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
            }
            result.isFailure -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Không tải được ghi chú phiên bản. Kiểm tra kết nối mạng rồi thử lại.", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                TextButton(onClick = { attempt++ }, contentPadding = PaddingValues(0.dp)) { Text("Thử lại", color = c.accent) }
            }
            lines.isEmpty() -> Text("Bản này chưa có ghi chú trên GitHub.", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
            else -> NoteLines(lines)
        }
        Text(
            "Xem mọi phiên bản trên GitHub",
            style = MaterialTheme.typography.labelLarge,
            color = c.accent,
            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { Updater.openPage(context) }.padding(vertical = 4.dp),
        )
    }
}

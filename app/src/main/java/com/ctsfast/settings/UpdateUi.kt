// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.ctsfast.BuildConfig
import com.ctsfast.R
import com.ctsfast.update.Releases
import com.ctsfast.update.Updater
import kotlinx.coroutines.launch
import java.util.Locale

/** The update sheet is open: from the banner or from the version line. */
private var sheetOpen by mutableStateOf(false)

/**
 * Top of the home page: checks for a newer release each time it is opened (never in the background), and
 * when there is one the user has not turned off, a card that says so. Also holds the update sheet.
 */
@Composable
internal fun UpdateBanner() {
    val context = LocalContext.current
    // Once per opening of the page: not again on coming back from a page under it, nor on turning the phone.
    var checked by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!checked) {
            checked = true
            Updater.checkOnOpen(context)
        }
    }
    val release = Updater.available
    // The ✕ turns the notice off for this version: it comes back only for a newer one.
    var dismissedNow by remember(release?.version) { mutableStateOf(false) }
    if (release != null && !dismissedNow && !Updater.dismissed(context, release.version)) {
        val c = Halo.colors
        Row(
            Modifier
                // Apart from the card under it as the page spaces its cards.
                .padding(bottom = 24.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(c.accentSoft)
                .clickable { sheetOpen = true }
                .padding(start = 14.dp, end = 4.dp, top = 12.dp, bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            IconTile(R.drawable.ic_halo_download, accent = true)
            // The words have the card's width, the button under them: nothing is squeezed on a
            // narrow screen, nor with a large text size.
            Column(Modifier.weight(1f).padding(top = 2.dp)) {
                Text("Có bản mới ${release.version}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = c.ink)
                Text("Đang dùng ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = c.ink2)
                Button(
                    onClick = { sheetOpen = true },
                    modifier = Modifier.padding(top = 10.dp).heightIn(min = 36.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) { Text("Cập nhật", fontWeight = FontWeight.SemiBold) }
            }
            IconButton(modifier = Modifier.size(36.dp), onClick = {
                Updater.dismiss(context, release.version)
                dismissedNow = true
            }) {
                Icon(painterResource(R.drawable.ic_halo_close), "Tắt thông báo cập nhật", Modifier.size(20.dp), tint = c.ink2)
            }
        }
    }
    if (sheetOpen) UpdateSheet(onClose = { sheetOpen = false })
}

/** Foot of the home page: the version, and a check for updates that says how it went. */
@Composable
internal fun VersionLine() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Halo.colors
    val state = Updater.state
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("CTS Fast · phiên bản ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = c.ink2)
        when (state) {
            is Updater.State.Checking -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
                CircularProgressIndicator(Modifier.size(14.dp), color = c.ink2, strokeWidth = 2.dp)
                Text("  Đang kiểm tra…", style = MaterialTheme.typography.labelMedium, color = c.ink2)
            }
            is Updater.State.UpToDate -> TextButton(onClick = { scope.launch { Updater.check(context) } }) {
                Text("Đã là bản mới nhất · Kiểm tra lại", style = MaterialTheme.typography.labelMedium, color = c.success)
            }
            is Updater.State.Failed -> TextButton(onClick = {
                if (state.release != null) sheetOpen = true else scope.launch { Updater.check(context) }
            }) {
                Text(if (state.release != null) "Cập nhật chưa xong · Xem" else "Không kiểm tra được · Thử lại", style = MaterialTheme.typography.labelMedium, color = c.danger)
            }
            is Updater.State.Idle -> TextButton(onClick = { scope.launch { Updater.check(context) } }) {
                Text("Kiểm tra cập nhật", style = MaterialTheme.typography.labelMedium, color = c.accent)
            }
            else -> TextButton(onClick = { sheetOpen = true }) {
                Text("Có bản mới ${Updater.available?.version.orEmpty()} · Xem", style = MaterialTheme.typography.labelMedium, color = c.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * The release found: what is new in it, and its download into the system's installer, with the
 * permission to install apps asked for when it is missing (then installed on coming back).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UpdateSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = Halo.colors
    val state = Updater.state
    val release = Updater.available
    if (release == null) {
        // Nothing to show any more (a new check found none): the sheet goes.
        LaunchedEffect(Unit) { onClose() }
        return
    }
    var canInstall by remember { mutableStateOf(Updater.canInstall(context)) }
    // Back from the system page that allows installing: carry on with the install.
    LifecycleResumeEffect(Unit) {
        val now = Updater.canInstall(context)
        if (now && !canInstall) (Updater.state as? Updater.State.Ready)?.let { Updater.install(context, it.release, it.apk) }
        canInstall = now
        onPauseOrDispose { }
    }
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        dragHandle = { BottomSheetDefaults.DragHandle(color = c.line) },
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                IconTile(R.drawable.ic_halo_download, accent = true)
                Column(Modifier.weight(1f)) {
                    Text(release.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = c.ink)
                    Text(
                        "Bạn đang dùng ${BuildConfig.VERSION_NAME} · ${megabytes(release.apkSize)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.ink2,
                    )
                }
            }
            ReleaseNotes(release, Modifier.heightIn(max = 320.dp))
            when (state) {
                is Updater.State.Downloading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val fraction = if (state.total > 0) (state.done.toFloat() / state.total).coerceIn(0f, 1f) else 0f
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = c.accent,
                        trackColor = c.surface2,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    )
                    Text(
                        "Đang tải… ${megabytes(state.done)} / ${megabytes(state.total)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = c.ink2,
                    )
                }
                is Updater.State.Ready -> if (canInstall) {
                    WideButton("Cài đặt") { Updater.install(context, state.release, state.apk) }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Đã tải xong. Để cài, hãy cho phép CTS Fast cài ứng dụng: bật \"Cho phép từ nguồn này\" rồi quay lại đây.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = c.ink,
                        )
                        WideButton("Mở cài đặt") { Updater.openInstallPermission(context) }
                    }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    (state as? Updater.State.Failed)?.let { Text(it.message, style = MaterialTheme.typography.bodyMedium, color = c.danger) }
                    WideButton(if (state is Updater.State.Failed) "Thử lại" else "Tải và cài đặt") {
                        scope.launch { Updater.download(context, release) }
                    }
                }
            }
            Text(
                "Tải từ GitHub (${Releases.REPO}), kiểm tra mã SHA-256 rồi mở trình cài đặt của máy. Cài đè lên bản đang dùng, giữ nguyên cài đặt.",
                style = MaterialTheme.typography.bodySmall,
                color = c.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().clickable { Updater.openPage(context, release.pageUrl) },
            )
        }
    }
}

@Composable
private fun WideButton(text: String, onClick: () -> Unit) {
    val c = Halo.colors
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
        contentPadding = PaddingValues(vertical = 14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(text, fontWeight = FontWeight.SemiBold) }
}

/** The release's notes ([Releases.lines]): headings, bullets and text, scrolling when long. */
@Composable
private fun ReleaseNotes(release: Releases.Release, modifier: Modifier) {
    val c = Halo.colors
    val lines = remember(release.notes) { Releases.lines(release.notes) }
    if (lines.isEmpty()) return
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface2)
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        lines.forEach { line ->
            when (line) {
                is Releases.Line.Heading -> Text(
                    line.text,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = c.ink,
                    modifier = Modifier.padding(top = 4.dp),
                )
                is Releases.Line.Bullet -> Row(Modifier.padding(start = (line.depth * 16).dp)) {
                    Text("•  ", style = MaterialTheme.typography.bodyMedium, color = c.ink2)
                    Text(line.text, style = MaterialTheme.typography.bodyMedium, color = c.ink)
                }
                is Releases.Line.Text -> Text(line.text, style = MaterialTheme.typography.bodyMedium, color = c.ink)
            }
        }
    }
}

private fun megabytes(bytes: Long): String = String.format(Locale("vi"), "%.1f MB", bytes / 1_048_576.0)

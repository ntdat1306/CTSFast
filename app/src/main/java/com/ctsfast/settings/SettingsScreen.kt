// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal val OkColor = Color(0xFF2E7D32)
internal val BadColor = Color(0xFFC62828)
internal val UnknownColor = Color(0xFF8D6E00)

/** Sub-pages reachable from the home list. `null` page = home. */
enum class SettingsPage(val title: String) {
    BUBBLE("Nút nổi"),
    ASSISTANT("Trợ lý & Google app"),
    TRIGGER("Khi gọi CTS"),
    ACCESSIBILITY("Trợ năng & chạy nền"),
    HISTORY("Lịch sử trigger"),
    ADVANCED("Nâng cao"),
    GUIDE("Hướng dẫn");

    companion object {
        fun fromName(name: String?): SettingsPage? = entries.firstOrNull { it.name == name }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    page: SettingsPage?,
    onNavigate: (SettingsPage?) -> Unit,
    refreshTick: Int,
    onTestTrigger: () -> Unit,
) {
    BackHandler(enabled = page != null) { onNavigate(null) }
    // Saveable, so it also survives rotation / process recreation.
    val homeListState = rememberLazyListState()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(page?.title ?: "CTS Fast") },
                navigationIcon = {
                    if (page != null) {
                        IconButton(onClick = { onNavigate(null) }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                        }
                    }
                },
            )
        },
    ) { padding ->
        key(page) {
            // The home list keeps its scroll position across visits to sub-pages (homeListState lives
            // outside key()); each sub-page starts from the top every time it is opened.
            val listState = if (page == null) homeListState else rememberLazyListState()
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (page) {
                    null -> homePage(refreshTick, onTestTrigger, onNavigate)
                    SettingsPage.BUBBLE -> bubblePage(refreshTick)
                    SettingsPage.ASSISTANT -> assistantPage(refreshTick)
                    SettingsPage.TRIGGER -> triggerPage()
                    SettingsPage.ACCESSIBILITY -> accessibilityPage(refreshTick)
                    SettingsPage.HISTORY -> historyPage(refreshTick)
                    SettingsPage.ADVANCED -> advancedPage()
                    SettingsPage.GUIDE -> guidePage()
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}

// ---- Home menu (OriginOS-style grouped list) -----------------------------------------------------

internal class MenuEntry(
    val icon: ImageVector,
    val tint: Color,
    val title: String,
    val subtitle: String?,
    val onClick: () -> Unit,
)

/** A rounded group of rows: coloured icon, wrapping title, optional status line, chevron. */
@Composable
internal fun MenuGroup(entries: List<MenuEntry>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        entries.forEachIndexed { index, e ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = e.onClick)
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(e.icon, contentDescription = null, tint = e.tint, modifier = Modifier.size(28.dp))
                Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                    // No maxLines: long titles wrap instead of being cut off.
                    Text(e.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Normal)
                    if (e.subtitle != null) {
                        Text(
                            e.subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.outline,
                )
            }
            if (index < entries.lastIndex) {
                // Inset divider that starts under the text, like the system settings list.
                HorizontalDivider(
                    modifier = Modifier.padding(start = 62.dp),
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                )
            }
        }
    }
}

// ---- Shared building blocks ---------------------------------------------------------------------

@Composable
internal fun Section(title: String? = null, subtitle: String? = null, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (title != null) {
                Column {
                    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (subtitle != null) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            content()
        }
    }
}

@Composable
internal fun StatusLine(label: String, value: String, ok: Boolean?) {
    Row(verticalAlignment = Alignment.Top) {
        Text("$label: ", style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = statusColor(ok), fontWeight = FontWeight.Medium)
    }
}

/** A checklist row with a coloured ✓ / ✕ / ? badge. */
@Composable
internal fun CheckRow(title: String, detail: String?, ok: Boolean?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier.size(26.dp).background(statusColor(ok), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                when (ok) {
                    true -> "✓"
                    false -> "✕"
                    null -> "?"
                },
                color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
internal fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: IntRange,
    step: Float,
    onChange: (Float) -> Unit,
    onDone: () -> Unit = {},
) {
    Column {
        Row {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value,
            onValueChange = { onChange(((it / step).roundToInt() * step).coerceIn(range.first.toFloat(), range.last.toFloat())) },
            onValueChangeFinished = onDone,
            valueRange = range.first.toFloat()..range.last.toFloat(),
        )
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

internal fun statusColor(ok: Boolean?): Color = when (ok) {
    true -> OkColor
    false -> BadColor
    null -> UnknownColor
}

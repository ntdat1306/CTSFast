// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import com.ctsfast.translate.TextTranslate
import com.ctsfast.translate.sheetButton
import com.ctsfast.translate.sheetField

internal fun LazyListScope.appearancePage(onNavigate: (SettingsPage?) -> Unit) {
    item { ModeSection() }
    item { PaletteSection() }
    item { AppIconRow { onNavigate(SettingsPage.APP_ICON) } }
    item { TextSection() }
    item { SheetPreviewSection() }
}

/** What the home list says of this page: the palette, light or dark, the text size. */
internal fun appearanceSummary(): String =
    "${Appearance.palette.label} · ${Appearance.mode.label.lowercase()} · chữ ${Appearance.textSize.label.lowercase()}"

@Composable
private fun ModeSection() {
    val context = LocalContext.current
    Section("Chế độ") {
        Segmented(ThemeMode.entries.map { it to it.label }, Appearance.mode) { Appearance.setMode(context, it) }
    }
}

@Composable
private fun PaletteSection() {
    val context = LocalContext.current
    Section("Màu chủ đạo", subtitle = "Màu của nút, công tắc và bảng Dịch câu") {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Appearance.PALETTES.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { palette ->
                        PaletteChoice(palette, palette.id == Appearance.palette.id, Modifier.weight(1f)) {
                            Appearance.setPalette(context, palette)
                        }
                    }
                }
            }
        }
    }
}

/** A palette as a round swatch, deep to pale (alike in light and dark), its name under it; a ring and a tick when picked. */
@Composable
private fun PaletteChoice(palette: Palette, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Halo.colors
    val dark = Halo.dark
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val accent = if (dark) palette.dark else palette.light
        Box(
            Modifier
                .size(52.dp)
                .border(2.dp, if (chosen) accent else Color.Transparent, CircleShape)
                .padding(5.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(palette.deep, palette.light, palette.pale))),
            contentAlignment = Alignment.Center,
        ) {
            if (chosen) {
                Icon(
                    painterResource(R.drawable.ic_halo_check),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Text(
            palette.label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
            color = if (chosen) c.ink else c.ink2,
            maxLines = 1,
        )
    }
}

/** The icon in use and its name; opens the page to pick another. */
@Composable
private fun AppIconRow(onClick: () -> Unit) {
    val context = LocalContext.current
    val icon = remember { AppIcon.current(context) }
    HaloCard {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).padding(RowPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Image(
                painterResource(icon.preview),
                contentDescription = null,
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)),
            )
            RowText(SettingsPage.APP_ICON.title, stringResource(icon.title), Modifier.weight(1f))
            Icon(
                painterResource(R.drawable.ic_halo_chevron),
                contentDescription = null,
                tint = Halo.colors.ink2,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

internal fun LazyListScope.appIconPage() {
    item { AppIconSection() }
}

@Composable
private fun AppIconSection() {
    val context = LocalContext.current
    var current by remember { mutableStateOf(AppIcon.current(context)) }
    Section(subtitle = "Màn hình chính có thể mất vài giây để đổi theo") {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            AppIcon.entries.chunked(ICON_COLUMNS).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { icon ->
                        AppIconChoice(icon, icon == current, Modifier.weight(1f)) {
                            AppIcon.apply(context, icon)
                            current = icon
                        }
                    }
                    // A last row with fewer icons keeps the columns of the others.
                    repeat(ICON_COLUMNS - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

private const val ICON_COLUMNS = 3

/** An app icon with its name under it; a ring when picked. */
@Composable
private fun AppIconChoice(icon: AppIcon, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Halo.colors
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Image(
            painterResource(icon.preview),
            contentDescription = null,
            modifier = Modifier
                .size(72.dp)
                .border(2.5.dp, if (chosen) c.accent else Color.Transparent, RoundedCornerShape(22.dp))
                .padding(5.dp)
                .clip(RoundedCornerShape(17.dp))
                // White and cream icons keep an edge on a light card.
                .border(1.dp, c.line, RoundedCornerShape(17.dp)),
        )
        Text(
            stringResource(icon.title),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
            color = if (chosen) c.ink else c.ink2,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TextSection() {
    val context = LocalContext.current
    Section("Chữ") {
        Text("Cỡ chữ", style = MaterialTheme.typography.bodyLarge, color = Halo.colors.ink)
        Segmented(TextSize.entries.map { it to it.label }, Appearance.textSize) { Appearance.setTextSize(context, it) }
        Text("Font chữ", style = MaterialTheme.typography.bodyLarge, color = Halo.colors.ink)
        Segmented(AppFont.entries.map { it to it.label }, Appearance.font) { Appearance.setFont(context, it) }
        Text(
            "Chữ trong cả app, kể cả bảng Dịch câu, đổi theo ngay khi chọn.",
            style = MaterialTheme.typography.bodyMedium,
            color = Halo.colors.ink2,
        )
    }
}

/**
 * The "Dịch câu" sheet in small, in the colours picked, over a backdrop of colour (standing in for
 * the app it opens over); a tap on "Mở thử" opens the real one.
 */
@Composable
private fun SheetPreviewSection() {
    val context = LocalContext.current
    val dark = Halo.dark
    val palette = Appearance.palette
    val ink = sheetColors(palette, dark)
    val sheet = sheetStyle(palette, dark)
    Section("Bảng Dịch câu", subtitle = "Xem trước") {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(palette.deep, palette.light, palette.pale)))
                .padding(14.dp),
        ) {
            val shape = RoundedCornerShape(24.dp)
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(sheet.pane)
                    .border(1.2.dp, sheet.rim, shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Dịch câu", style = MaterialTheme.typography.titleMedium, color = ink.ink)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .sheetField(sheet, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text("Shop ơi, bao giờ giao hàng?", style = MaterialTheme.typography.bodyMedium, color = ink.ink)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .sheetButton(sheet, CircleShape)
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Dịch", style = MaterialTheme.typography.labelLarge, color = sheet.onButton)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { TextTranslate.start(context) }) {
                Text("Mở thử", color = Halo.colors.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ctsfast.R
import com.ctsfast.translate.glass
import com.ctsfast.translate.glassRim
import com.ctsfast.translate.TextTranslate

internal fun LazyListScope.appearancePage() {
    item { ModeSection() }
    item { PaletteSection() }
    item { TextSection() }
    item { GlassSection() }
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
 * The glass on what the floating button opens, on or off, and a list of where it shows. The
 * settings themselves stay plain either way.
 */
@Composable
private fun GlassSection() {
    val context = LocalContext.current
    Section("Hiệu ứng kính") {
        SwitchRow(
            "Hiệu ứng kính",
            "Cho các màn hình mở từ nút nổi trông như kính trong",
            checked = Appearance.glass,
            onChange = { Appearance.setGlass(context, it) },
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Có hiệu ứng kính:", style = MaterialTheme.typography.labelLarge, color = Halo.colors.ink)
            GlassPlace("Bảng Dịch câu", "kính trong, thấy mờ app phía sau (Android 12 trở lên)")
            GlassPlace("Dịch AI", "thanh điều khiển, nút thu gọn thanh, thông báo trạng thái, thẻ bản dịch và menu \"Dịch · Sao chép\"")
            Text(
                "Trang cài đặt luôn giữ nguyên, không có hiệu ứng kính.",
                style = MaterialTheme.typography.bodySmall,
                color = Halo.colors.ink2,
            )
        }
    }
}

@Composable
private fun GlassPlace(name: String, what: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("•", style = MaterialTheme.typography.bodyMedium, color = Halo.colors.accent)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = Halo.colors.ink)) { append(name) }
                append(": ")
                append(what)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = Halo.colors.ink2,
        )
    }
}

/**
 * The "Dịch câu" sheet in small, in the colours picked: a pane of glass over a backdrop of colour
 * (standing in for the app it floats over); a tap on "Mở thử" opens the real one.
 */
@Composable
private fun SheetPreviewSection() {
    val context = LocalContext.current
    val dark = Halo.dark
    val palette = Appearance.palette
    val ink = glassColors(palette, dark)
    val glass = glassStyle(palette, dark, Appearance.glass)
    Section("Bảng Dịch câu", subtitle = if (Appearance.glass) "Xem trước, với hiệu ứng kính" else "Xem trước, không có hiệu ứng kính") {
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
                    .background(glass.tint)
                    .then(if (glass.sheen.alpha > 0f) Modifier.background(Brush.verticalGradient(0f to glass.sheen, 0.4f to Color.Transparent)) else Modifier)
                    .border(1.2.dp, glassRim(glass), shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Dịch câu", style = MaterialTheme.typography.titleMedium, color = ink.ink)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .glass(glass, RoundedCornerShape(16.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text("Shop ơi, bao giờ giao hàng?", style = MaterialTheme.typography.bodyMedium, color = ink.ink)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(glass.button))
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("Dịch", style = MaterialTheme.typography.labelLarge, color = glass.onButton)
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

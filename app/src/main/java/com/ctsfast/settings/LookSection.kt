// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ctsfast.translate.OverlayStyle
import com.ctsfast.translate.TranslateSettings

/**
 * "Hiển thị bản dịch": covering the text with its translation or only outlining it (a tap shows
 * the translation), and the colours: blended with the screen, a ready-made bright pair, or the
 * user's own box colour, text colour and opacity. A preview shows the result.
 */
@Composable
internal fun LookSection() {
    val context = LocalContext.current
    var style by remember { mutableStateOf(TranslateSettings.overlayStyle(context)) }
    fun save(new: OverlayStyle) {
        style = new
        TranslateSettings.setDisplay(context, new.display)
        TranslateSettings.setStyleCustom(context, new.custom)
        TranslateSettings.setBoxColor(context, new.box)
        TranslateSettings.setTextColor(context, new.text)
        TranslateSettings.setBoxOpacity(context, new.opacity)
    }
    val region = style.display == OverlayStyle.DISPLAY_REGION
    val choose = style.display == OverlayStyle.DISPLAY_SELECT
    // Choices take one colour (their highlight); covering takes a box and a text colour.
    val frameOnly = region || choose

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Overline("Hiển thị bản dịch")
        HaloCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Segmented(
                listOf(OverlayStyle.DISPLAY_COVER to "Ghi đè", OverlayStyle.DISPLAY_SELECT to "Tự chọn", OverlayStyle.DISPLAY_REGION to "Khoanh vùng"),
                selected = style.display,
            ) { save(style.copy(display = it)) }
            Hint(
                if (choose) {
                    "Chỉ dịch đoạn bạn chọn: kéo qua chữ để bôi chọn (kéo hai đầu để chỉnh), rồi bấm Dịch. Chưa chọn thì chưa gửi gì đi."
                } else if (region) {
                    "Chỉ dịch vùng bạn khoanh: kéo để vẽ một khung (kéo các góc để chỉnh), chữ trong khung được dịch khi bấm Dịch. Chưa khoanh thì chưa gửi gì đi."
                } else {
                    "Mỗi đoạn chữ được phủ bằng bản dịch của nó, ngay tại chỗ. Chạm vào một bản dịch để xem lại chữ gốc của nó; giữ tay trên màn hình để xem toàn bộ chữ gốc, thả ra là về bản dịch."
                },
            )
            LookPreview(style)

            // "Tự chọn màu" stays chosen while its swatches are used, even on a ready-made pair's colour.
            var own by remember { mutableStateOf(colourChoice(style, frameOnly) == CHOICE_OWN) }
            ColourSelect(style, frameOnly, own) { new, pickedOwn ->
                own = pickedOwn
                save(new)
            }
            if (style.custom && own) {
                Text(if (frameOnly) "Tự chọn màu" else "Màu nền", style = MaterialTheme.typography.bodyMedium, color = Halo.colors.ink2)
                SwatchRow(style.box) { save(style.copy(box = it)) }
                if (!frameOnly) {
                    Text("Màu chữ", style = MaterialTheme.typography.bodyMedium, color = Halo.colors.ink2)
                    SwatchRow(style.text) { save(style.copy(text = it)) }
                }
            }
            // A covering box's opacity, for a ready-made pair as for one's own colours.
            if (style.custom && !frameOnly) {
                SliderRow(
                    label = "Độ đậm của nền",
                    valueText = "${style.opacity}%",
                    value = style.opacity.toFloat(),
                    range = OverlayStyle.MIN_OPACITY..100,
                    step = 5f,
                    onChange = { style = style.copy(opacity = it.toInt()) },
                    onDone = { save(style) },
                )
            }
            if (!style.custom) {
                Hint(
                    if (frameOnly) {
                        "Khung theo màu chủ đạo của app. Chọn một màu nổi bật nếu khung khó thấy trên trang bạn hay đọc."
                    } else {
                        "Lấy màu nền và màu chữ ngay chỗ đó trên màn hình, để bản dịch hoà vào trang. Chọn một mẫu màu để bản dịch nổi bật hơn."
                    },
                )
            }
        }
    }
}

/** A small mock page with one piece of text shown the chosen way. */
@Composable
private fun LookPreview(style: OverlayStyle) {
    val page = Color(0xFFF4F1EA)
    val ink = Color(0xFF2B2B2B)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(page).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("长城是中国古代的军事防御工程", fontSize = 13.sp, color = ink.copy(alpha = 0.55f))
        if (style.display == OverlayStyle.DISPLAY_SELECT) {
            // A word chosen and its "Dịch" bubble.
            val tint = if (style.custom) Color(style.box or 0xFF000000.toInt()) else Halo.colors.accent
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.clip(RoundedCornerShape(4.dp)).background(tint.copy(alpha = 0.36f)).padding(horizontal = 4.dp, vertical = 2.dp)) {
                    Text("示例文字", fontSize = 15.sp, color = ink)
                }
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp)).background(Halo.colors.surface).padding(horizontal = 6.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Halo.colors.accent).padding(horizontal = 12.dp, vertical = 5.dp)) {
                        Text("Dịch", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }
                    Box(Modifier.clip(RoundedCornerShape(16.dp)).background(Halo.colors.surface2).padding(horizontal = 12.dp, vertical = 5.dp)) {
                        Text("Sao chép", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Halo.colors.ink)
                    }
                }
            }
        } else if (style.display == OverlayStyle.DISPLAY_REGION) {
            val frame = if (style.custom) Color(style.box or 0xFF000000.toInt()) else Halo.colors.accent
            Box(
                Modifier
                    .border(3.dp, if (frame.luminance() > 0.5f) Color(0x8C000000) else Color(0xB3FFFFFF), RoundedCornerShape(6.dp))
                    .border(2.dp, frame, RoundedCornerShape(6.dp))
                    .background(frame.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            ) { Text("这是一段示例文字", fontSize = 15.sp, color = ink) }
            Box(
                Modifier.clip(RoundedCornerShape(12.dp)).background(Halo.colors.surface).padding(horizontal = 12.dp, vertical = 8.dp),
            ) { Text("Đây là một đoạn văn mẫu", fontSize = 14.sp, color = Halo.colors.ink) }
        } else {
            val (bg, fg) = if (style.custom) Color(style.boxWithAlpha) to Color(style.text) else page to ink
            Box(Modifier.clip(RoundedCornerShape(4.dp)).background(bg).padding(horizontal = 6.dp, vertical = 3.dp)) {
                Text("Đây là một đoạn văn mẫu", fontSize = 15.sp, color = fg)
            }
        }
        Text("其他段落保持原样", fontSize = 13.sp, color = ink.copy(alpha = 0.55f))
    }
}

private const val CHOICE_DEFAULT = "default"
private const val CHOICE_OWN = "own"

/** Which entry of [ColourSelect] [style] is: the default, a ready-made one (by name), or the user's own colours. */
private fun colourChoice(style: OverlayStyle, frameOnly: Boolean, own: Boolean = false): String {
    if (!style.custom) return CHOICE_DEFAULT
    if (own) return CHOICE_OWN
    // A choice only shows its box colour: a preset is matched on it alone.
    return OverlayStyle.PRESETS.firstOrNull { it.box == style.box && (frameOnly || it.text == style.text) }?.name ?: CHOICE_OWN
}

/**
 * The colours as one select: the default, each ready-made pair and "Tự chọn màu" (the swatches
 * then show under it). Each entry shows its colours as they would look.
 */
@Composable
private fun ColourSelect(style: OverlayStyle, frameOnly: Boolean, own: Boolean, onChange: (OverlayStyle, Boolean) -> Unit) {
    val c = Halo.colors
    val defaultLeading: @Composable () -> Unit = if (frameOnly) {
        { ColourDot(c.accent, null) }
    } else {
        { ColourDot(Color(0xFFF4F1EA), Color(0xFF2B2B2B)) }
    }
    val options = buildList {
        add(
            SelectOption(
                CHOICE_DEFAULT,
                if (frameOnly) "Mặc định" else "Theo màn hình",
                detail = if (frameOnly) "Màu chủ đạo của app" else "Lấy màu ngay trên trang, để bản dịch hoà vào",
                leading = defaultLeading,
            ),
        )
        OverlayStyle.PRESETS.forEach { p ->
            add(
                SelectOption(
                    p.name,
                    // A frame has no text: "Đen chữ vàng" is just black there.
                    if (frameOnly) p.name.substringBefore(" chữ") else p.name,
                    leading = { ColourDot(Color(p.box), if (frameOnly) null else Color(p.text)) },
                ),
            )
        }
        add(
            SelectOption(
                CHOICE_OWN,
                "Tự chọn màu",
                detail = if (frameOnly) "Chọn màu khung trong bảng màu" else "Chọn màu nền, màu chữ và độ đậm",
                leading = if (style.custom && own) {
                    { ColourDot(Color(style.box or 0xFF000000.toInt()), if (frameOnly) null else Color(style.text)) }
                } else {
                    { RainbowDot() }
                },
            ),
        )
    }
    HaloSelect(
        label = if (frameOnly) "Màu vùng chọn" else "Màu bản dịch",
        options = options,
        selected = colourChoice(style, frameOnly, own),
        sheetTitle = if (frameOnly) "Chọn màu vùng chọn" else "Chọn màu bản dịch",
    ) { choice ->
        when (choice) {
            CHOICE_DEFAULT -> onChange(style.copy(custom = false), false)
            // Starts from the colours in use; the swatches show under the select.
            CHOICE_OWN -> onChange(style.copy(custom = true), true)
            else -> OverlayStyle.PRESETS.first { it.name == choice }.let { p -> onChange(style.copy(custom = true, box = p.box, text = p.text), false) }
        }
    }
}

/** A colour as a round swatch, with "Aa" in [text] when there is a text colour. */
@Composable
private fun ColourDot(box: Color, text: Color?) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).background(box).border(1.dp, Color(0x22000000), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (text != null) Text("Aa", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = text)
    }
}

/** "Any colour": a colour wheel. */
@Composable
private fun RainbowDot() {
    val wheel = Brush.sweepGradient(
        listOf(
            Color(0xFFE53935), Color(0xFFFF9F1C), Color(0xFFFFE14D), Color(0xFF1E8E3E),
            Color(0xFF00A3C4), Color(0xFF2F45D1), Color(0xFF8E44E0), Color(0xFFE53935),
        ),
    )
    Box(Modifier.size(30.dp).clip(CircleShape).background(wheel).border(1.dp, Color(0x22000000), CircleShape))
}

/** One colour to pick from [OverlayStyle.SWATCHES]. */
@Composable
private fun SwatchRow(selected: Int, onPick: (Int) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OverlayStyle.SWATCHES.forEach { color ->
            val chosen = (color or 0xFF000000.toInt()) == (selected or 0xFF000000.toInt())
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .border(if (chosen) 3.dp else 1.dp, if (chosen) Halo.colors.accent else Color(0x33000000), CircleShape)
                    .padding(if (chosen) 5.dp else 0.dp)
                    .clip(CircleShape)
                    .background(Color(color))
                    .clickable { onPick(color) }
                    .semantics { role = Role.RadioButton; this.selected = chosen; contentDescription = "Màu #%06X".format(color and 0xFFFFFF) },
            )
        }
    }
}

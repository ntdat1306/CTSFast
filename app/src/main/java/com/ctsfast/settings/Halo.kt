// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.app.Activity
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.ctsfast.R
import kotlin.math.abs

/*
 * "Halo", the Settings design system: a cool grey ground, white cards, bold ink and a single indigo
 * accent, so that the floating button's orb is the only colourful thing on screen. The light values
 * are the design's; the dark ones are derived from them (same roles, text kept at 4.5:1 or more).
 */

@Immutable
internal class HaloColors(
    /** Screen background. */
    val bg: Color,
    /** Cards and groups. */
    val surface: Color,
    /** Slider track, neutral icon tiles and chips, list dividers. */
    val surface2: Color,
    /** Segmented control and the bubble preview's backdrop. */
    val surface3: Color,
    val line: Color,
    val ink: Color,
    val ink2: Color,
    /** Zero mark on two-way sliders. */
    val tick: Color,
    val accent: Color,
    val onAccent: Color,
    /** Selected / tonal background, with [accent] text. */
    val accentSoft: Color,
    val switchOff: Color,
    val success: Color,
    val successSoft: Color,
    /** Warning dot and badge mark; [warningText] for text on [warningSoft]. */
    val warning: Color,
    val warningText: Color,
    val warningSoft: Color,
    /** Body text of the tip card on [warningSoft]. */
    val warningInk: Color,
    val danger: Color,
    val dangerSoft: Color,
    /** Placeholder "app" lines in the bubble preview. */
    val previewLine: Color,
    val previewLine2: Color,
    val previewChip: Color,
)

internal val HaloLight = HaloColors(
    bg = Color(0xFFF3F4F7), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFEBEDF2), surface3 = Color(0xFFE4E7EE),
    line = Color(0xFFDDE0E8), ink = Color(0xFF12141A), ink2 = Color(0xFF545B6B), tick = Color(0xFFA9AFBC),
    accent = Color(0xFF2F45D1), onAccent = Color(0xFFFFFFFF), accentSoft = Color(0xFFE7EAFC), switchOff = Color(0xFFCDD1DB),
    success = Color(0xFF1B7A45), successSoft = Color(0xFFE3F2E9),
    warning = Color(0xFF9A6200), warningText = Color(0xFF8A5700), warningSoft = Color(0xFFFBEFD9), warningInk = Color(0xFF5E3C00),
    danger = Color(0xFFC4302B), dangerSoft = Color(0xFFFBE6E5),
    previewLine = Color(0xFFD3D7E0), previewLine2 = Color(0xFFD9DDE5), previewChip = Color(0xD9FFFFFF),
)

internal val HaloDark = HaloColors(
    bg = Color(0xFF0E1015), surface = Color(0xFF181B22), surface2 = Color(0xFF232731), surface3 = Color(0xFF262A34),
    line = Color(0xFF2E333E), ink = Color(0xFFEEF0F5), ink2 = Color(0xFFA3A9B8), tick = Color(0xFF6B7282),
    accent = Color(0xFF9AA8FF), onAccent = Color(0xFF10163F), accentSoft = Color(0xFF262D58), switchOff = Color(0xFF4A505E),
    success = Color(0xFF6FCF97), successSoft = Color(0xFF173426),
    warning = Color(0xFFE0A53B), warningText = Color(0xFFE6B35A), warningSoft = Color(0xFF3A2C12), warningInk = Color(0xFFF1D29A),
    danger = Color(0xFFFF8A80), dangerSoft = Color(0xFF3D1D1C),
    previewLine = Color(0xFF353A47), previewLine2 = Color(0xFF30353F), previewChip = Color(0xD9181B22),
)

/** These colours with another accent (the palette picked on the "Giao diện" page). */
internal fun HaloColors.withAccent(accent: Color, onAccent: Color, accentSoft: Color) = HaloColors(
    bg = bg, surface = surface, surface2 = surface2, surface3 = surface3, line = line, ink = ink, ink2 = ink2, tick = tick,
    accent = accent, onAccent = onAccent, accentSoft = accentSoft, switchOff = switchOff,
    success = success, successSoft = successSoft,
    warning = warning, warningText = warningText, warningSoft = warningSoft, warningInk = warningInk,
    danger = danger, dangerSoft = dangerSoft,
    previewLine = previewLine, previewLine2 = previewLine2, previewChip = previewChip,
)

private val LocalHaloColors = staticCompositionLocalOf { HaloLight }
private val LocalHaloDark = staticCompositionLocalOf { false }

internal object Halo {
    val colors: HaloColors
        @Composable @ReadOnlyComposable get() = LocalHaloColors.current

    /** Whether the screens are dark: as the phone is set, or as picked on the "Giao diện" page. */
    val dark: Boolean
        @Composable @ReadOnlyComposable get() = LocalHaloDark.current
}

private val HaloFont = FontFamily(
    Font(R.font.be_vietnam_pro_regular, FontWeight.Normal),
    Font(R.font.be_vietnam_pro_medium, FontWeight.Medium),
    Font(R.font.be_vietnam_pro_semibold, FontWeight.SemiBold),
    Font(R.font.be_vietnam_pro_bold, FontWeight.Bold),
)

private fun style(family: FontFamily, size: Int, line: Int, weight: FontWeight, spacing: Float = 0f) = TextStyle(
    fontFamily = family, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = spacing.em,
)

/**
 * The design's type scale on Material roles, so Material components pick it up too:
 * headlineMedium = display, titleLarge = page title, titleMedium = card title, bodyLarge = setting
 * title, bodyMedium = supporting text, bodySmall = hints, labelLarge = buttons, labelMedium = chips
 * and values, labelSmall = section overlines (shown in capitals).
 */
private fun haloTypography(family: FontFamily) = Typography().let { base ->
    Typography(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = style(family, 30, 36, FontWeight.Bold, -0.02f),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = style(family, 22, 28, FontWeight.SemiBold),
        titleMedium = style(family, 20, 26, FontWeight.SemiBold),
        titleSmall = style(family, 18, 24, FontWeight.SemiBold),
        bodyLarge = style(family, 16, 22, FontWeight.Medium),
        bodyMedium = style(family, 14, 20, FontWeight.Normal),
        bodySmall = style(family, 13, 18, FontWeight.Normal),
        labelLarge = style(family, 15, 20, FontWeight.SemiBold),
        labelMedium = style(family, 13, 16, FontWeight.SemiBold),
        labelSmall = style(family, 12, 16, FontWeight.SemiBold, 0.06f),
    )
}

private val HaloTypography = haloTypography(HaloFont)
private val SystemTypography = haloTypography(FontFamily.Default)

private fun TextStyle.scaled(k: Float) = copy(
    fontSize = if (fontSize.isSp) fontSize * k else fontSize,
    lineHeight = if (lineHeight.isSp) lineHeight * k else lineHeight,
)

/**
 * [this] with every size times [k]. In the type scale rather than the screen's density: sheets and
 * dialogs are windows of their own, which take the phone's density again but keep the theme.
 */
internal fun Typography.scaled(k: Float): Typography = if (k == 1f) this else Typography(
    displayLarge = displayLarge.scaled(k), displayMedium = displayMedium.scaled(k), displaySmall = displaySmall.scaled(k),
    headlineLarge = headlineLarge.scaled(k), headlineMedium = headlineMedium.scaled(k), headlineSmall = headlineSmall.scaled(k),
    titleLarge = titleLarge.scaled(k), titleMedium = titleMedium.scaled(k), titleSmall = titleSmall.scaled(k),
    bodyLarge = bodyLarge.scaled(k), bodyMedium = bodyMedium.scaled(k), bodySmall = bodySmall.scaled(k),
    labelLarge = labelLarge.scaled(k), labelMedium = labelMedium.scaled(k), labelSmall = labelSmall.scaled(k),
)

/**
 * Corner radii: sm 8, md 14, lg 22 (cards), full (buttons, chips). Text fields take extraSmall
 * (Material's own choice): 14, as md, so they sit well in a 22 card (8 looked square).
 */
private val HaloShapes = Shapes(
    extraSmall = RoundedCornerShape(14.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

internal val CardShape = RoundedCornerShape(22.dp)

/**
 * The app's theme, as set on the "Giao diện" page: light or dark, the palette's accent, the font
 * and the size of the text. [sheet]: the "Dịch câu" sheet's colours (see [sheetColors]).
 */
@Composable
internal fun HaloTheme(sheet: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    Appearance.ensureLoaded(context)
    val dark = Appearance.isDark(isSystemInDarkTheme())
    val palette = Appearance.palette
    val c = if (sheet) sheetColors(palette, dark) else appColors(palette, dark)
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = c.accent, onPrimary = c.onAccent,
        primaryContainer = c.accentSoft, onPrimaryContainer = c.accent,
        secondary = c.accent, onSecondary = c.onAccent,
        secondaryContainer = c.accentSoft, onSecondaryContainer = c.accent,
        background = c.bg, onBackground = c.ink,
        surface = c.surface, onSurface = c.ink,
        surfaceVariant = c.surface2, onSurfaceVariant = c.ink2,
        surfaceContainerLowest = c.surface, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
        surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface2,
        outline = c.tick, outlineVariant = c.line,
        error = c.danger, onError = c.onAccent,
    )
    // The status bar's icons dark on a light screen, light on a dark one, whatever the phone's theme.
    val view = LocalView.current
    val window = (context as? Activity)?.window
    if (window != null && !view.isInEditMode) {
        SideEffect {
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    // The font and the text size picked (on top of the phone's own size).
    val font = Appearance.font
    val scale = Appearance.textSize.scale
    val typography = remember(font, scale) { (if (font == AppFont.SYSTEM) SystemTypography else HaloTypography).scaled(scale) }
    CompositionLocalProvider(LocalHaloColors provides c, LocalHaloDark provides dark) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = HaloShapes) {
            // No Scaffold/Surface around the screen: give plain Text its ink here.
            CompositionLocalProvider(LocalContentColor provides c.ink, content = content)
        }
    }
}

// ---- Building blocks ----------------------------------------------------------------------------

/** White card, corner 22. Groups of rows pass no padding (rows pad themselves, dividers run edge to edge). */
@Composable
internal fun HaloCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier.fillMaxWidth().clip(CardShape).background(Halo.colors.surface).padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

/** Section heading above a card: small capitals in the secondary ink, with an optional value at the right. */
@Composable
internal fun Overline(text: String, trailing: String? = null, trailingColor: Color = Halo.colors.ink2) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = Halo.colors.ink2,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelMedium, color = trailingColor)
    }
}

/** Hairline between rows of a group, starting at [start] (under the text, past any icon). */
@Composable
internal fun GroupDivider(start: Dp = 16.dp) {
    Box(Modifier.fillMaxWidth().padding(start = start).height(1.dp).background(Halo.colors.surface2))
}

/** Padding of a row inside a group card. */
internal val RowPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)

/**
 * 52 x 32 switch with a 24 dp white knob in both states. Pass a null [onCheckedChange] when the whole
 * row is the toggle (the design: the row is the touch target, not only the switch).
 */
@Composable
internal fun HaloSwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    val c = Halo.colors
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        // Any thumb content makes Material draw the knob full size when off as well.
        thumbContent = {},
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White, checkedTrackColor = c.accent, checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = Color.White, uncheckedTrackColor = c.switchOff, uncheckedBorderColor = Color.Transparent,
        ),
    )
}

/**
 * Material slider drawn the Halo way: a 6 dp track in [HaloColors.surface2], the accent fill from
 * [fillFrom] (the start, or 0 on a two-way slider, which then gets a zero mark) to the value, and a
 * white 24 dp knob with an accent ring.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HaloSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    fillFrom: Float = valueRange.start,
    onValueChangeFinished: () -> Unit = {},
) {
    val c = Halo.colors
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    fun fraction(v: Float) = ((v - valueRange.start) / span).coerceIn(0f, 1f)
    Slider(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        valueRange = valueRange,
        onValueChangeFinished = onValueChangeFinished,
        thumb = {
            Box(
                Modifier
                    .size(24.dp)
                    .shadow(1.dp, CircleShape)
                    .background(Color.White, CircleShape)
                    .border(2.dp, c.accent, CircleShape)
            )
        },
        track = {
            Canvas(Modifier.fillMaxWidth().height(24.dp)) {
                val h = 6.dp.toPx()
                val top = (size.height - h) / 2f
                val r = CornerRadius(h / 2f)
                drawRoundRect(c.surface2, Offset(0f, top), Size(size.width, h), r)
                val a = fraction(fillFrom) * size.width
                val b = fraction(value) * size.width
                if (b != a) drawRoundRect(c.accent, Offset(minOf(a, b), top), Size(kotlin.math.abs(b - a), h), r)
                if (fillFrom > valueRange.start) {
                    val tick = 14.dp.toPx()
                    drawLine(
                        c.tick, Offset(a, (size.height - tick) / 2f), Offset(a, (size.height + tick) / 2f),
                        strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round,
                    )
                }
            }
        },
    )
}

/** Two-or-more-way choice: a grey trough with the selected option raised on a white tile. */
@Composable
internal fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    val c = Halo.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface3)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(if (options.size >= 5) 2.dp else 4.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isSelected) c.surface else Color.Transparent,
                shadowElevation = if (isSelected) 1.dp else 0.dp,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .selectable(selected = isSelected, role = Role.RadioButton, onClick = { onSelect(value) }),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        // Five options side by side: a size down, so two-word labels stay on one line.
                        style = MaterialTheme.typography.labelLarge.let { if (options.size >= 5) it.copy(fontSize = 12.5.sp) else it },
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) c.ink else c.ink2,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

internal enum class Tone { SUCCESS, WARNING, DANGER, NEUTRAL }

/** ok = true → success, false → danger, null (unknown, or needs setting up) → warning. */
internal fun toneOf(ok: Boolean?): Tone = when (ok) {
    true -> Tone.SUCCESS
    false -> Tone.DANGER
    null -> Tone.WARNING
}

private class ToneColors(val soft: Color, val dot: Color, val text: Color)

@Composable
@ReadOnlyComposable
private fun colorsOf(tone: Tone): ToneColors {
    val c = Halo.colors
    return when (tone) {
        Tone.SUCCESS -> ToneColors(c.successSoft, c.success, c.success)
        Tone.WARNING -> ToneColors(c.warningSoft, c.warning, c.warningText)
        Tone.DANGER -> ToneColors(c.dangerSoft, c.danger, c.danger)
        Tone.NEUTRAL -> ToneColors(c.surface2, c.ink2, c.ink2)
    }
}

/** Text colour that goes with [tone] on a white card (e.g. a check's detail line). */
@Composable
@ReadOnlyComposable
internal fun toneTextColor(tone: Tone): Color = if (tone == Tone.NEUTRAL) Halo.colors.ink2 else colorsOf(tone).text

/** Pill with a status dot, in place of coloured words at the end of a line. Long text wraps inside it. */
@Composable
internal fun StatusChip(text: String, tone: Tone, modifier: Modifier = Modifier) {
    val t = colorsOf(tone)
    Row(
        modifier
            .heightIn(min = 26.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(t.soft)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).background(t.dot, CircleShape))
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = t.text,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/** Round 24 dp check badge: ✓ success, ! warning, ✕ danger. */
@Composable
internal fun StatusBadge(tone: Tone) {
    val t = colorsOf(tone)
    Canvas(Modifier.size(24.dp)) {
        // Drawn in the design's 24-unit box.
        val u = size.width / 24f
        drawCircle(t.soft, radius = 10f * u)
        val w = 2f * u
        when (tone) {
            Tone.SUCCESS, Tone.NEUTRAL -> {
                val path = Path().apply {
                    moveTo(8f * u, 12.5f * u)
                    lineTo(10.7f * u, 15.2f * u)
                    lineTo(16.2f * u, 9.6f * u)
                }
                drawPath(path, t.dot, style = Stroke(width = w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            Tone.WARNING -> {
                drawLine(t.dot, Offset(12f * u, 7.5f * u), Offset(12f * u, 13f * u), w, StrokeCap.Round)
                drawCircle(t.dot, radius = 1.2f * u, center = Offset(12f * u, 16.3f * u))
            }
            Tone.DANGER -> {
                drawLine(t.dot, Offset(9f * u, 9f * u), Offset(15f * u, 15f * u), w, StrokeCap.Round)
                drawLine(t.dot, Offset(15f * u, 9f * u), Offset(9f * u, 15f * u), w, StrokeCap.Round)
            }
        }
    }
}

/** 40 dp rounded tile holding a row's icon: accent on [HaloColors.accentSoft], or ink on grey. */
@Composable
internal fun IconTile(@DrawableRes icon: Int, accent: Boolean) {
    val c = Halo.colors
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (accent) c.accentSoft else c.surface2),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = if (accent) c.accent else c.ink, modifier = Modifier.size(22.dp))
    }
}

/** Compact tonal action inside a row (36 dp). */
@Composable
internal fun SmallTonalButton(text: String, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 36.dp),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
    ) { Text(text, style = MaterialTheme.typography.labelLarge, fontSize = 14.sp) }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.ctsfast.trigger.TriggerConfig

/** Light, dark, or as the phone is set. */
internal enum class ThemeMode(val label: String) { SYSTEM("Theo máy"), LIGHT("Sáng"), DARK("Tối") }

/** The size of all text, as a factor on the design's sizes (and on the phone's own text size). */
internal enum class TextSize(val label: String, val scale: Float) { SMALL("Nhỏ", 0.9f), MEDIUM("Vừa", 1f), LARGE("Lớn", 1.12f) }

/** The app's own typeface, or the phone's. */
internal enum class AppFont(val label: String) { BE_VIETNAM("Be Vietnam Pro"), SYSTEM("Font của máy") }

/**
 * A colour scheme to pick: the accent on a light screen ([light], dark enough for white text and
 * for text on white) and on a dark one ([dark], light enough on dark grey), and the pair the glow
 * of the "Dịch câu" sheet goes between, [deep] to [pale].
 */
internal class Palette(val id: String, val label: String, val light: Color, val dark: Color, val deep: Color, val pale: Color)

/**
 * The look of the whole app, as picked on the "Giao diện" page: kept in the settings and held
 * here as state, so every screen showing it follows a change at once.
 */
internal object Appearance {
    val PALETTES = listOf(
        Palette("blue", "Xanh dương", Color(0xFF2F45D1), Color(0xFF9AA8FF), Color(0xFF1B2A80), Color(0xFFC3CCFF)),
        Palette("lime", "Xanh chanh", Color(0xFF4F6B0A), Color(0xFFDBEF90), Color(0xFF243100), Color(0xFFDBEF90)),
        Palette("violet", "Tím", Color(0xFF6A3FD1), Color(0xFFC3B1FF), Color(0xFF2A1460), Color(0xFFDCD0FF)),
        Palette("teal", "Xanh ngọc", Color(0xFF0B7A70), Color(0xFF7FDCCF), Color(0xFF053A35), Color(0xFFB4F1E7)),
        Palette("orange", "Cam", Color(0xFFB9520C), Color(0xFFFFB37E), Color(0xFF3D1C04), Color(0xFFFFD8B5)),
        Palette("pink", "Hồng", Color(0xFFBE2A6A), Color(0xFFFF9EC6), Color(0xFF3E0B24), Color(0xFFFFCCE0)),
    )

    private const val KEY_MODE = "ui_mode"
    private const val KEY_PALETTE = "ui_palette"
    private const val KEY_TEXT_SIZE = "ui_text_size"
    private const val KEY_FONT = "ui_font"
    private const val KEY_GLASS = "ui_glass"

    var mode by mutableStateOf(ThemeMode.SYSTEM)
        private set
    var palette by mutableStateOf(PALETTES[0])
        private set
    var textSize by mutableStateOf(TextSize.MEDIUM)
        private set
    var font by mutableStateOf(AppFont.BE_VIETNAM)
        private set
    /**
     * Glass on what the floating button opens (the "Dịch câu" sheet, the "Dịch AI" bar and cards);
     * never on the settings.
     */
    var glass by mutableStateOf(true)
        private set

    private var loaded = false

    /** Reads the settings, the first time (each activity calls it before drawing). */
    fun ensureLoaded(context: Context) {
        if (!loaded) reload(context)
    }

    /** Reads the settings again (after they are reset). */
    fun reload(context: Context) {
        val p = TriggerConfig.prefs(context)
        mode = enumOr(p.getString(KEY_MODE, null), ThemeMode.SYSTEM)
        palette = paletteById(p.getString(KEY_PALETTE, null))
        textSize = enumOr(p.getString(KEY_TEXT_SIZE, null), TextSize.MEDIUM)
        font = enumOr(p.getString(KEY_FONT, null), AppFont.BE_VIETNAM)
        glass = p.getBoolean(KEY_GLASS, true)
        loaded = true
    }

    fun paletteById(id: String?): Palette = PALETTES.firstOrNull { it.id == id } ?: PALETTES[0]

    fun setMode(context: Context, value: ThemeMode) {
        mode = value
        TriggerConfig.prefs(context).edit().putString(KEY_MODE, value.name).apply()
    }

    fun setPalette(context: Context, value: Palette) {
        palette = value
        TriggerConfig.prefs(context).edit().putString(KEY_PALETTE, value.id).apply()
    }

    fun setTextSize(context: Context, value: TextSize) {
        textSize = value
        TriggerConfig.prefs(context).edit().putString(KEY_TEXT_SIZE, value.name).apply()
    }

    fun setFont(context: Context, value: AppFont) {
        font = value
        TriggerConfig.prefs(context).edit().putString(KEY_FONT, value.name).apply()
    }

    fun setGlass(context: Context, value: Boolean) {
        glass = value
        TriggerConfig.prefs(context).edit().putBoolean(KEY_GLASS, value).apply()
    }

    /** Whether the screens are dark, given the phone's setting ([systemDark]). */
    fun isDark(systemDark: Boolean): Boolean = when (mode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default
}

/** The settings' colours with [palette]'s accent. */
internal fun appColors(palette: Palette, dark: Boolean): HaloColors =
    if (dark) {
        HaloDark.withAccent(palette.dark, onAccent = palette.deep, accentSoft = lerp(HaloDark.surface, palette.dark, 0.22f))
    } else {
        HaloLight.withAccent(palette.light, onAccent = Color.White, accentSoft = lerp(Color.White, palette.light, 0.11f))
    }

/**
 * The "Dịch câu" sheet's colours: glass over the glow. Dark, it is [Palette.deep] near black,
 * lit with [Palette.pale] (the accent); light, a white with a breath of [Palette.pale], the accent
 * the palette's light one. Its greys are black or white through glass, so the glow shows through.
 */
internal fun glassColors(palette: Palette, dark: Boolean): HaloColors =
    if (dark) {
        val p = palette.pale
        HaloColors(
            bg = lerp(Color.Black, palette.deep, 0.3f), surface = lerp(Color.Black, palette.deep, 0.5f),
            surface2 = Color(0x17FFFFFF), surface3 = Color(0x1FFFFFFF), line = Color(0x29FFFFFF),
            ink = lerp(Color.White, p, 0.12f), ink2 = lerp(Color(0xFFA3A9B8), p, 0.35f), tick = lerp(Color(0xFF6B7282), p, 0.2f),
            accent = p, onAccent = palette.deep, accentSoft = p.copy(alpha = 0.14f),
            switchOff = lerp(Color(0xFF4A505E), palette.deep, 0.3f),
            success = HaloDark.success, successSoft = HaloDark.success.copy(alpha = 0.16f),
            warning = HaloDark.warning, warningText = HaloDark.warningText, warningSoft = HaloDark.warning.copy(alpha = 0.2f),
            warningInk = HaloDark.warningInk,
            danger = Color(0xFFFF9A8F), dangerSoft = Color(0x33FF8A80),
            previewLine = Color(0x29FFFFFF), previewLine2 = Color(0x1FFFFFFF), previewChip = lerp(Color.Black, palette.deep, 0.5f).copy(alpha = 0.85f),
        )
    } else {
        val surface = lerp(Color.White, palette.pale, 0.16f)
        HaloColors(
            bg = surface, surface = surface,
            surface2 = Color(0x0F000000), surface3 = Color(0x14000000), line = Color(0x24000000),
            // Hints a shade darker than on a card: the glass lets the app behind show through.
            ink = HaloLight.ink, ink2 = Color(0xFF3F4553), tick = HaloLight.tick,
            accent = palette.light, onAccent = Color.White, accentSoft = palette.light.copy(alpha = 0.12f),
            switchOff = HaloLight.switchOff,
            success = HaloLight.success, successSoft = HaloLight.success.copy(alpha = 0.12f),
            warning = HaloLight.warning, warningText = HaloLight.warningText, warningSoft = HaloLight.warning.copy(alpha = 0.14f),
            warningInk = HaloLight.warningInk,
            danger = HaloLight.danger, dangerSoft = HaloLight.danger.copy(alpha = 0.12f),
            previewLine = Color(0x24000000), previewLine2 = Color(0x1A000000), previewChip = surface.copy(alpha = 0.85f),
        )
    }

/**
 * The "Dịch câu" sheet as a pane of liquid glass, as on iOS: the screen behind blurred through
 * a [tint] ([solid] where the phone cannot blur), its controls clear glass ([fill]) and its edges
 * catching the light, bright at the top left ([rimLight]) and faint at the bottom right
 * ([rimShade]), with a [sheen] across the top. The "Dịch" button is glass tinted with the accent,
 * one colour a little see-through ([button], text [onButton]); [frame] rims the translation.
 *
 * Without the glass ([on] false: turned off on the "Giao diện" page) the same parts are plain: a
 * solid pane, lightly shaded controls with an even hairline, no sheen, a solid button.
 */
internal class GlassStyle(
    val tint: Color,
    val solid: Color,
    val fill: Color,
    val rimLight: Color,
    val rimShade: Color,
    val sheen: Color,
    val button: Color,
    val onButton: Color,
    val frame: Color,
)

internal fun glassStyle(palette: Palette, dark: Boolean, on: Boolean = true): GlassStyle {
    val deep = palette.deep
    val pale = palette.pale
    if (!on) {
        val solid = glassColors(palette, dark).surface
        val shade = if (dark) Color.White else Color.Black
        val lit = glassStyle(palette, dark)
        return GlassStyle(
            tint = solid,
            solid = solid,
            fill = shade.copy(alpha = if (dark) 0.06f else 0.035f),
            rimLight = shade.copy(alpha = 0.12f),
            rimShade = shade.copy(alpha = 0.12f),
            sheen = Color.Transparent,
            button = lit.button.copy(alpha = 1f),
            onButton = lit.onButton,
            frame = lit.frame,
        )
    }
    return if (dark) {
        val base = lerp(Color(0xFF0A0B0E), deep, 0.35f)
        GlassStyle(
            tint = base.copy(alpha = 0.7f),
            solid = base.copy(alpha = 0.97f),
            fill = Color.White.copy(alpha = 0.09f),
            rimLight = Color.White.copy(alpha = 0.5f),
            rimShade = Color.White.copy(alpha = 0.12f),
            sheen = Color.White.copy(alpha = 0.08f),
            button = pale.copy(alpha = 0.9f),
            onButton = deep,
            frame = pale,
        )
    } else {
        val accent = palette.light
        val base = lerp(Color.White, pale, 0.14f)
        GlassStyle(
            tint = base.copy(alpha = 0.62f),
            solid = base.copy(alpha = 0.97f),
            fill = Color.White.copy(alpha = 0.55f),
            rimLight = Color.White,
            rimShade = Color.White.copy(alpha = 0.45f),
            sheen = Color.White.copy(alpha = 0.45f),
            button = lerp(accent, deep, 0.12f).copy(alpha = 0.9f),
            onButton = Color.White,
            frame = accent,
        )
    }
}

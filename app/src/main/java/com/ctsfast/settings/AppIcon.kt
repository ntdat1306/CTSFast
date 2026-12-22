// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.ctsfast.R

/**
 * The app icons to pick from. Each is an activity-alias of the launcher's activity in the manifest
 * (`.icon.[alias]`), and the picked one is the only one enabled: the system keeps that, so there is
 * nothing to save in the settings.
 */
internal enum class AppIcon(
    val alias: String,
    @param:StringRes val title: Int,
    @param:DrawableRes val preview: Int,
) {
    WHITE_BLACK("WhiteBlack", R.string.app_icon_white_black, R.drawable.ic_preview_white_black),
    CREAM("Cream", R.string.app_icon_cream, R.drawable.ic_preview_cream),
    ORANGE("Orange", R.string.app_icon_orange, R.drawable.ic_preview_orange),
    SUNNY_YELLOW("SunnyYellow", R.string.app_icon_sunny_yellow, R.drawable.ic_preview_sunny_yellow),
    COBALT_BLUE("CobaltBlue", R.string.app_icon_cobalt_blue, R.drawable.ic_preview_cobalt_blue),
    MOSS_GREEN("MossGreen", R.string.app_icon_moss_green, R.drawable.ic_preview_moss_green),
    MINT("Mint", R.string.app_icon_mint, R.drawable.ic_preview_mint),
    BLUSH_PINK("BlushPink", R.string.app_icon_blush_pink, R.drawable.ic_preview_blush_pink),
    WINE_RED("WineRed", R.string.app_icon_wine_red, R.drawable.ic_preview_wine_red),
    SKY_BLUE("SkyBlue", R.string.app_icon_sky_blue, R.drawable.ic_preview_sky_blue),
    BLACK_YELLOW("BlackYellow", R.string.app_icon_black_yellow, R.drawable.ic_preview_black_yellow),
    WHITE_BLUE("WhiteBlue", R.string.app_icon_white_blue, R.drawable.ic_preview_white_blue),
    TURQUOISE("Turquoise", R.string.app_icon_turquoise, R.drawable.ic_preview_turquoise),
    INDIGO("Indigo", R.string.app_icon_indigo, R.drawable.ic_preview_indigo),
    STONE_GRAY("StoneGray", R.string.app_icon_stone_gray, R.drawable.ic_preview_stone_gray),
    NAVY_ORANGE("NavyOrange", R.string.app_icon_navy_orange, R.drawable.ic_preview_navy_orange),
    PLUM_ORANGE("PlumOrange", R.string.app_icon_plum_orange, R.drawable.ic_preview_plum_orange),
    OLIVE("Olive", R.string.app_icon_olive, R.drawable.ic_preview_olive),
    HOT_PINK("HotPink", R.string.app_icon_hot_pink, R.drawable.ic_preview_hot_pink),
    LAVENDER("Lavender", R.string.app_icon_lavender, R.drawable.ic_preview_lavender),
    GREEN("Green", R.string.app_icon_green, R.drawable.ic_preview_green),
    LIME("Lime", R.string.app_icon_lime, R.drawable.ic_preview_lime),
    BEIGE_BROWN("BeigeBrown", R.string.app_icon_beige_brown, R.drawable.ic_preview_beige_brown),
    BLACK_ORANGE("BlackOrange", R.string.app_icon_black_orange, R.drawable.ic_preview_black_orange),
    BLACK_WHITE("BlackWhite", R.string.app_icon_black_white, R.drawable.ic_preview_black_white),
    WHITE_PURPLE("WhitePurple", R.string.app_icon_white_purple, R.drawable.ic_preview_white_purple),
    ELECTRIC_BLUE_PINK("ElectricBluePink", R.string.app_icon_electric_blue_pink, R.drawable.ic_preview_electric_blue_pink),
    TEAL_CORAL("TealCoral", R.string.app_icon_teal_coral, R.drawable.ic_preview_teal_coral),
    YELLOW_PURPLE("YellowPurple", R.string.app_icon_yellow_purple, R.drawable.ic_preview_yellow_purple),
    PINK_BLUE("PinkBlue", R.string.app_icon_pink_blue, R.drawable.ic_preview_pink_blue);

    private fun component(context: Context) = ComponentName(context.packageName, "com.ctsfast.icon.$alias")

    companion object {
        /** The alias enabled in the manifest. */
        val DEFAULT = WHITE_BLACK

        fun current(context: Context): AppIcon {
            val pm = context.packageManager
            return entries.firstOrNull {
                pm.getComponentEnabledSetting(it.component(context)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } ?: DEFAULT
        }

        /**
         * Turns [DEFAULT] off when another icon is picked. A release that changes the default enables
         * the new one in its manifest, also for a user who had picked another: without this the
         * launcher would show both. Called after an app update, and before a change.
         */
        fun dropUnpickedDefault(context: Context) {
            if (current(context) == DEFAULT) return
            val pm = context.packageManager
            val default = DEFAULT.component(context)
            if (pm.getComponentEnabledSetting(default) == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) {
                pm.setComponentEnabledSetting(default, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }

        fun apply(context: Context, icon: AppIcon) {
            dropUnpickedDefault(context)
            val old = current(context)
            if (old == icon) return
            val pm = context.packageManager
            val on = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            val off = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            // Without it the app, and a running floating button, would be killed.
            val flag = PackageManager.DONT_KILL_APP
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.setComponentEnabledSettings(
                    listOf(
                        PackageManager.ComponentEnabledSetting(icon.component(context), on, flag),
                        PackageManager.ComponentEnabledSetting(old.component(context), off, flag),
                    ),
                )
            } else {
                // The new one first, so the app is never without an icon.
                pm.setComponentEnabledSetting(icon.component(context), on, flag)
                pm.setComponentEnabledSetting(old.component(context), off, flag)
            }
        }
    }
}

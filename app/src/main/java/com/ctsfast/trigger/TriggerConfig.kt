// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.trigger

import android.content.Context
import android.content.SharedPreferences

/** User-tunable trigger parameters, stored in plain SharedPreferences so the hot path can read them cheaply. */
data class TriggerConfig(
    val launchDelayMs: Int,
    val tileDelayMs: Int,
    val vibrate: Boolean,
    /** null means "pass null"; an empty field in Settings maps to null. */
    val attributionTag: String?,
    val flags: Int,
    /**
     * "Nút nổi gọi CTS như mở app": a tap on the floating button opens [com.ctsfast.entry.TriggerActivity],
     * which calls CTS from the foreground with the app's entry point, exactly as the launcher icon.
     * For ROMs that drop the call from the background service or do not take the button's entry
     * point (seen on a OnePlus with ColorOS: the icon opened CTS, the button nothing). A little slower.
     */
    val bubbleViaApp: Boolean = DEFAULT_BUBBLE_VIA_APP,
) {
    companion object {
        const val FILE = "config"
        const val KEY_LAUNCH_DELAY = "launch_delay_ms"
        const val KEY_TILE_DELAY = "tile_delay_ms"
        const val KEY_VIBRATE = "vibrate"
        const val KEY_ATTRIBUTION_TAG = "attribution_tag"
        const val KEY_FLAGS = "flags"
        const val KEY_BUBBLE_VIA_APP = "bubble_via_app"

        const val DEFAULT_LAUNCH_DELAY = 0
        const val DEFAULT_TILE_DELAY = 300
        const val DEFAULT_VIBRATE = false
        const val DEFAULT_ATTRIBUTION_TAG = "hyperOS_home"
        const val DEFAULT_FLAGS = 7
        const val DEFAULT_BUBBLE_VIA_APP = false
        const val MAX_DELAY = 800

        fun prefs(context: Context): SharedPreferences =
            context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

        fun load(context: Context): TriggerConfig {
            val p = prefs(context)
            return TriggerConfig(
                launchDelayMs = p.getInt(KEY_LAUNCH_DELAY, DEFAULT_LAUNCH_DELAY).coerceIn(0, MAX_DELAY),
                tileDelayMs = p.getInt(KEY_TILE_DELAY, DEFAULT_TILE_DELAY).coerceIn(0, MAX_DELAY),
                vibrate = p.getBoolean(KEY_VIBRATE, DEFAULT_VIBRATE),
                attributionTag = p.getString(KEY_ATTRIBUTION_TAG, DEFAULT_ATTRIBUTION_TAG)?.takeIf { it.isNotEmpty() },
                flags = p.getInt(KEY_FLAGS, DEFAULT_FLAGS),
                bubbleViaApp = p.getBoolean(KEY_BUBBLE_VIA_APP, DEFAULT_BUBBLE_VIA_APP),
            )
        }
    }
}

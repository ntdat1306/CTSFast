// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.trigger

import android.content.Intent

/** Where a trigger came from. [entryPoint] is sent to Google as `omni.entry_point`. */
enum class TriggerSource(val entryPoint: Int, val label: String) {
    APP(1, "Mở app"),
    TILE(2, "Tile"),
    BUBBLE(3, "Nút nổi"),
    SETTINGS_TEST(1, "Test trong Settings"),
    /** The floating button with "Nút nổi gọi CTS như mở app": through the launcher's activity, its entry point. */
    BUBBLE_VIA_APP(1, "Nút nổi (như mở app)");

    companion object {
        const val EXTRA = "com.ctsfast.extra.SOURCE"

        fun fromIntent(intent: Intent?): TriggerSource = intent?.getStringExtra(EXTRA)?.let(::fromName) ?: APP

        fun fromName(name: String): TriggerSource = entries.firstOrNull { it.name == name } ?: APP
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResetSettingsTest {
    @Test
    fun everyBubbleAndTriggerSettingGoesBackButTheButtonStaysOnOrOff() {
        for (key in listOf("bubble_style", "bubble_color", "bubble_size_pct", "tile_delay_ms", "vibrate", "flags")) {
            assertTrue(key, ResetSettings.resetsConfig(key))
        }
        assertFalse(ResetSettings.resetsConfig("bubble_enabled"))
        // Which tiles are in the panel is not a setting either.
        assertFalse(ResetSettings.resetsConfig("tile_added_CTS"))
    }

    @Test
    fun theApiKeysStayWhenAskedAndGoOtherwise() {
        val connection = listOf("deepseek_key", "openai_key", "custom_key", "provider", "custom_url", "custom_headers", "custom_body", "custom_path")
        val settings = listOf("deepseek_model", "target", "system_prompt", "slang", "text_context_choice", "text_target", "box_color")
        for (key in connection) {
            assertFalse(key, ResetSettings.resetsTranslate(key, keepKeys = true))
            assertTrue(key, ResetSettings.resetsTranslate(key, keepKeys = false))
        }
        for (key in settings) {
            assertTrue(key, ResetSettings.resetsTranslate(key, keepKeys = true))
            assertTrue(key, ResetSettings.resetsTranslate(key, keepKeys = false))
        }
    }
}

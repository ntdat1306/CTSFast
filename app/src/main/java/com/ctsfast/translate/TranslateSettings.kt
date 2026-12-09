// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.content.Context
import android.content.SharedPreferences

/**
 * The AI "Dịch câu" translates with, and the sheet's choices, kept in their own prefs file (API keys
 * stay out of the main config, and the app has backups off). Every provider keeps its own key,
 * model and URL, so switching back and forth loses nothing.
 */
data class TranslateSettings(val provider: ProviderConfig) {
    companion object {
        private const val FILE = "translate"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_CUSTOM_HEADERS = "custom_headers"
        private const val KEY_CUSTOM_BODY = "custom_body"
        private const val KEY_CUSTOM_PATH = "custom_path"
        private const val KEY_TEXT_CONTEXT = "text_context"
        /** The situation picked as an index in the first order (1.29 and 1.30), read once and moved to [KEY_TEXT_SITUATION]. */
        private const val KEY_TEXT_CONTEXT_CHOICE = "text_context_choice"
        /** The situation picked: an index of [TextTranslate.CONTEXTS] as they are ordered now. */
        private const val KEY_TEXT_SITUATION = "text_situation"
        private const val KEY_TEXT_TARGET = "text_target"

        /**
         * What "Dịch AI" (the screen translated with AI) and the "Dịch tiếng lóng" switch, both
         * removed in 1.35, kept here: taken away once, the first time the file is opened.
         */
        private val OBSOLETE = listOf(
            "target", "target_custom", "ocr_script", "display", "style_custom", "box_color", "text_color",
            "box_opacity", "system_prompt", "screen_context", "slang",
        )

        @Volatile
        private var cleaned = false

        fun prefs(context: Context): SharedPreferences {
            Quota.attach(context)
            val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            if (!cleaned) {
                cleaned = true
                if (OBSOLETE.any(p::contains)) p.edit().apply { OBSOLETE.forEach(::remove) }.apply()
            }
            return p
        }

        private fun keyOf(provider: String, field: String) = "${provider}_$field"

        fun load(context: Context): TranslateSettings {
            val p = prefs(context)
            return TranslateSettings(providerConfig(p, Providers.byId(p.getString(KEY_PROVIDER, null))))
        }

        /** What is saved for [preset], its defaults where nothing is. */
        fun providerConfig(p: SharedPreferences, preset: ProviderPreset): ProviderConfig = ProviderConfig(
            preset = preset,
            apiKey = p.getString(keyOf(preset.id, "key"), "").orEmpty(),
            model = p.getString(keyOf(preset.id, "model"), null)?.takeIf { it.isNotBlank() } ?: preset.model,
            url = p.getString(keyOf(preset.id, "url"), null)?.takeIf { it.isNotBlank() } ?: preset.url,
            headers = p.getString(KEY_CUSTOM_HEADERS, null) ?: Providers.CUSTOM_HEADERS,
            bodyTemplate = p.getString(KEY_CUSTOM_BODY, null) ?: Providers.CUSTOM_BODY,
            responsePath = p.getString(KEY_CUSTOM_PATH, null) ?: Providers.CUSTOM_PATH,
        )

        fun setProvider(context: Context, id: String) = prefs(context).edit().putString(KEY_PROVIDER, id).apply()
        fun setKey(context: Context, id: String, value: String) = prefs(context).edit().putString(keyOf(id, "key"), value).apply()
        fun setModel(context: Context, id: String, value: String) = prefs(context).edit().putString(keyOf(id, "model"), value).apply()
        fun setUrl(context: Context, id: String, value: String) = prefs(context).edit().putString(keyOf(id, "url"), value).apply()
        fun setCustomHeaders(context: Context, value: String) = prefs(context).edit().putString(KEY_CUSTOM_HEADERS, value).apply()
        fun setCustomBody(context: Context, value: String) = prefs(context).edit().putString(KEY_CUSTOM_BODY, value).apply()
        fun setCustomPath(context: Context, value: String) = prefs(context).edit().putString(KEY_CUSTOM_PATH, value).apply()

        /** "Dịch câu": the user's note about the situation ([TextTranslate.prompt]), kept between uses. */
        fun textContext(context: Context): String = prefs(context).getString(KEY_TEXT_CONTEXT, "").orEmpty()
        fun setTextContext(context: Context, value: String) = prefs(context).edit().putString(KEY_TEXT_CONTEXT, value).apply()
        /** "Dịch câu": which situation is picked, an index of [TextTranslate.CONTEXTS] (the first unless changed). */
        fun textContextChoice(context: Context): Int {
            val p = prefs(context)
            val choice = if (p.contains(KEY_TEXT_SITUATION)) {
                p.getInt(KEY_TEXT_SITUATION, 0)
            } else {
                // Saved before Douyin came second (Taobao, Chat, Douyin, Tuỳ chọn): the same situation in today's order.
                when (val old = p.getInt(KEY_TEXT_CONTEXT_CHOICE, 0)) {
                    1 -> 2
                    2 -> 1
                    else -> old
                }
            }
            return choice.coerceIn(0, TextTranslate.CONTEXTS.lastIndex)
        }
        fun setTextContextChoice(context: Context, value: Int) =
            prefs(context).edit().putInt(KEY_TEXT_SITUATION, value).remove(KEY_TEXT_CONTEXT_CHOICE).apply()
        /** "Dịch câu": the language chosen to translate into (one of [TextTranslate.TARGETS]). */
        fun textTarget(context: Context): Language = TextTranslate.targetByCode(prefs(context).getString(KEY_TEXT_TARGET, null))
        fun setTextTarget(context: Context, code: String) = prefs(context).edit().putString(KEY_TEXT_TARGET, code).apply()

        /** Ready to call: a URL, and a key for the built-in providers. */
        fun configured(config: ProviderConfig): Boolean =
            config.url.isNotBlank() && (config.format == ApiFormat.CUSTOM || config.apiKey.isNotBlank())
    }
}

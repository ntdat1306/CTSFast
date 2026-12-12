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
        /** The user's contexts ([TranslateContexts]), a JSON array of strings. */
        private const val KEY_CONTEXTS = "text_contexts"
        /** The context picked in the sheet, as written; none when empty or no longer in the list. */
        private const val KEY_CONTEXT_PICKED = "text_context_picked"
        /** Opening the sheet shows the last text and translation again (on) or starts empty (off). */
        private const val KEY_REMEMBER_TEXT = "text_remember"
        /**
         * Before 1.36 the sheet offered set situations and "Tuỳ chọn", the user's own words
         * ([OLD_CUSTOM]). Those words become the first context; the rest is dropped.
         */
        private const val OLD_CUSTOM = "text_context"
        private const val OLD_SITUATION = "text_situation"
        private const val OLD_SITUATION_FIRST = "text_context_choice"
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

        /** "Dịch câu": the user's contexts, in the order they were added. */
        fun contexts(context: Context): List<String> {
            val p = prefs(context)
            if (!p.contains(KEY_CONTEXTS)) {
                // First time since 1.36: the words typed for "Tuỳ chọn", if any, are kept as a context,
                // and stay picked if "Tuỳ chọn" was.
                val old = TranslateContexts.clean(p.getString(OLD_CUSTOM, null).orEmpty())
                val list = TranslateContexts.add(emptyList(), old)
                val wasCustom = p.getInt(OLD_SITUATION, -1) == 3 || (!p.contains(OLD_SITUATION) && p.getInt(OLD_SITUATION_FIRST, -1) == 3)
                p.edit()
                    .putString(KEY_CONTEXTS, TranslateContexts.toJson(list))
                    .putString(KEY_CONTEXT_PICKED, if (wasCustom && list.isNotEmpty()) list[0] else "")
                    .remove(OLD_CUSTOM).remove(OLD_SITUATION).remove(OLD_SITUATION_FIRST)
                    .apply()
                return list
            }
            return TranslateContexts.fromJson(p.getString(KEY_CONTEXTS, null))
        }

        /** Keeps [list]; the context picked goes when it is no longer in it. */
        fun setContexts(context: Context, list: List<String>) {
            val p = prefs(context)
            p.edit().putString(KEY_CONTEXTS, TranslateContexts.toJson(list)).apply {
                if (p.getString(KEY_CONTEXT_PICKED, "").orEmpty() !in list) putString(KEY_CONTEXT_PICKED, "")
            }.apply()
        }

        /** The context picked in the sheet, or "" for none. */
        fun pickedContext(context: Context): String {
            val picked = prefs(context).getString(KEY_CONTEXT_PICKED, "").orEmpty()
            return if (picked in contexts(context)) picked else ""
        }

        fun setPickedContext(context: Context, value: String) = prefs(context).edit().putString(KEY_CONTEXT_PICKED, value).apply()
        /** "Dịch câu": the language chosen to translate into (one of [TextTranslate.TARGETS]). */
        fun textTarget(context: Context): Language = TextTranslate.targetByCode(prefs(context).getString(KEY_TEXT_TARGET, null))
        fun setTextTarget(context: Context, code: String) = prefs(context).edit().putString(KEY_TEXT_TARGET, code).apply()
        /** "Ghi nhớ câu cần dịch": on by default, as the sheet always did. */
        fun remembersText(context: Context): Boolean = prefs(context).getBoolean(KEY_REMEMBER_TEXT, true)
        fun setRemembersText(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_REMEMBER_TEXT, on).apply()

        /** Ready to call: a URL, and a key for the built-in providers. */
        fun configured(config: ProviderConfig): Boolean =
            config.url.isNotBlank() && (config.format == ApiFormat.CUSTOM || config.apiKey.isNotBlank())
    }
}

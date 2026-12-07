// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.content.Context
import android.content.SharedPreferences

/**
 * "Cấu hình dịch AI", kept in its own prefs file (API keys stay out of the main config, and the app
 * has backups off). Every provider keeps its own key, model and URL, so switching back and forth
 * loses nothing.
 */
data class TranslateSettings(
    val provider: ProviderConfig,
    val target: Language,
    val ocrScript: Int,
    /**
     * The system prompt's template as it is sent, with {{language}} for the target: the user's
     * instructions ([TranslateEngine.DEFAULT_PROMPT] unless rewritten), then the slang rules while
     * "Dịch tiếng lóng" is on.
     */
    val prompt: String = TranslateEngine.DEFAULT_PROMPT,
) {
    companion object {
        private const val FILE = "translate"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_TARGET = "target"
        private const val KEY_TARGET_CUSTOM = "target_custom"
        /** [KEY_TARGET] value for a language (or a request) the user typed: [KEY_TARGET_CUSTOM]. */
        const val TARGET_CUSTOM = "custom"
        private const val KEY_OCR_SCRIPT = "ocr_script"
        private const val KEY_DISPLAY = "display"
        private const val KEY_STYLE_CUSTOM = "style_custom"
        private const val KEY_BOX_COLOR = "box_color"
        private const val KEY_TEXT_COLOR = "text_color"
        private const val KEY_BOX_OPACITY = "box_opacity"
        private const val KEY_CUSTOM_HEADERS = "custom_headers"
        private const val KEY_CUSTOM_BODY = "custom_body"
        private const val KEY_CUSTOM_PATH = "custom_path"
        private const val KEY_PROMPT = "system_prompt"
        private const val KEY_SLANG = "slang"
        private const val KEY_TEXT_CONTEXT = "text_context"
        /** The situation picked as an index in the first order (1.29 and 1.30), read once and moved to [KEY_TEXT_SITUATION]. */
        private const val KEY_TEXT_CONTEXT_CHOICE = "text_context_choice"
        /** The situation picked: an index of [TextTranslate.CONTEXTS] as they are ordered now. */
        private const val KEY_TEXT_SITUATION = "text_situation"
        private const val KEY_TEXT_TARGET = "text_target"
        private const val KEY_SCREEN_CONTEXT = "screen_context"

        const val SCRIPT_LATIN = 0
        const val SCRIPT_CHINESE = 1
        // 2 and 3 were Japanese and Korean, since removed: a saved one loads as SCRIPT_AUTO.
        /** Both Latin and Chinese. */
        const val SCRIPT_AUTO = 4

        fun prefs(context: Context): SharedPreferences {
            Quota.attach(context)
            return context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        }

        private fun keyOf(provider: String, field: String) = "${provider}_$field"

        fun load(context: Context): TranslateSettings {
            val p = prefs(context)
            return TranslateSettings(
                provider = providerConfig(p, Providers.byId(p.getString(KEY_PROVIDER, null))),
                target = target(p),
                ocrScript = p.getInt(KEY_OCR_SCRIPT, SCRIPT_AUTO).takeIf { it == SCRIPT_LATIN || it == SCRIPT_CHINESE || it == SCRIPT_AUTO } ?: SCRIPT_AUTO,
                prompt = TranslateEngine.withSlang(prompt(context), slang(context)),
            )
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

        /** The system prompt's template the user wrote, or the default when there is none (or it is blank). */
        fun prompt(context: Context): String =
            prefs(context).getString(KEY_PROMPT, null)?.takeIf { it.isNotBlank() } ?: TranslateEngine.DEFAULT_PROMPT

        /** Saves the template; the default itself (or nothing) is saved as no template, so later defaults apply. */
        fun setPrompt(context: Context, value: String) = prefs(context).edit().apply {
            if (value.isBlank() || value == TranslateEngine.DEFAULT_PROMPT) remove(KEY_PROMPT) else putString(KEY_PROMPT, value)
        }.apply()
        /** "Dịch tiếng lóng": slang and platform jargon translated by their meaning ([TranslateEngine.SLANG_RULES]). On unless turned off. */
        fun slang(context: Context): Boolean = prefs(context).getBoolean(KEY_SLANG, true)
        fun setSlang(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_SLANG, value).apply()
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
        /** "Dịch AI": the user's note about what is on the screen ([TranslateEngine.withNote]), kept between uses. */
        fun screenContext(context: Context): String = prefs(context).getString(KEY_SCREEN_CONTEXT, "").orEmpty()
        fun setScreenContext(context: Context, value: String) = prefs(context).edit().putString(KEY_SCREEN_CONTEXT, value).apply()

        fun textTarget(context: Context): Language = TextTranslate.targetByCode(prefs(context).getString(KEY_TEXT_TARGET, null))
        fun setTextTarget(context: Context, code: String) = prefs(context).edit().putString(KEY_TEXT_TARGET, code).apply()
        fun setTarget(context: Context, code: String) = prefs(context).edit().putString(KEY_TARGET, code).apply()
        fun setTargetCustom(context: Context, text: String) = prefs(context).edit().putString(KEY_TARGET_CUSTOM, text).apply()
        fun targetCustom(context: Context): String = prefs(context).getString(KEY_TARGET_CUSTOM, "").orEmpty()

        /**
         * The language to translate into. A typed one goes into the prompt as written (a language,
         * or a language with a wish: "tiếng Việt, văn phong trang trọng"); empty, the default.
         */
        private fun target(p: SharedPreferences): Language {
            val code = p.getString(KEY_TARGET, null)
            if (code == TARGET_CUSTOM) {
                val typed = p.getString(KEY_TARGET_CUSTOM, null)?.trim().orEmpty()
                // Its own cache key per text: a new wish must not reuse translations made for another.
                return if (typed.isEmpty()) Languages.DEFAULT else Language("$TARGET_CUSTOM:$typed", typed, typed)
            }
            return Languages.byCode(code)
        }
        fun setOcrScript(context: Context, value: Int) = prefs(context).edit().putInt(KEY_OCR_SCRIPT, value).apply()

        /** How the translation shows: see [OverlayStyle]. */
        fun overlayStyle(context: Context): OverlayStyle {
            val p = prefs(context)
            return OverlayStyle(
                display = p.getInt(KEY_DISPLAY, OverlayStyle.DISPLAY_COVER).coerceIn(OverlayStyle.DISPLAY_COVER, OverlayStyle.DISPLAY_SELECT),
                custom = p.getBoolean(KEY_STYLE_CUSTOM, false),
                box = p.getInt(KEY_BOX_COLOR, OverlayStyle.PRESETS[0].box),
                text = p.getInt(KEY_TEXT_COLOR, OverlayStyle.PRESETS[0].text),
                opacity = p.getInt(KEY_BOX_OPACITY, 100).coerceIn(OverlayStyle.MIN_OPACITY, 100),
            )
        }
        fun setDisplay(context: Context, value: Int) = prefs(context).edit().putInt(KEY_DISPLAY, value).apply()
        fun setStyleCustom(context: Context, value: Boolean) = prefs(context).edit().putBoolean(KEY_STYLE_CUSTOM, value).apply()
        fun setBoxColor(context: Context, value: Int) = prefs(context).edit().putInt(KEY_BOX_COLOR, value).apply()
        fun setTextColor(context: Context, value: Int) = prefs(context).edit().putInt(KEY_TEXT_COLOR, value).apply()
        fun setBoxOpacity(context: Context, value: Int) = prefs(context).edit().putInt(KEY_BOX_OPACITY, value).apply()

        /** Ready to call: a URL, and a key for the built-in providers. */
        fun configured(config: ProviderConfig): Boolean =
            config.url.isNotBlank() && (config.format == ApiFormat.CUSTOM || config.apiKey.isNotBlank())
    }
}

/**
 * How the translation is shown. [display]: covering each piece of text with its translation, or
 * only outlining the pieces, a tap showing the translation in a card. Colours: the ones sampled
 * from the screen (the translation blends in), or [box] and [text] chosen by the user (it stands
 * out); [box] is also the outline's colour.
 */
data class OverlayStyle(
    val display: Int = DISPLAY_COVER,
    val custom: Boolean = false,
    val box: Int = PRESETS[0].box,
    val text: Int = PRESETS[0].text,
    /** The box's opacity in percent ([MIN_OPACITY]..100). */
    val opacity: Int = 100,
) {
    /** Nothing is translated until the user chooses: "Tự chọn" and "Khoanh vùng". */
    val choosing: Boolean get() = display == DISPLAY_SELECT || display == DISPLAY_REGION

    /** [box] with [opacity] applied. */
    val boxWithAlpha: Int get() = (box and 0x00FFFFFF) or ((opacity * 255 / 100) shl 24)

    data class Preset(val name: String, val box: Int, val text: Int)

    companion object {
        const val DISPLAY_COVER = 0
        /** Nothing translated at first: the user draws a region, then "Dịch" (the old outline mode's id). */
        const val DISPLAY_REGION = 1
        /** Nothing translated at first: the user picks words like selecting text, then "Dịch". */
        const val DISPLAY_SELECT = 2
        const val MIN_OPACITY = 40

        val PRESETS = listOf(
            Preset("Vàng", 0xFFFFE14D.toInt(), 0xFF12141A.toInt()),
            Preset("Đen chữ vàng", 0xFF12141A.toInt(), 0xFFFFD54A.toInt()),
            Preset("Xanh dương", 0xFF2F45D1.toInt(), 0xFFFFFFFF.toInt()),
            Preset("Xanh lá", 0xFF1E8E3E.toInt(), 0xFFFFFFFF.toInt()),
            Preset("Hồng", 0xFFE0457B.toInt(), 0xFFFFFFFF.toInt()),
            Preset("Trắng", 0xFFFFFFFF.toInt(), 0xFF12141A.toInt()),
        )

        /** The colours offered one by one for the box and the text. */
        val SWATCHES = listOf(
            0xFFFFFFFF, 0xFF12141A, 0xFFFFE14D, 0xFFFFD54A, 0xFFFF9F1C, 0xFFE53935,
            0xFFE0457B, 0xFF8E44E0, 0xFF2F45D1, 0xFF00A3C4, 0xFF1E8E3E, 0xFF7CFC9A,
        ).map { it.toInt() }
    }
}

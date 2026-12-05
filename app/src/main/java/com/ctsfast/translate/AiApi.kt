// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.json.JSONArray
import org.json.JSONObject

/**
 * How a provider's HTTP API is shaped. Most providers speak OpenAI's chat completions; Gemini and
 * Claude have their own; [CUSTOM] is a request the user writes as a template.
 */
enum class ApiFormat { OPENAI, GEMINI, ANTHROPIC, CUSTOM }

/** A provider the "Dịch AI" page offers, with the defaults it fills in. */
data class ProviderPreset(
    val id: String,
    val label: String,
    val format: ApiFormat,
    val url: String,
    val model: String,
    /** Where to get a key, shown under the key field. */
    val keyPage: String? = null,
    /** Some models (OpenAI's reasoning ones) refuse any temperature but the default: not sent. */
    val sendTemperature: Boolean = true,
)

object Providers {
    val DEEPSEEK = ProviderPreset(
        "deepseek", "DeepSeek", ApiFormat.OPENAI,
        "https://api.deepseek.com/chat/completions", "deepseek-chat", "platform.deepseek.com/api_keys",
    )
    val OPENAI = ProviderPreset(
        "openai", "OpenAI", ApiFormat.OPENAI,
        "https://api.openai.com/v1/chat/completions", "gpt-4o-mini", "platform.openai.com/api-keys",
        sendTemperature = false,
    )
    val GEMINI = ProviderPreset(
        "gemini", "Gemini", ApiFormat.GEMINI,
        // Google's alias for its newest Flash-Lite: fast, cheap, and never retired the way a numbered
        // model is (gemini-2.5-flash was closed to new keys in 2026, answering 404).
        "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", "gemini-flash-lite-latest",
        "aistudio.google.com/apikey",
    )
    val CLAUDE = ProviderPreset(
        "claude", "Claude", ApiFormat.ANTHROPIC,
        "https://api.anthropic.com/v1/messages", "claude-haiku-5-5", "console.anthropic.com/settings/keys",
    )
    val OPENROUTER = ProviderPreset(
        "openrouter", "OpenRouter", ApiFormat.OPENAI,
        "https://openrouter.ai/api/v1/chat/completions", "deepseek/deepseek-chat", "openrouter.ai/keys",
    )
    val GROQ = ProviderPreset(
        "groq", "Groq", ApiFormat.OPENAI,
        "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile", "console.groq.com/keys",
    )
    /** Any other API: the user writes the URL, headers, body and where the answer is in the reply. */
    val CUSTOM = ProviderPreset("custom", "Tuỳ chỉnh", ApiFormat.CUSTOM, "", "")

    val ALL = listOf(DEEPSEEK, OPENAI, GEMINI, CLAUDE, OPENROUTER, GROQ, CUSTOM)
    val DEFAULT = DEEPSEEK

    fun byId(id: String?): ProviderPreset = ALL.firstOrNull { it.id == id } ?: DEFAULT

    /** [CUSTOM]'s starting template: an OpenAI-style request, so a compatible server only needs its URL. */
    const val CUSTOM_HEADERS = "Authorization: Bearer {{api_key}}"
    const val CUSTOM_BODY = """{
  "model": {{model}},
  "messages": [
    {"role": "system", "content": {{system}}},
    {"role": "user", "content": {{prompt}}}
  ],
  "temperature": 0.2
}"""
    const val CUSTOM_PATH = "choices[0].message.content"

    /** Ready-made requests for "Tuỳ chỉnh", one per common API shape. */
    val CUSTOM_TEMPLATES = listOf(
        CustomTemplate(
            "OpenAI / tương thích",
            "https://api.openai.com/v1/chat/completions",
            CUSTOM_HEADERS,
            CUSTOM_BODY,
            CUSTOM_PATH,
        ),
        CustomTemplate(
            "Gemini",
            "https://generativelanguage.googleapis.com/v1beta/models/{{model}}:generateContent",
            "x-goog-api-key: {{api_key}}",
            """{
  "systemInstruction": {"parts": [{"text": {{system}}}]},
  "contents": [{"role": "user", "parts": [{"text": {{prompt}}}]}],
  "generationConfig": {"temperature": 0.2, "responseMimeType": "application/json"}
}""",
            "candidates[0].content.parts[0].text",
        ),
        CustomTemplate(
            "Claude",
            "https://api.anthropic.com/v1/messages",
            "x-api-key: {{api_key}}\nanthropic-version: 2023-06-01",
            """{
  "model": {{model}},
  "max_tokens": 8192,
  "system": {{system}},
  "messages": [{"role": "user", "content": {{prompt}}}]
}""",
            "content[0].text",
        ),
        CustomTemplate(
            "Ollama",
            "http://192.168.1.10:11434/api/chat",
            "",
            """{
  "model": {{model}},
  "stream": false,
  "messages": [
    {"role": "system", "content": {{system}}},
    {"role": "user", "content": {{prompt}}}
  ],
  "options": {"temperature": 0.2}
}""",
            "message.content",
        ),
    )
}

/** A ready-made request for the "Tuỳ chỉnh" provider: its URL, headers, body and reply path. */
data class CustomTemplate(val name: String, val url: String, val headers: String, val body: String, val path: String)

/** Everything needed to call one provider: its preset and what the user filled in. */
data class ProviderConfig(
    val preset: ProviderPreset,
    val apiKey: String,
    val model: String,
    val url: String,
    /** [ApiFormat.CUSTOM] only: one "Name: value" header per line. */
    val headers: String = "",
    /** [ApiFormat.CUSTOM] only: the JSON body with {{model}}, {{system}}, {{prompt}}, {{api_key}}. */
    val bodyTemplate: String = "",
    /** [ApiFormat.CUSTOM] only: where the model's text is in the reply, e.g. `choices[0].message.content`. */
    val responsePath: String = "",
) {
    val format: ApiFormat get() = preset.format
}

class ApiRequest(val url: String, val headers: Map<String, String>, val body: String)

/** Builds requests and reads replies for every [ApiFormat]. Pure JSON work, no I/O. */
object AiApi {
    private const val TEMPERATURE = 0.2
    private const val MAX_OUTPUT_TOKENS = 16384

    /**
     * The request for [config]. [thinking]: for Gemini, ask the model to think as little as it can
     * ([geminiThinking]); false sends no such setting (the retry when a model refuses it).
     */
    fun build(config: ProviderConfig, system: String, prompt: String, thinking: Boolean = true): ApiRequest {
        val key = config.apiKey.trim()
        val model = config.model.trim()
        val url = config.url.trim()
        return when (config.format) {
            ApiFormat.OPENAI -> {
                val body = JSONObject()
                    .put("model", model)
                    .put(
                        "messages",
                        JSONArray()
                            .put(JSONObject().put("role", "system").put("content", system))
                            .put(JSONObject().put("role", "user").put("content", prompt)),
                    )
                    .put("stream", false)
                if (config.preset.sendTemperature) body.put("temperature", TEMPERATURE)
                val headers = buildMap {
                    put("Content-Type", "application/json")
                    if (key.isNotEmpty()) put("Authorization", "Bearer $key")
                }
                ApiRequest(url, headers, body.toString())
            }
            ApiFormat.GEMINI -> {
                val generation = JSONObject().put("temperature", TEMPERATURE)
                if (thinking) geminiThinking(model)?.let { generation.put("thinkingConfig", it) }
                // JSON mode with the reply's shape: Gemini then always answers a well-formed array of
                // strings (without it, Flash-Lite now and then wrapped or escaped its answer). Room
                // enough for a long screen's translation.
                generation
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", JSONObject().put("type", "ARRAY").put("items", JSONObject().put("type", "STRING")))
                    .put("maxOutputTokens", MAX_OUTPUT_TOKENS)
                val body = JSONObject()
                    .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                    .put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt))),
                        ),
                    )
                    .put("generationConfig", generation)
                ApiRequest(
                    url.replace("{model}", model),
                    mapOf("Content-Type" to "application/json", "x-goog-api-key" to key),
                    body.toString(),
                )
            }
            ApiFormat.ANTHROPIC -> {
                val body = JSONObject()
                    .put("model", model)
                    .put("max_tokens", 8192)
                    .put("system", system)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                    .put("temperature", TEMPERATURE)
                ApiRequest(
                    url,
                    mapOf("Content-Type" to "application/json", "x-api-key" to key, "anthropic-version" to "2023-06-01"),
                    body.toString(),
                )
            }
            ApiFormat.CUSTOM -> {
                fun plain(s: String) = s.replace("{{api_key}}", key).replace("{{model}}", model)
                val headers = LinkedHashMap<String, String>()
                headers["Content-Type"] = "application/json"
                for (line in config.headers.lines()) {
                    val colon = line.indexOf(':')
                    if (colon <= 0) continue
                    val name = line.substring(0, colon).trim()
                    if (name.isNotEmpty()) headers[name] = plain(line.substring(colon + 1).trim())
                }
                ApiRequest(plain(url), headers, renderTemplate(config.bodyTemplate, key, model, system, prompt))
            }
        }
    }

    /**
     * How to keep a Gemini model from "thinking" before it answers, which only adds seconds to a
     * translation (gemini-3.5-flash: 5.5 s with its default thinking, 1.3 s at minimal). Each
     * generation takes its own setting and refuses the other's (HTTP 400): a budget of 0 for 2.5
     * Flash, the "minimal" level for 3 and later Flash models and the "-latest" aliases. Pro models
     * cannot stop thinking: nothing is sent.
     */
    fun geminiThinking(model: String): JSONObject? {
        val m = model.lowercase()
        if (!m.contains("flash")) return null
        return if (m.startsWith("gemini-2.")) JSONObject().put("thinkingBudget", 0) else JSONObject().put("thinkingLevel", "minimal")
    }

    /**
     * The custom body: each placeholder becomes a JSON string literal (quotes included), so the
     * template stays valid JSON whatever the screen text holds (quotes, line breaks, emoji).
     */
    fun renderTemplate(template: String, key: String, model: String, system: String, prompt: String): String =
        template
            .replace("{{api_key}}", JSONObject.quote(key))
            .replace("{{model}}", JSONObject.quote(model))
            .replace("{{system}}", JSONObject.quote(system))
            .replace("{{prompt}}", JSONObject.quote(prompt))

    /** The model's text in a successful reply. Throws [IllegalArgumentException] if it is not there. */
    fun extractText(config: ProviderConfig, response: String): String {
        val root = try {
            JSONObject(response)
        } catch (e: Exception) {
            throw IllegalArgumentException("Phản hồi không phải JSON")
        }
        return when (config.format) {
            ApiFormat.OPENAI -> root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.let { message ->
                // Some servers give the content as parts, like Anthropic's.
                message.optJSONArray("content")?.let { joinTextParts(it) } ?: message.optString("content", null)
            }
            ApiFormat.GEMINI -> root.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")
                ?.optJSONArray("parts")?.let { joinTextParts(it) }
            ApiFormat.ANTHROPIC -> root.optJSONArray("content")?.let { joinTextParts(it) }
            ApiFormat.CUSTOM -> valueAt(root, config.responsePath)?.let { if (it is String) it else it.toString() }
        }?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("Không thấy nội dung trả lời trong phản hồi")
    }

    /** The "text" of every part (Gemini parts, Claude content blocks), skipping thoughts. */
    private fun joinTextParts(parts: JSONArray): String? {
        val out = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            if (part.has("type") && part.optString("type") != "text") continue
            out.append(part.optString("text", ""))
        }
        return out.toString().takeIf { it.isNotEmpty() }
    }

    /**
     * The value at [path] in [root]: keys and indexes, written `choices[0].message.content` or
     * `choices.0.message.content`. Null if any step is missing.
     */
    fun valueAt(root: Any, path: String): Any? {
        val steps = path.trim().replace("[", ".").replace("]", "").split('.').filter { it.isNotEmpty() }
        var node: Any? = root
        for (step in steps) {
            node = when (node) {
                is JSONObject -> node.opt(step)
                is JSONArray -> step.toIntOrNull()?.let { node.opt(it) }
                else -> null
            }
            if (node == null || node == JSONObject.NULL) return null
        }
        return node
    }

    /** A provider's own explanation in an error reply (`error.message`, `message`, ...), or null. */
    fun errorMessage(body: String?): String? {
        if (body.isNullOrBlank()) return null
        return try {
            val root = JSONObject(body)
            val error = root.opt("error")
            when {
                error is JSONObject -> error.optString("message").ifBlank { null }
                error is String -> error.ifBlank { null }
                else -> root.optString("message").ifBlank { null } ?: root.optString("detail").ifBlank { null }
            }
        } catch (e: Exception) {
            body.trim().take(200).ifBlank { null }
        }
    }
}

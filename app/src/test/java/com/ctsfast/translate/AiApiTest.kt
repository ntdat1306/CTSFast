// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiApiTest {
    private fun config(preset: ProviderPreset, key: String = "sk-test", model: String = preset.model) =
        ProviderConfig(preset, key, model, preset.url)

    @Test
    fun openAiRequest() {
        val r = AiApi.build(config(Providers.DEEPSEEK), "sys", "[\"Hi\"]")
        assertEquals("https://api.deepseek.com/chat/completions", r.url)
        assertEquals("Bearer sk-test", r.headers["Authorization"])
        val body = JSONObject(r.body)
        assertEquals("deepseek-chat", body.getString("model"))
        val messages = body.getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("[\"Hi\"]", messages.getJSONObject(1).getString("content"))
        assertTrue(body.has("temperature"))
    }

    @Test
    fun openAiPresetSendsNoTemperature() {
        val body = JSONObject(AiApi.build(config(Providers.OPENAI), "s", "p").body)
        assertFalse(body.has("temperature"))
    }

    @Test
    fun geminiRequestPutsModelInUrlAndKeyInHeader() {
        val r = AiApi.build(config(Providers.GEMINI, key = "AIza"), "sys", "p")
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent", r.url)
        assertEquals("AIza", r.headers["x-goog-api-key"])
        val body = JSONObject(r.body)
        assertEquals("sys", body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals("minimal", body.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertEquals("application/json", body.getJSONObject("generationConfig").getString("responseMimeType"))
        assertEquals("ARRAY", body.getJSONObject("generationConfig").getJSONObject("responseSchema").getString("type"))
    }

    @Test
    fun geminiThinkingFollowsTheModelGeneration() {
        assertEquals(0, AiApi.geminiThinking("gemini-2.5-flash")!!.getInt("thinkingBudget"))
        assertEquals(0, AiApi.geminiThinking("gemini-2.5-flash-lite")!!.getInt("thinkingBudget"))
        assertEquals("minimal", AiApi.geminiThinking("gemini-3.5-flash")!!.getString("thinkingLevel"))
        assertEquals("minimal", AiApi.geminiThinking("gemini-flash-latest")!!.getString("thinkingLevel"))
        assertNull(AiApi.geminiThinking("gemini-2.5-pro"))
        assertNull(AiApi.geminiThinking("gemini-3.1-pro-preview"))
        // Retry without it.
        val body = JSONObject(AiApi.build(config(Providers.GEMINI), "s", "p", thinking = false).body)
        assertFalse(body.getJSONObject("generationConfig").has("thinkingConfig"))
    }

    @Test
    fun anthropicRequest() {
        val r = AiApi.build(config(Providers.CLAUDE, key = "ak"), "sys", "p")
        assertEquals("ak", r.headers["x-api-key"])
        assertEquals("2023-06-01", r.headers["anthropic-version"])
        val body = JSONObject(r.body)
        assertEquals("sys", body.getString("system"))
        assertTrue(body.getInt("max_tokens") > 0)
    }

    @Test
    fun customTemplateQuotesEveryPlaceholder() {
        val c = ProviderConfig(
            Providers.CUSTOM, "k1", "m1", "http://10.0.2.2:8787/{{model}}/chat?key={{api_key}}",
            headers = "Authorization: Bearer {{api_key}}\nX-Extra: yes\nbroken line",
            bodyTemplate = Providers.CUSTOM_BODY, responsePath = Providers.CUSTOM_PATH,
        )
        val tricky = "[\"He said \\\"hi\\\"\\nnext line\"]"
        val r = AiApi.build(c, "line1\nline2 \"q\"", tricky)
        assertEquals("http://10.0.2.2:8787/m1/chat?key=k1", r.url)
        assertEquals("Bearer k1", r.headers["Authorization"])
        assertEquals("yes", r.headers["X-Extra"])
        // Still valid JSON, the values round-trip exactly.
        val body = JSONObject(r.body)
        assertEquals("m1", body.getString("model"))
        assertEquals("line1\nline2 \"q\"", body.getJSONArray("messages").getJSONObject(0).getString("content"))
        assertEquals(tricky, body.getJSONArray("messages").getJSONObject(1).getString("content"))
    }

    @Test
    fun everyCustomTemplateGivesValidJson() {
        for (t in Providers.CUSTOM_TEMPLATES) {
            val c = ProviderConfig(Providers.CUSTOM, "k\"1", "m1", t.url, headers = t.headers, bodyTemplate = t.body, responsePath = t.path)
            val r = AiApi.build(c, "sys \"quoted\"\nline", "[\"a\\\"b\"]")
            JSONObject(r.body) // throws if the template does not give valid JSON
            assertTrue(t.name, !r.url.contains("{{"))
            assertTrue(t.name, r.headers.values.none { it.contains("{{") })
        }
    }

    @Test
    fun extractsTextFromEachFormat() {
        assertEquals(
            "[\"Xin chào\"]",
            AiApi.extractText(config(Providers.DEEPSEEK), """{"choices":[{"message":{"role":"assistant","content":"[\"Xin chào\"]"}}]}"""),
        )
        assertEquals(
            "ab",
            AiApi.extractText(
                config(Providers.GEMINI),
                """{"candidates":[{"content":{"parts":[{"text":"x","thought":true},{"text":"a"},{"text":"b"}]}}]}""",
            ),
        )
        assertEquals(
            "hello",
            AiApi.extractText(config(Providers.CLAUDE), """{"content":[{"type":"text","text":"hello"}]}"""),
        )
        val custom = ProviderConfig(Providers.CUSTOM, "", "", "u", responsePath = "data.items[1].out")
        assertEquals("two", AiApi.extractText(custom, """{"data":{"items":[{"out":"one"},{"out":"two"}]}}"""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun missingContentThrows() {
        AiApi.extractText(config(Providers.DEEPSEEK), """{"choices":[]}""")
    }

    @Test
    fun valuePathAcceptsBothNotations() {
        val root = JSONObject("""{"a":[{"b":{"c":"x"}}]}""")
        assertEquals("x", AiApi.valueAt(root, "a[0].b.c"))
        assertEquals("x", AiApi.valueAt(root, "a.0.b.c"))
        assertNull(AiApi.valueAt(root, "a[3].b"))
    }

    @Test
    fun errorMessages() {
        assertEquals(
            "Insufficient Balance",
            AiApi.errorMessage("""{"error":{"message":"Insufficient Balance","type":"x"}}"""),
        )
        assertEquals("bad", AiApi.errorMessage("""{"error":"bad"}"""))
        assertEquals("nope", AiApi.errorMessage("""{"message":"nope"}"""))
        assertEquals("<html>Bad Gateway</html>", AiApi.errorMessage("<html>Bad Gateway</html>"))
        assertNull(AiApi.errorMessage(""))
    }
}

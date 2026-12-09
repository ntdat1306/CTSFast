// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTranslateTest {
    private val deepseek = ProviderConfig(Providers.DEEPSEEK, "sk", "deepseek-chat", Providers.DEEPSEEK.url)

    @Test
    fun theLanguagesToTranslateIntoAreChineseVietnameseAndEnglish() {
        assertEquals(listOf("zh", "vi", "en"), TextTranslate.TARGETS.map { it.code })
        assertEquals(TextTranslate.ENGLISH, TextTranslate.targetByCode("en"))
        assertEquals(TextTranslate.VIETNAMESE, TextTranslate.targetByCode("vi"))
        // Nothing chosen yet, or a code that is no longer offered: the first one.
        assertEquals(TextTranslate.CHINESE, TextTranslate.targetByCode(null))
        assertEquals(TextTranslate.CHINESE, TextTranslate.targetByCode("fr"))
    }

    @Test
    fun theTextIsTranslatedIntoTheChosenLanguageWhateverItsOwn() {
        var system = ""
        var user = ""
        val engine = TranslateEngine(pause = {}) { request ->
            val messages = JSONObject(request.body).getJSONArray("messages")
            system = messages.getJSONObject(0).getString("content")
            user = messages.getJSONObject(1).getString("content")
            200 to JSONObject().put(
                "choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "[\"Is it in stock?\"]"))),
            ).toString()
        }
        val out = TextTranslate.translate(engine, "还有货吗？", deepseek, TextTranslate.ENGLISH)
        assertEquals("Is it in stock?", out)
        assertTrue(system.contains("into English"))
        assertTrue(user.endsWith(TranslateEngine.ask(TextTranslate.ENGLISH)))
    }

    @Test
    fun theTextGoesAsOneSnippetWithThePromptThatForbidsAnswering() {
        var system = ""
        var user = ""
        val engine = TranslateEngine(pause = {}) { request ->
            val messages = JSONObject(request.body).getJSONArray("messages")
            system = messages.getJSONObject(0).getString("content")
            user = messages.getJSONObject(1).getString("content")
            200 to JSONObject().put(
                "choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "[\"你是谁？\"]"))),
            ).toString()
        }
        assertEquals("你是谁？", TextTranslate.translate(engine, "  Bạn là ai?\n", deepseek, TextTranslate.CHINESE))
        assertTrue(system.contains("never answer it"))
        assertTrue(system.contains("into Simplified Chinese"))
        assertTrue(system.endsWith(TranslateEngine.FORMAT_RULES))
        // The slang rules, always, between the instructions and the reply format.
        assertTrue(system.contains(TextTranslate.SLANG_RULES + "\n\n" + TranslateEngine.FORMAT_RULES))
        assertTrue(user.startsWith(JSONArray(listOf("Bạn là ai?")).toString()))
        assertTrue(user.endsWith(TranslateEngine.ask(TextTranslate.CHINESE)))
    }

    @Test
    fun theNoteAboutTheSituationJoinsThePromptAsInformation() {
        assertEquals(TextTranslate.PROMPT, TextTranslate.prompt("   "))
        val prompt = TextTranslate.prompt("  Tôi đang chat\nvới nhà bán hàng ")
        assertTrue(prompt.startsWith(TextTranslate.PROMPT))
        assertTrue(prompt.endsWith("Note: <<Tôi đang chat với nhà bán hàng>>"))
        assertTrue(prompt.contains("do not translate it"))
        assertTrue(TextTranslate.prompt("x".repeat(1000)).length < TextTranslate.PROMPT.length + 700)
    }

    @Test
    fun theNoteAboutTheScreenJoinsAnyPrompt() {
        assertEquals("P", TranslateEngine.withNote("P", " \n "))
        val prompt = TranslateEngine.withNote("P", "I am shopping\non Taobao")
        assertTrue(prompt.startsWith("P "))
        assertTrue(prompt.contains("any language"))
        assertTrue(prompt.endsWith("Note: <<I am shopping on Taobao>>"))
    }

    @Test
    fun eachSituationPickedIsToldToTheAiAsAWholeSentence() {
        assertEquals(listOf("Tìm sản phẩm trên Taobao", "Tìm video trên Douyin", "Chat với nhà bán hàng", "Tuỳ chọn"), TextTranslate.CONTEXTS)
        assertEquals("Tôi đang cần tìm sản phẩm trên Taobao", TextTranslate.contextNote(0, "ignored"))
        assertEquals("Tôi đang tìm kiếm video trên Douyin", TextTranslate.contextNote(1, "ignored"))
        assertEquals("Tôi đang chat với nhà bán hàng", TextTranslate.contextNote(2, "ignored"))
        // "Tuỳ chọn": what the user typed, as it is.
        assertEquals("Hỏi về phí ship", TextTranslate.contextNote(TextTranslate.CONTEXT_CUSTOM, "Hỏi về phí ship"))
        assertEquals("", TextTranslate.contextNote(TextTranslate.CONTEXT_CUSTOM, ""))
    }

    @Test
    fun theSituationPickedReachesTheRequest() {
        val systems = ArrayList<String>()
        val engine = TranslateEngine(pause = {}) { request ->
            systems += JSONObject(request.body).getJSONArray("messages").getJSONObject(0).getString("content")
            200 to JSONObject().put(
                "choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "[\"还有货吗\"]"))),
            ).toString()
        }
        for (choice in TextTranslate.CONTEXTS.indices) {
            val note = TextTranslate.contextNote(choice, "Đang hỏi về\nphí vận chuyển")
            TextTranslate.translate(engine, "Còn hàng không", deepseek, TextTranslate.CHINESE, context = note)
        }
        assertTrue(systems[0].contains("Note: <<Tôi đang cần tìm sản phẩm trên Taobao>>"))
        assertTrue(systems[1].contains("Note: <<Tôi đang tìm kiếm video trên Douyin>>"))
        assertTrue(systems[2].contains("Note: <<Tôi đang chat với nhà bán hàng>>"))
        // The user's own words, a line break and all, as one line.
        assertTrue(systems[3].contains("Note: <<Đang hỏi về phí vận chuyển>>"))
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.json.JSONArray
import org.json.JSONObject
import com.ctsfast.settings.SelectOption
import com.ctsfast.settings.matches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextTranslateTest {
    private val deepseek = ProviderConfig(Providers.DEEPSEEK, "sk", "deepseek-chat", Providers.DEEPSEEK.url)

    @Test
    fun theLanguagesToTranslateIntoAreChineseVietnameseAndEnglish() {
        assertEquals(listOf("zh", "vi", "en"), TextTranslate.TARGETS.take(3).map { it.code })
        // Many more after them, each once, every one with a name and a flag.
        assertTrue(TextTranslate.TARGETS.size >= 70)
        assertEquals(TextTranslate.TARGETS.size, TextTranslate.TARGETS.map { it.code }.toSet().size)
        assertTrue(TextTranslate.TARGETS.all { it.label.isNotBlank() && it.promptName.isNotBlank() && TextTranslate.flag(it).isNotBlank() })
        assertEquals(TextTranslate.ENGLISH, TextTranslate.targetByCode("en"))
        assertEquals(TextTranslate.VIETNAMESE, TextTranslate.targetByCode("vi"))
        // Nothing chosen yet, or a code that is no longer offered: the first one.
        assertEquals(TextTranslate.CHINESE, TextTranslate.targetByCode(null))
        assertEquals(TextTranslate.CHINESE, TextTranslate.targetByCode("xx"))
    }

    @Test
    fun aLanguageIsFoundWithOrWithoutAccentsAndInEnglish() {
        val de = com.ctsfast.settings.SelectOption("de", "Tiếng Đức", keywords = "German de")
        assertTrue(com.ctsfast.settings.matches(de, "duc"))
        assertTrue(com.ctsfast.settings.matches(de, "Đức"))
        assertTrue(com.ctsfast.settings.matches(de, "germ"))
        assertTrue(com.ctsfast.settings.matches(de, ""))
        assertTrue(!com.ctsfast.settings.matches(de, "phap"))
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
    fun theUsersContextsAreKeptTidyOnceEachAndAtMostTwenty() {
        var list = TranslateContexts.add(emptyList(), "  Tôi đang chat\n với nhà bán hàng  ")
        assertEquals(listOf("Tôi đang chat với nhà bán hàng"), list)
        // Empty, or already there: nothing added.
        assertEquals(list, TranslateContexts.add(list, "   "))
        assertEquals(list, TranslateContexts.add(list, "Tôi đang chat với nhà bán hàng"))
        list = TranslateContexts.add(list, "Tìm video trên Douyin")
        assertEquals(listOf("Tôi đang chat với nhà bán hàng", "Hỏi về phí ship"), TranslateContexts.edit(list, 1, "Hỏi về phí ship"))
        // Changed to another one's words, or to nothing: unchanged.
        assertEquals(list, TranslateContexts.edit(list, 1, "Tôi đang chat với nhà bán hàng"))
        assertEquals(list, TranslateContexts.edit(list, 1, ""))
        val full = (1..TranslateContexts.MAX).fold(emptyList<String>()) { l, i -> TranslateContexts.add(l, "Ngữ cảnh $i") }
        assertEquals(TranslateContexts.MAX, TranslateContexts.add(full, "Một cái nữa").size)
        assertEquals(list, TranslateContexts.fromJson(TranslateContexts.toJson(list)))
        assertEquals(emptyList<String>(), TranslateContexts.fromJson("not json"))
    }

    @Test
    fun theContextPickedReachesTheRequest() {
        val systems = ArrayList<String>()
        val engine = TranslateEngine(pause = {}) { request ->
            systems += JSONObject(request.body).getJSONArray("messages").getJSONObject(0).getString("content")
            200 to JSONObject().put(
                "choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", "[\"还有货吗\"]"))),
            ).toString()
        }
        TextTranslate.translate(engine, "Còn hàng không", deepseek, TextTranslate.CHINESE, context = "Tôi đang chat với nhà bán hàng")
        TextTranslate.translate(engine, "Còn hàng không", deepseek, TextTranslate.CHINESE, context = "")
        assertTrue(systems[0].contains("Note: <<Tôi đang chat với nhà bán hàng>>"))
        // None picked: no note at all.
        assertTrue(!systems[1].contains("Note:"))
    }
}

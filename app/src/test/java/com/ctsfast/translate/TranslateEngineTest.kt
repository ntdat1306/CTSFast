// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TranslateEngineTest {
    private val deepseek = ProviderConfig(Providers.DEEPSEEK, "sk", "deepseek-chat", Providers.DEEPSEEK.url)
    private val vi = Languages.byCode("vi")

    /** A fake OpenAI-style server that "translates" by prefixing every snippet. */
    private fun fakeServer(calls: AtomicInteger, transform: (List<String>) -> String = { items ->
        JSONArray(items.map { "VI:$it" }).toString()
    }) = TranslateEngine.Http { request ->
        calls.incrementAndGet()
        val prompt = JSONObject(request.body).getJSONArray("messages").getJSONObject(1).getString("content")
        val items = JSONArray(prompt).let { a -> List(a.length()) { a.getString(it) } }
        val content = transform(items)
        200 to JSONObject().put(
            "choices",
            JSONArray().put(JSONObject().put("message", JSONObject().put("content", content))),
        ).toString()
    }

    @Test
    fun translatesInOrderAndCaches() {
        val calls = AtomicInteger()
        val engine = TranslateEngine(http = fakeServer(calls))
        val texts = listOf("Hello", "Settings", "Battery saver is on")
        assertEquals(texts.map { "VI:$it" }, engine.translate(texts, deepseek, vi))
        assertEquals(1, calls.get())
        // Same screen again: from the cache, no request.
        assertEquals(texts.map { "VI:$it" }, engine.translate(texts, deepseek, vi))
        assertEquals(1, calls.get())
        // One new snippet: only it is sent.
        assertEquals("VI:New", engine.translate(texts + "New", deepseek, vi).last())
        assertEquals(2, calls.get())
    }

    @Test
    fun longScreensAreSplitAndKeepTheirOrder() {
        val calls = AtomicInteger()
        val engine = TranslateEngine(http = fakeServer(calls))
        val texts = List(130) { "Line number $it" }
        val out = engine.translate(texts, deepseek, vi)
        assertEquals(texts.map { "VI:$it" }, out)
        assertTrue(calls.get() >= 4)
    }

    @Test
    fun repliesWithFencesAndChatterAreRead() {
        val engine = TranslateEngine(http = fakeServer(AtomicInteger()) { items ->
            "Sure! Here you go:\n```json\n" + JSONArray(items.map { "T:$it" }) + "\n```"
        })
        assertEquals(listOf("T:a", "T:b"), engine.translate(listOf("a", "b"), deepseek, vi))
    }

    @Test
    fun shortRepliesLeaveGaps() {
        val engine = TranslateEngine(http = fakeServer(AtomicInteger()) { items -> JSONArray(listOf("only one")).toString() })
        val out = engine.translate(listOf("a", "b", "c"), deepseek, vi)
        assertEquals("only one", out[0])
        assertNull(out[1])
        assertNull(out[2])
    }

    @Test
    fun httpErrorsCarryTheProvidersMessage() {
        val engine = TranslateEngine { 402 to """{"error":{"message":"Insufficient Balance"}}""" }
        try {
            engine.translate(listOf("x"), deepseek, vi)
            fail()
        } catch (e: TranslateException) {
            assertEquals(TranslateException.Kind.HTTP, e.kind)
            assertEquals(402, e.code)
            assertEquals("Tài khoản API đã hết số dư (HTTP 402). Insufficient Balance", e.userMessage)
        }
    }

    @Test
    fun geminiRefusingTheThinkingSettingIsAskedAgainWithout() {
        val gemini = ProviderConfig(Providers.GEMINI, "k", "gemini-9-flash", Providers.GEMINI.url)
        val calls = AtomicInteger()
        val engine = TranslateEngine { request ->
            calls.incrementAndGet()
            if (request.body.contains("thinkingConfig")) {
                400 to """{"error":{"message":"Request contains an invalid argument."}}"""
            } else {
                200 to """{"candidates":[{"content":{"parts":[{"text":"[\"Xin chào\"]"}]}}]}"""
            }
        }
        assertEquals(listOf("Xin chào"), engine.translate(listOf("Hello"), gemini, vi))
        assertEquals(2, calls.get())
    }

    @Test
    fun busyServerIsAskedAgain() {
        val calls = AtomicInteger()
        val ok = fakeServer(AtomicInteger())
        val engine = TranslateEngine(pause = {}) { request ->
            if (calls.incrementAndGet() < 3) 503 to """{"error":{"message":"high demand"}}""" else ok.post(request)
        }
        assertEquals(listOf("VI:Hello"), engine.translate(listOf("Hello"), deepseek, vi))
        assertEquals(3, calls.get())
    }

    @Test
    fun serverBusyForLongIsReported() {
        val calls = AtomicInteger()
        val engine = TranslateEngine(pause = {}) { calls.incrementAndGet(); 503 to """{"error":{"message":"high demand"}}""" }
        try {
            engine.translate(listOf("x"), deepseek, vi)
            fail()
        } catch (e: TranslateException) {
            assertEquals(503, e.code)
        }
        assertEquals(3, calls.get())
    }

    @Test
    fun missingKeyIsReportedBeforeAnyRequest() {
        val calls = AtomicInteger()
        val engine = TranslateEngine(http = fakeServer(calls))
        try {
            engine.translate(listOf("x"), deepseek.copy(apiKey = " "), vi)
            fail()
        } catch (e: TranslateException) {
            assertEquals(TranslateException.Kind.NO_KEY, e.kind)
        }
        assertEquals(0, calls.get())
    }

    @Test
    fun replyWithoutArrayIsABadResponse() {
        val engine = TranslateEngine(http = fakeServer(AtomicInteger()) { "I cannot help with that." })
        try {
            engine.translate(listOf("a", "b"), deepseek, vi)
            fail()
        } catch (e: TranslateException) {
            assertEquals(TranslateException.Kind.BAD_RESPONSE, e.kind)
        }
    }

    @Test
    fun replyMissingMostItemsIsAskedAgain() {
        val calls = AtomicInteger()
        val good = fakeServer(AtomicInteger())
        val engine = TranslateEngine(pause = {}) { request ->
            if (calls.incrementAndGet() == 1) {
                200 to """{"choices":[{"message":{"content":"[\"only one\"]"}}]}"""
            } else {
                good.post(request)
            }
        }
        assertEquals(listOf("VI:a", "VI:b", "VI:c"), engine.translate(listOf("a", "b", "c"), deepseek, vi))
        assertEquals(2, calls.get())
    }

    @Test
    fun echoedInputIsAskedAgainAndNotCached() {
        val calls = AtomicInteger()
        val good = fakeServer(AtomicInteger())
        val echo = fakeServer(AtomicInteger()) { items -> JSONArray(items).toString() }
        val engine = TranslateEngine(pause = {}) { request -> if (calls.incrementAndGet() == 1) echo.post(request) else good.post(request) }
        val texts = listOf("a", "b", "c")
        assertEquals(texts.map { "VI:$it" }, engine.translate(texts, deepseek, vi))
        assertEquals(2, calls.get())
        // An echo is never kept: another engine call asks the server again only for what was not cached.
        val echoOnly = TranslateEngine(pause = {}, http = echo)
        assertEquals(texts, echoOnly.translate(texts, deepseek, vi))
        assertEquals(texts, echoOnly.translate(texts, deepseek, vi))
    }

    @Test
    fun parseArrayHandlesOddShapes() {
        // Cut off in the middle: the complete strings, escapes decoded.
        assertEquals(listOf("v\u01b0\u1eddn", "hai", null), TranslateEngine.parseArray("[\"v\\u01b0\\u1eddn\", \"hai\", \"ba b", 3))
        // The array wrapped as one string inside an array.
        assertEquals(listOf("x", "y"), TranslateEngine.parseArray("[\"[\\\"x\\\", \\\"y\\\"]\"]", 2))
        assertEquals(listOf("x"), TranslateEngine.parseArray("x", 1))
        assertEquals(listOf("a", "b"), TranslateEngine.parseArray("""[{"text":"a"},{"translation":"b"}]""", 2))
        assertEquals(listOf("1", null), TranslateEngine.parseArray("[1, null]", 2))
        assertNull(TranslateEngine.parseArray("[not json", 2))
    }

    @Test
    fun chunkRespectsLimits() {
        val big = "x".repeat(TranslateEngine.CHUNK_CHARS + 10)
        val chunks = TranslateEngine.chunk(listOf("a", big, "b"))
        assertEquals(listOf(listOf("a"), listOf(big), listOf("b")), chunks)
        assertEquals(3, TranslateEngine.chunk(List(TranslateEngine.CHUNK_ITEMS * 2 + 1) { "s" }).size)
    }
}

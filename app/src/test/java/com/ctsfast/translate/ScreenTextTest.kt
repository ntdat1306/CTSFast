// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenTextTest {
    @Test
    fun webSentenceSplitAtLinksIsJoinedBack() {
        assertEquals(
            "Sachertorte is a sponge cake that combines chocolate sponge, apricot jam, and a chocolate glaze. It was invented",
            ScreenReader.joinParts(listOf("Sachertorte", "is a", "sponge cake", "that combines", "chocolate sponge", ", apricot jam, and a", "chocolate glaze", ". It was invented")),
        )
        assertEquals("(see below)", ScreenReader.joinParts(listOf("(", "see below", ")")))
    }

    @Test
    fun cjkPiecesJoinWithoutSpaces() {
        assertEquals("今日は天気がいい", ScreenReader.joinParts(listOf("今日は", "天気がいい")))
        assertEquals("东京 Tokyo", ScreenReader.joinParts(listOf("东京", "Tokyo")))
    }

    @Test
    fun untranslatableText() {
        assertTrue(ScreenReader.untranslatable("en.wikipedia.org/wiki/Android"))
        assertTrue(ScreenReader.untranslatable("https://example.com"))
        assertTrue(ScreenReader.untranslatable("someone@example.com"))
        assertTrue(ScreenReader.untranslatable("330px-Sachertorte_DSC03027.JPG?utm_source=en.wikipedia"))
        assertTrue(ScreenReader.untranslatable("wikipedia-wordmark-en-25"))
        assertTrue(ScreenReader.untranslatable("12:45"))
        assertTrue(ScreenReader.untranslatable("photo.png"))
        assertTrue(ScreenReader.untranslatable("W"))
        assertTrue(ScreenReader.untranslatable("X"))
        assertFalse(ScreenReader.untranslatable("是"))
        assertFalse(ScreenReader.untranslatable("Settings"))
        assertFalse(ScreenReader.untranslatable("Wi-Fi"))
        assertFalse(ScreenReader.untranslatable("Visit example.com for more"))
        assertFalse(ScreenReader.untranslatable("今日は"))
        // A big "7" read as "/" does not make a price line an address.
        assertFalse(ScreenReader.untranslatable("平台加补后¥/2.74起"))
    }
}

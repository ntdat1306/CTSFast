// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import org.json.JSONArray

/**
 * The contexts of "Dịch câu": what the user writes about the situation ("Tôi đang chat với nhà bán
 * hàng"), added on the settings' "Dịch câu" page and picked in the sheet. Told to the AI as written.
 */
object TranslateContexts {
    /** The most contexts kept. */
    const val MAX = 20

    /** The longest context, as the AI is told at most that much. */
    const val LENGTH_MAX = TranslateEngine.NOTE_MAX

    /** [text] tidied as it is kept: on one line, without spaces at the ends, cut at [LENGTH_MAX]. */
    fun clean(text: String): String = text.trim().replace(Regex("\\s+"), " ").take(LENGTH_MAX)

    /** [list] with [text] added at the end; unchanged when it is empty, already there or the list is full. */
    fun add(list: List<String>, text: String): List<String> {
        val t = clean(text)
        return if (t.isEmpty() || t in list || list.size >= MAX) list else list + t
    }

    /** [list] with the one at [index] changed to [text]; unchanged when that is empty or another one's. */
    fun edit(list: List<String>, index: Int, text: String): List<String> {
        val t = clean(text)
        if (t.isEmpty() || index !in list.indices || list.withIndex().any { (i, s) -> i != index && s == t }) return list
        return list.toMutableList().also { it[index] = t }
    }

    fun toJson(list: List<String>): String = JSONArray(list).toString()

    fun fromJson(json: String?): List<String> = runCatching {
        val a = JSONArray(json ?: return emptyList())
        (0 until a.length()).map { a.getString(it) }.map(::clean).filter { it.isNotEmpty() }.distinct().take(MAX)
    }.getOrDefault(emptyList())
}

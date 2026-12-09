// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.update

import org.json.JSONObject

/**
 * The app's releases on GitHub, read without Android: the latest release as the API gives it,
 * which version is newer, and what to show of its notes. They are the code repository's own (it
 * is public: read with no sign-in). Up to 1.34 the app read a separate public repository,
 * "CTSFast-releases", from the time the code was private.
 */
object Releases {
    /** The repository the releases are published to: the code's own. */
    const val REPO = "ntdat1306/CTSFast"

    /** The latest release (not a draft nor a pre-release), as JSON. */
    const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"

    /** The release of [version] ("1.35"), as JSON: its tag is "v" and the version. */
    fun tagUrl(version: String) = "https://api.github.com/repos/$REPO/releases/tags/v$version"

    /** The releases' page, for a browser. */
    const val PAGE_URL = "https://github.com/$REPO/releases"

    /** A release: its version ("1.30"), its notes (Markdown), and the APK to download. */
    data class Release(
        val version: String,
        val title: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val apkSize: Long,
        /** The APK's SHA-256 as the notes give it ("SHA-256: `…`"), lower case; null if they do not. */
        val sha256: String?,
        val pageUrl: String,
    )

    /**
     * The release in [json] (the API's answer for one release), or null if it has no APK attached.
     * Its version is its tag without the leading "v".
     */
    fun parse(json: String): Release? {
        val o = JSONObject(json)
        val tag = o.optString("tag_name").trim()
        val version = tag.removePrefix("v").removePrefix("V")
        if (version.isEmpty()) return null
        val assets = o.optJSONArray("assets") ?: return null
        var apk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                apk = a
                break
            }
        }
        apk ?: return null
        val notes = o.optString("body")
        return Release(
            version = version,
            title = o.optString("name").ifBlank { "CTS Fast $version" },
            notes = notes,
            apkUrl = apk.optString("browser_download_url"),
            apkName = apk.optString("name"),
            apkSize = apk.optLong("size"),
            sha256 = sha256Of(notes),
            pageUrl = o.optString("html_url").ifBlank { PAGE_URL },
        )
    }

    private val SHA_LINE = Regex("""SHA-?256\s*:\s*`?([0-9a-fA-F]{64})`?""", RegexOption.IGNORE_CASE)

    /** The SHA-256 written in release [notes] ("SHA-256: `…`"), lower case, or null. */
    fun sha256Of(notes: String): String? = SHA_LINE.find(notes)?.groupValues?.get(1)?.lowercase()

    /**
     * [a] against [b], as versions: numbers between the dots compared as numbers ("1.10" is after
     * "1.9"), a missing one counting as 0 ("1.3" is "1.3.0"). Negative if [a] is older.
     */
    fun compare(a: String, b: String): Int {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-', '+').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val x = parts(a)
        val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }

    /** [release] is newer than the [installed] version. */
    fun isNewer(release: Release, installed: String): Boolean = compare(release.version, installed) > 0

    /** A line of the notes as shown in the app. */
    sealed class Line {
        data class Heading(val text: String) : Line()
        data class Bullet(val text: String, val depth: Int) : Line()
        data class Text(val text: String) : Line()
    }

    /** Sections of the notes not shown in the app: the app is the download. */
    private val HIDDEN_SECTIONS = setOf("tải về", "download")

    /**
     * The release [notes] (Markdown) as lines to show: headings, bullets (with their depth) and
     * text, bold and code marks taken off. The download section and the SHA-256 line are left out:
     * the app downloads and checks the file itself.
     */
    fun lines(notes: String): List<Line> {
        val out = ArrayList<Line>()
        var hidden = false
        for (raw in notes.replace("\r\n", "\n").split('\n')) {
            if (raw.isBlank()) continue
            val trimmed = raw.trim()
            val heading = Regex("^#{1,6}\\s+(.*)$").find(trimmed)
            if (heading != null) {
                val text = plain(heading.groupValues[1])
                hidden = text.lowercase() in HIDDEN_SECTIONS
                if (!hidden) out += Line.Heading(text)
                continue
            }
            if (hidden || SHA_LINE.containsMatchIn(trimmed)) continue
            val bullet = Regex("^(\\s*)[-*+]\\s+(.*)$").find(raw)
            if (bullet != null) {
                out += Line.Bullet(plain(bullet.groupValues[2]), bullet.groupValues[1].replace("\t", "  ").length / 2)
            } else {
                out += Line.Text(plain(trimmed))
            }
        }
        return out
    }

    /** [text] without Markdown's bold, italic and code marks, and links as their words. */
    private fun plain(text: String): String = text
        .replace(Regex("\\[([^\\]]+)]\\([^)]*\\)"), "$1")
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .trim()
}

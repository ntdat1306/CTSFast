// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.update

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {
    private val sha = "3a56a13c553aed2e18830d7b128504d6b0a07231e2640e6cfd722c017b363cd0"
    private val notes = """
        **Dịch câu** gọn hơn.

        ## Tải về
        - **`CTSFast-1.30.apk`** (bên dưới, phần Assets).
        - Yêu cầu: Android 9 trở lên.

        ## Có gì mới
        - **Ngữ cảnh** có 4 lựa chọn sẵn:
          - Tìm sản phẩm trên Taobao (mặc định)
        - Xem [trang phát hành](https://example.com) để biết thêm.

        SHA-256: `$sha`
    """.trimIndent()

    private fun release(tag: String, vararg assets: Pair<String, Long>) = JSONObject()
        .put("tag_name", tag)
        .put("name", "CTS Fast ${tag.removePrefix("v")}")
        .put("body", notes)
        .put("html_url", "https://github.com/${Releases.REPO}/releases/tag/$tag")
        .put(
            "assets",
            JSONArray().apply {
                assets.forEach { (name, size) ->
                    put(JSONObject().put("name", name).put("size", size).put("browser_download_url", "https://github.com/x/$name"))
                }
            },
        ).toString()

    @Test
    fun theLatestReleaseIsReadWithItsApkAndChecksum() {
        val r = Releases.parse(release("v1.30", "notes.txt" to 10L, "CTSFast-1.30.apk" to 3_957_304L))!!
        assertEquals("1.30", r.version)
        assertEquals("CTS Fast 1.30", r.title)
        assertEquals("CTSFast-1.30.apk", r.apkName)
        assertEquals(3_957_304L, r.apkSize)
        assertEquals("https://github.com/x/CTSFast-1.30.apk", r.apkUrl)
        assertEquals(sha, r.sha256)
    }

    @Test
    fun aReleaseWithoutAnApkIsNoUpdate() {
        assertNull(Releases.parse(release("v1.30", "notes.txt" to 10L)))
        assertNull(Releases.parse(release("", "CTSFast.apk" to 10L)))
    }

    @Test
    fun theChecksumIsFoundWhicheverWayItIsWritten() {
        assertEquals(sha, Releases.sha256Of("SHA-256: `$sha`"))
        assertEquals(sha, Releases.sha256Of("sha256: ${sha.uppercase()}"))
        assertNull(Releases.sha256Of("no checksum here"))
    }

    @Test
    fun versionsCompareByTheirNumbers() {
        assertTrue(Releases.compare("1.30", "1.29") > 0)
        assertTrue(Releases.compare("1.10", "1.9") > 0)
        assertTrue(Releases.compare("2.0", "1.99") > 0)
        assertTrue(Releases.compare("1.29", "1.30") < 0)
        assertEquals(0, Releases.compare("1.3", "1.3.0"))
        assertEquals(0, Releases.compare("v1.29", "1.29"))
        assertTrue(Releases.compare("1.30.1", "1.30") > 0)
    }

    @Test
    fun onlyANewerReleaseIsOffered() {
        val r = Releases.parse(release("v1.30", "CTSFast-1.30.apk" to 1L))!!
        assertTrue(Releases.isNewer(r, "1.29"))
        assertFalse(Releases.isNewer(r, "1.30"))
        assertFalse(Releases.isNewer(r, "1.31"))
    }

    @Test
    fun theNotesShowWhatIsNewWithoutTheDownloadPartOrTheChecksum() {
        val lines = Releases.lines(notes)
        assertEquals(
            listOf(
                Releases.Line.Text("Dịch câu gọn hơn."),
                Releases.Line.Heading("Có gì mới"),
                Releases.Line.Bullet("Ngữ cảnh có 4 lựa chọn sẵn:", 0),
                Releases.Line.Bullet("Tìm sản phẩm trên Taobao (mặc định)", 1),
                Releases.Line.Bullet("Xem trang phát hành để biết thêm.", 0),
            ),
            lines,
        )
    }
}

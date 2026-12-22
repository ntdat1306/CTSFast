// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayNoticeHiderTest {
    private val tag = "com.android.server.wm.AlertWindowNotification - "

    @Test
    fun onlyTheSystemsNoticeAboutThisAppIsHidden() {
        assertTrue(OverlayNoticeHider.isOverlayNotice("android", tag + "com.ctsfast", "com.ctsfast"))
        // Another app's notice, another app posting the same tag, and other system notifications stay.
        assertFalse(OverlayNoticeHider.isOverlayNotice("android", tag + "com.ctsfast.other", "com.ctsfast"))
        assertFalse(OverlayNoticeHider.isOverlayNotice("com.other", tag + "com.ctsfast", "com.ctsfast"))
        assertFalse(OverlayNoticeHider.isOverlayNotice("android", null, "com.ctsfast"))
    }
}

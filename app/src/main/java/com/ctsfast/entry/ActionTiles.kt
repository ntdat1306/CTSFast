// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import com.ctsfast.translate.TextTranslateActivity
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig

/** Quick Settings tile "Dịch câu": opens the translate sheet over the app in use. */
class TextTileService : AppTileService(QsTile.TEXT) {
    override fun onStartListening() {
        super.onStartListening()
        showIdle()
    }

    override fun onClick() {
        super.onClick()
        openUnlocked(
            Intent(this, TextTranslateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS),
        )
    }
}

/** Quick Settings tile "Gemini": the panel closes behind [GeminiActivity], which opens Gemini. */
class GeminiTileService : AppTileService(QsTile.GEMINI) {
    override fun onStartListening() {
        super.onStartListening()
        showIdle()
        CtsTrigger.prepareAsync()
    }

    override fun onClick() {
        super.onClick()
        openUnlocked(Intent(this, GeminiActivity::class.java))
    }
}

/** Invisible: waits for the panel to close, as the CTS tile does, then opens Gemini over the app in use. */
class GeminiActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val fix = "Xem Cài đặt → ${SettingsPage.ASSISTANT.title}."
        if (!GeminiPanel.open(this, TriggerConfig.load(this).tileDelayMs, fix)) {
            startActivity(SettingsActivity.intent(this, SettingsPage.ASSISTANT))
        }
        finish()
    }
}

/**
 * The Gemini panel ("Ask Gemini", with its Live button), as a long press of the power key opens it:
 * the same binder call as CTS without the CTS entry point. Checked first: without the Gemini app, the
 * Google app or Google as the default assistant, a toast says what is missing.
 */
object GeminiPanel {
    /** Opens it after [delayMs]. False when something is missing: [fix] in the toast says where to look. */
    fun open(context: Context, delayMs: Int, fix: String): Boolean {
        val t0 = SystemClock.uptimeMillis()
        val problem = SystemChecks.gemini(context).problem
        if (problem != null) {
            Log.w(TAG, "gemini: not ready: $problem")
            Toast.makeText(context, "Không gọi được Gemini: $problem. $fix", Toast.LENGTH_LONG).show()
            return false
        }
        if (delayMs > 0) SystemClock.sleep(delayMs.toLong())
        val config = TriggerConfig.load(context)
        val o = CtsTrigger.showAssistant(config.flags, config.attributionTag)
        CtsTrigger.flushResolveLog()
        Log.i(TAG, "gemini: ok=${o.success} t1-t0=${o.t1 - t0}ms (resolve=${o.resolveMs}) t2-t1=${o.t2 - o.t1}ms")
        if (!o.success) {
            Toast.makeText(context, "Không gọi được Gemini. Kiểm tra trợ lý mặc định là Google và cập nhật Google app.", Toast.LENGTH_LONG).show()
        }
        return true
    }
}

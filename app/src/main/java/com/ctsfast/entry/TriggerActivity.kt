// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.ctsfast.entry.bubble.Bubble
import com.ctsfast.trigger.TriggerConfig
import com.ctsfast.trigger.TriggerSource

/**
 * Launcher entry point. Theme.NoDisplay, plain [Activity] (no AndroidX), no layout: it fires the
 * trigger first thing in [onCreate], then finishes before onResume as NoDisplay requires.
 *
 * Delay (tile: wait for the QS panel to collapse) is a plain [SystemClock.sleep] on this thread:
 * a NoDisplay activity cannot stay alive past onResume, and nothing else runs on our main thread
 * while it waits. With delay = 0 there is no sleep, Handler or coroutine at all.
 */
class TriggerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val t0 = SystemClock.uptimeMillis()
        // Context and intent are already attached here, so the trigger goes out before super.onCreate.
        val source = TriggerSource.fromIntent(intent)
        val config = TriggerConfig.load(this)
        val delay = when (source) {
            TriggerSource.TILE -> config.tileDelayMs
            // Already hidden and waited for by the button: no more wait than a direct call has.
            TriggerSource.BUBBLE_VIA_APP -> 0
            else -> config.launchDelayMs
        }
        val shot = TriggerRunner.fire(source, config, delay, t0)

        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }

        TriggerRunner.report(applicationContext, shot, config)
        // From the floating button and it failed: the button, hidden for CTS, shows again now.
        if (source == TriggerSource.BUBBLE_VIA_APP && !shot.outcome.success) {
            com.ctsfast.entry.bubble.FloatingButtonService.callFailed()
        }
        // We are briefly in the foreground here, which is when a foreground service may be started.
        Bubble.restoreIfKilled(applicationContext)
    }
}

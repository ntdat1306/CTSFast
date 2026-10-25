// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import com.ctsfast.diagnostics.GOOGLE_PACKAGE
import com.ctsfast.trigger.TAG

/**
 * Tells the floating button when Circle to Search has closed, so it can come back right then
 * instead of after a fixed delay.
 *
 * CTS runs as an activity of the Google app (`LensientActivity`, reached through a gateway
 * activity). The system's activity usage events show it being resumed and paused, which a normal
 * app can read once the user grants Usage access. No callback API exists for that, so the events
 * are polled, but only between a tap and the button coming back: idle cost stays zero.
 *
 * Callbacks run on [handler], the service's main-thread handler, so its cleanup covers the polling.
 */
class CtsCloseWatcher(
    context: Context,
    private val handler: Handler,
    private val onClosed: () -> Unit,
) {
    private val usm = context.getSystemService(UsageStatsManager::class.java)
    private var sinceWallMs = 0L
    private var startUptime = 0L
    private var opened = false
    private var closedPolls = 0
    private val poll = Runnable { check() }

    /** Starts watching; call right after CTS was triggered. Replaces any watch in progress. */
    fun start() {
        cancel()
        // Usage events carry wall-clock times; a little slack covers the clock read vs. the trigger.
        sinceWallMs = System.currentTimeMillis() - CLOCK_SLACK_MS
        startUptime = SystemClock.uptimeMillis()
        opened = false
        closedPolls = 0
        handler.postDelayed(poll, POLL_MS)
    }

    fun cancel() = handler.removeCallbacks(poll)

    private fun check() {
        val elapsed = SystemClock.uptimeMillis() - startUptime
        val ctsOnTop = ctsOnTop()
        val done = when {
            ctsOnTop == null -> true
            ctsOnTop -> {
                opened = true
                closedPolls = 0
                false
            }
            // Debounced: the gateway -> LensientActivity hand-off briefly has no Google activity on top.
            opened -> ++closedPolls >= CLOSED_POLLS
            // Never seen opening (failed silently, or not on this ROM): give up rather than hide forever.
            else -> elapsed >= OPEN_TIMEOUT_MS
        } || elapsed >= MAX_HIDDEN_MS
        if (!done) {
            handler.postDelayed(poll, POLL_MS)
            return
        }
        Log.i(TAG, "button back after ${elapsed}ms: " + if (opened) "CTS closed" else "CTS not seen")
        onClosed()
    }

    /**
     * Replays the activity events since the trigger. True while a Google app activity that came to
     * the front after the trigger is on top, null if the events cannot be read.
     *
     * Activities paused without having been resumed in that window were already on screen when CTS
     * was called; they are excluded so that coming back to the Google app itself (e.g. the Discover
     * feed left of the home screen) still counts as CTS having closed.
     */
    private fun ctsOnTop(): Boolean? {
        val events = try {
            usm.queryEvents(sinceWallMs, System.currentTimeMillis() + CLOCK_SLACK_MS)
        } catch (e: Exception) {
            Log.w(TAG, "cannot read usage events", e)
            return null
        } ?: return null
        val event = UsageEvents.Event()
        val resumedSince = HashSet<String>()
        val preexisting = HashSet<String>()
        var top: String? = null
        while (events.getNextEvent(event)) {
            val key = "${event.packageName}/${event.className}"
            // API 29 names, inlined; same values as MOVE_TO_FOREGROUND/BACKGROUND on Android 9.
            when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> {
                    resumedSince += key
                    top = key
                }
                UsageEvents.Event.ACTIVITY_PAUSED -> {
                    if (key !in resumedSince) preexisting += key
                    if (key == top) top = null
                }
            }
        }
        return top != null && top.startsWith("$GOOGLE_PACKAGE/") && top !in preexisting
    }

    private companion object {
        const val POLL_MS = 250L
        const val CLOSED_POLLS = 2
        const val CLOCK_SLACK_MS = 100L
        /** A cold Google app took ~3 s to show CTS on the emulator. */
        const val OPEN_TIMEOUT_MS = 8_000L
        /** Safety net only: CTS left open longer than this gets the button back anyway. */
        const val MAX_HIDDEN_MS = 10 * 60_000L
    }
}

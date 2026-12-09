// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.widget.Toast
import com.ctsfast.diagnostics.ProcessClock
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.diagnostics.TriggerHistory
import com.ctsfast.diagnostics.TriggerRecord
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig
import com.ctsfast.trigger.TriggerOutcome
import com.ctsfast.trigger.TriggerSource

/** Everything measured for one trigger; [t0] is when the entry point (activity/service callback) started. */
class Shot(
    val source: TriggerSource,
    val cold: Boolean,
    val t0: Long,
    val delayMs: Int,
    val outcome: TriggerOutcome,
)

/**
 * Shared trigger flow for all entry points, split in two so callers can finish their activity
 * between the latency-critical [fire] and the bookkeeping in [report].
 */
object TriggerRunner {
    /** The latency-critical part: optional delay, then the binder call. Never throws. */
    fun fire(source: TriggerSource, config: TriggerConfig, delayMs: Int, t0: Long): Shot {
        val cold = ProcessClock.markWarm()
        if (delayMs > 0) SystemClock.sleep(delayMs.toLong())
        val outcome = CtsTrigger.trigger(source.entryPoint, config.flags, config.attributionTag)
        return Shot(source, cold, t0, delayMs, outcome)
    }

    /** Logging, haptics, failure toast and history. Runs after the trigger has already been sent. */
    fun report(context: Context, shot: Shot, config: TriggerConfig) {
        CtsTrigger.flushResolveLog()
        val o = shot.outcome
        val procToEntry = if (shot.cold) shot.t0 - ProcessClock.processStartUptime else -1L
        Log.i(
            TAG,
            buildString {
                append("source=").append(shot.source.name)
                append(" cold=").append(shot.cold)
                if (shot.cold) {
                    append(" procStart=").append(ProcessClock.processStartUptime)
                    val requested = ProcessClock.processStartRequestedUptime
                    if (requested > 0) append(" procStartRequested=").append(requested)
                    append(" appOnCreate=").append(ProcessClock.appCreateUptime)
                    append(" proc->t0=").append(procToEntry).append("ms")
                    if (requested > 0) append(" requested->t0=").append(shot.t0 - requested).append("ms")
                }
                append(" t0=").append(shot.t0)
                append(" t1=").append(o.t1)
                append(" t2=").append(o.t2)
                append(" t1-t0=").append(o.t1 - shot.t0).append("ms")
                append(" (delay=").append(shot.delayMs).append(" resolve=").append(o.resolveMs).append(")")
                append(" t2-t1=").append(o.t2 - o.t1).append("ms")
                append(" ok=").append(o.success)
                append(" sig=").append(CtsTrigger.signature)
            }
        )

        if (o.success) {
            if (config.vibrate) vibrateClick(context)
        } else {
            val hint = runCatching { SystemChecks.failureHint(context) }.getOrDefault("")
            Toast.makeText(context, "Không mở được Circle to Search. $hint", Toast.LENGTH_SHORT).show()
        }

        runCatching {
            TriggerHistory.add(
                context,
                TriggerRecord(
                    wallTimeMs = System.currentTimeMillis(),
                    source = shot.source,
                    cold = shot.cold,
                    procToEntryMs = procToEntry,
                    entryToCallMs = o.t1 - shot.t0,
                    delayMs = shot.delayMs,
                    resolveMs = o.resolveMs,
                    callMs = o.t2 - o.t1,
                    success = o.success,
                    error = o.error?.let { "${it.javaClass.simpleName}: ${it.message}" }
                        ?: if (!o.success) "showSessionFromSession trả về false" else null,
                    // After the call, so it costs CTS nothing: one package lookup.
                    googleVersion = SystemChecks.googleVersion(context),
                )
            )
        }.onFailure { Log.e(TAG, "history write failed", it) }
    }

    private fun vibrateClick(context: Context) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java).defaultVibrator
            } else {
                context.getSystemService(Vibrator::class.java)
            }
            val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            } else {
                VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)
            }
            // Accessibility usage so the click still plays while our activity is finishing / from the service.
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                .build()
            @Suppress("DEPRECATION")
            vibrator.vibrate(effect, attrs)
        }.onFailure { Log.e(TAG, "vibrate failed", it) }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.diagnostics

import android.content.Context
import com.ctsfast.trigger.TriggerSource

/** One recorded trigger. Durations are in ms; [procToEntryMs] is -1 for warm starts. */
data class TriggerRecord(
    val wallTimeMs: Long,
    val source: TriggerSource,
    val cold: Boolean,
    /** Process start → t0. Only meaningful for cold starts. */
    val procToEntryMs: Long,
    /** t1 − t0: includes config read, the configured delay and (first time only) the resolve. */
    val entryToCallMs: Long,
    val delayMs: Int,
    val resolveMs: Long,
    /** t2 − t1: the binder call itself. */
    val callMs: Long,
    val success: Boolean,
    val error: String?,
) {
    fun serialize(): String = listOf(
        wallTimeMs, source.name, if (cold) 1 else 0, procToEntryMs, entryToCallMs, delayMs, resolveMs, callMs,
        if (success) 1 else 0, error.orEmpty().replace(Regex("[\\t\\n\\r]"), " ").take(160),
    ).joinToString("\t")

    companion object {
        fun parse(line: String): TriggerRecord? = runCatching {
            val f = line.split('\t')
            TriggerRecord(
                wallTimeMs = f[0].toLong(),
                source = TriggerSource.fromName(f[1]),
                cold = f[2] == "1",
                procToEntryMs = f[3].toLong(),
                entryToCallMs = f[4].toLong(),
                delayMs = f[5].toInt(),
                resolveMs = f[6].toLong(),
                callMs = f[7].toLong(),
                success = f[8] == "1",
                error = f.getOrNull(9)?.takeIf { it.isNotEmpty() },
            )
        }.getOrNull()
    }
}

/** Last [MAX] triggers, newest first, kept in a separate prefs file so the config file stays tiny. */
object TriggerHistory {
    const val MAX = 20
    private const val FILE = "history"
    private const val KEY = "entries"

    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun add(context: Context, record: TriggerRecord) {
        val p = prefs(context)
        val lines = p.getString(KEY, "").orEmpty().lineSequence().filter { it.isNotBlank() }.take(MAX - 1)
        val updated = (sequenceOf(record.serialize()) + lines).joinToString("\n")
        p.edit().putString(KEY, updated).apply()
    }

    fun load(context: Context): List<TriggerRecord> =
        prefs(context).getString(KEY, "").orEmpty().lineSequence().mapNotNull { TriggerRecord.parse(it) }.toList()

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY).apply()
    }
}

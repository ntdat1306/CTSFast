// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.diagnostics

import android.os.Build
import android.os.Process

/** Process-level timestamps (all `SystemClock.uptimeMillis()` based) and the cold/warm flag. */
object ProcessClock {
    /** Set in `CtsApp.onCreate`. */
    @JvmField
    var appCreateUptime = 0L

    @Volatile
    private var warm = false

    /** When the process was forked/specialized. */
    val processStartUptime: Long get() = Process.getStartUptimeMillis()

    /** When the system asked for the process (includes zygote fork and bind time). -1 below API 33. */
    val processStartRequestedUptime: Long
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Process.getStartRequestedUptimeMillis() else -1L

    /**
     * Marks the process as warm. Returns true if it was still cold, i.e. this process was created
     * for the caller and nothing had used it before.
     */
    fun markWarm(): Boolean {
        val wasCold = !warm
        warm = true
        return wasCold
    }
}

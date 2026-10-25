// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast

import android.app.Application
import android.os.SystemClock
import com.ctsfast.diagnostics.ProcessClock
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TriggerConfig

/**
 * Deliberately minimal: records a timestamp and kicks off two background loads (prefs file and the
 * CTS binder/Method cache) that overlap with the system creating the first component. Nothing here
 * blocks the main thread.
 */
class CtsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ProcessClock.appCreateUptime = SystemClock.uptimeMillis()
        // getSharedPreferences starts loading the file on a background thread; by the time
        // TriggerActivity.onCreate reads it, it is usually already in memory.
        TriggerConfig.prefs(this)
        CtsTrigger.prepareAsync()
    }
}

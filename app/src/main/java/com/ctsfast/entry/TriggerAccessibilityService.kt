// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.ctsfast.diagnostics.ProcessClock
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig
import com.ctsfast.trigger.TriggerSource

/**
 * Resident trigger path: keeps the process alive and the binder/Method cached, and fires CTS
 * straight from the accessibility button or the system accessibility shortcut (e.g. volume keys)
 * without starting any activity. It reads no screen content and subscribes to no events.
 */
class TriggerAccessibilityService : AccessibilityService() {

    private val buttonCallback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
        override fun onClicked(controller: AccessibilityButtonController) {
            val t0 = SystemClock.uptimeMillis()
            val config = TriggerConfig.load(this@TriggerAccessibilityService)
            val shot = TriggerRunner.fire(TriggerSource.ACCESSIBILITY, config, 0, t0)
            TriggerRunner.report(this@TriggerAccessibilityService, shot, config)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        ProcessClock.markWarm()
        CtsTrigger.prepareAsync()
        accessibilityButtonController.registerAccessibilityButtonCallback(buttonCallback)
        running = true
        Log.i(TAG, "accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        running = false
        accessibilityButtonController.unregisterAccessibilityButtonCallback(buttonCallback)
        return super.onUnbind(intent)
    }

    companion object {
        /** True while the service is connected in this process. */
        @Volatile
        var running = false
            private set
    }
}

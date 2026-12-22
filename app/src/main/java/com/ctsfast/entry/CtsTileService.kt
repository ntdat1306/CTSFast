// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry

import android.content.Intent
import com.ctsfast.diagnostics.ProcessClock
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TriggerSource

/**
 * Quick Settings tile. Collapses the panel by launching [TriggerActivity], which waits the configured
 * tile delay before triggering. Long-press opens Settings via QS_TILE_PREFERENCES.
 */
class CtsTileService : AppTileService(QsTile.CTS) {

    override fun onStartListening() {
        super.onStartListening()
        showIdle()
        // SystemUI binds us while the panel is open, so the process is alive before the tap:
        // resolve the binder/Method now and TriggerActivity gets a hot cache.
        ProcessClock.markWarm()
        CtsTrigger.prepareAsync()
    }

    override fun onClick() {
        super.onClick()
        // Only constant extras: the delay is read from prefs inside the activity.
        openUnlocked(Intent(this, TriggerActivity::class.java).putExtra(TriggerSource.EXTRA, TriggerSource.TILE.name))
    }
}

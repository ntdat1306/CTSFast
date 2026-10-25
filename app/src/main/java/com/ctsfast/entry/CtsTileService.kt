// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ctsfast.diagnostics.ProcessClock
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TriggerSource

/**
 * Quick Settings tile. Collapses the panel by launching [TriggerActivity], which waits the configured
 * tile delay before triggering. Long-press opens Settings via QS_TILE_PREFERENCES.
 */
class CtsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.let {
            it.state = Tile.STATE_INACTIVE
            it.updateTile()
        }
        // SystemUI binds us while the panel is open, so the process is alive before the tap:
        // resolve the binder/Method now and TriggerActivity gets a hot cache.
        ProcessClock.markWarm()
        CtsTrigger.prepareAsync()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val intent = Intent(this, TriggerActivity::class.java)
            .putExtra(TriggerSource.EXTRA, TriggerSource.TILE.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val launch = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Only constant extras: the delay is read from prefs inside the activity.
                startActivityAndCollapse(
                    PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                )
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun(launch) else launch()
    }
}

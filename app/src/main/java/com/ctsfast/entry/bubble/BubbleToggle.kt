// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import com.ctsfast.settings.AppIcon
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import com.ctsfast.trigger.TAG

/**
 * Invisible toggle for the floating button, used by the QS tile and the launcher shortcut.
 * Starting a foreground service needs a foreground context, which this activity provides.
 */
class BubbleToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when {
            Bubble.isRunning -> {
                Bubble.stop(this)
                if (BubbleSettings.showHints(this)) Toast.makeText(this, "Đã tắt nút nổi", Toast.LENGTH_SHORT).show()
            }
            Bubble.canDrawOverlays(this) -> {
                if (Bubble.start(this) && BubbleSettings.showHints(this)) {
                    Toast.makeText(this, "Đã bật nút nổi", Toast.LENGTH_SHORT).show()
                }
            }
            else -> {
                // No overlay permission yet: Settings explains it and has the button to grant it.
                startActivity(SettingsActivity.intent(this, SettingsPage.BUBBLE))
                Toast.makeText(this, "Cần cấp quyền hiển thị trên ứng dụng khác", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}

/** QS tile showing and toggling the floating button state. */
class BubbleTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        refresh()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        if (Bubble.isRunning) {
            // Stopping needs no foreground context.
            Bubble.stop(this)
            refresh(running = false)
            return
        }
        // First try starting it right here, so the panel stays open. Bubble.start returns false if
        // the overlay permission is missing or the system refuses a foreground-service start from
        // this context; only then fall back to an invisible activity (which collapses the panel).
        if (Bubble.start(this)) {
            refresh(running = true)
            return
        }
        val intent = Intent(this, BubbleToggleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh(running: Boolean = Bubble.isRunning) {
        qsTile?.let {
            it.state = if (running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            it.updateTile()
        }
    }
}

/**
 * Brings the floating button back after a reboot or an app update, if the user left it on, and keeps
 * a single app icon when the update changed the default one.
 */
class BubbleBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) AppIcon.dropUnpickedDefault(context)
        if (!Bubble.isEnabled(context) || !BubbleSettings.load(context).startOnBoot) return
        Log.i(TAG, "restoring floating button after ${intent.action}")
        Bubble.start(context)
    }
}

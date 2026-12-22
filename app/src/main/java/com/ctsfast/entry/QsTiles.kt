// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import androidx.annotation.DrawableRes
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import com.ctsfast.R
import com.ctsfast.entry.bubble.BubbleTileService
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig

/** The app's Quick Settings tiles, in the order the "Trung tâm điều khiển" page lists them. */
enum class QsTile(
    val service: Class<out TileService>,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
) {
    CTS(CtsTileService::class.java, R.string.tile_label, R.drawable.ic_tile),
    TEXT(TextTileService::class.java, R.string.text_tile_label, R.drawable.ic_halo_translate),
    GEMINI(GeminiTileService::class.java, R.string.gemini_tile_label, R.drawable.ic_halo_sparkle),
    BUBBLE(BubbleTileService::class.java, R.string.bubble_tile_label, R.drawable.ic_bubble_tile),
}

object QsTiles {
    /** Android 13+ can show an "Add tile?" prompt, instead of the user hunting for the tile. */
    val canRequestAdd: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** Not settings but facts about the panel: a settings reset leaves them. */
    const val KEY_ADDED_PREFIX = "tile_added_"

    /**
     * Whether [tile] is in the panel, as far as the system has told us ([AppTileService]): there is no
     * way to ask. A tile added before the app kept track counts once the panel has been opened.
     */
    fun isAdded(context: Context, tile: QsTile): Boolean =
        TriggerConfig.prefs(context).getBoolean(KEY_ADDED_PREFIX + tile.name, false)

    internal fun setAdded(context: Context, tile: QsTile, added: Boolean) {
        if (isAdded(context, tile) != added) {
            TriggerConfig.prefs(context).edit().putBoolean(KEY_ADDED_PREFIX + tile.name, added).apply()
        }
    }

    /**
     * Shows the system's prompt for [tile]. Must be called while our activity is in the foreground.
     * [onResult] gets a short Vietnamese message to show.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun requestAdd(context: Context, tile: QsTile, onResult: (String) -> Unit) {
        val label = context.getString(tile.label)
        val manual = "Máy không hỗ trợ thêm tự động. Hãy mở Trung tâm điều khiển → bút chỉnh sửa → tìm ô \"$label\""
        val sbm = context.getSystemService(StatusBarManager::class.java)
        if (sbm == null) {
            onResult(manual)
            return
        }
        try {
            sbm.requestAddTileService(
                ComponentName(context, tile.service),
                label,
                Icon.createWithResource(context, tile.icon),
                context.mainExecutor,
            ) { result ->
                Log.i(TAG, "requestAddTileService ${tile.name} result=$result")
                onResult(
                    when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> {
                            setAdded(context, tile, true)
                            "Đã thêm ô \"$label\" vào Trung tâm điều khiển"
                        }
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> {
                            setAdded(context, tile, true)
                            "Ô \"$label\" đã có trong Trung tâm điều khiển"
                        }
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "Chưa thêm ô"
                        // Error codes (>= 1000): e.g. the ROM's status bar does not support the prompt.
                        else -> manual
                    }
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "requestAddTileService failed", e)
            onResult(manual)
        }
    }
}

/** A tile of this app: remembers whether it is in the panel, and opens activities from it. */
abstract class AppTileService(private val tile: QsTile) : TileService() {
    override fun onTileAdded() {
        super.onTileAdded()
        QsTiles.setAdded(this, tile, true)
    }

    override fun onTileRemoved() {
        super.onTileRemoved()
        QsTiles.setAdded(this, tile, false)
    }

    override fun onStartListening() {
        super.onStartListening()
        QsTiles.setAdded(this, tile, true)
    }

    /** A tile that only opens something is never "on". */
    protected fun showIdle() {
        qsTile?.let {
            it.state = Tile.STATE_INACTIVE
            it.updateTile()
        }
    }

    /** Starts [intent] and closes the panel; only constant extras (the PendingIntent is reused). */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    protected fun open(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    /** [open], after the lock screen if it is showing. */
    protected fun openUnlocked(intent: Intent) {
        if (isLocked) unlockAndRun { open(intent) } else open(intent)
    }
}

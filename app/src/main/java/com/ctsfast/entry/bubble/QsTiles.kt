// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import com.ctsfast.R
import com.ctsfast.trigger.TAG

/** Asking the system to add our Quick Settings tile directly (Android 13+), instead of the user hunting for it. */
object QsTiles {
    val canRequestAdd: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /**
     * Shows the system "Add tile?" prompt for the floating-button toggle tile. Must be called while
     * our activity is in the foreground. [onResult] gets a short Vietnamese message to show.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun requestAddBubbleTile(context: Context, onResult: (String) -> Unit) {
        val sbm = context.getSystemService(StatusBarManager::class.java)
        if (sbm == null) {
            onResult(MANUAL_HINT)
            return
        }
        try {
            sbm.requestAddTileService(
                ComponentName(context, BubbleTileService::class.java),
                context.getString(R.string.bubble_tile_label),
                Icon.createWithResource(context, R.drawable.ic_bubble_tile),
                context.mainExecutor,
            ) { result ->
                Log.i(TAG, "requestAddTileService result=$result")
                onResult(
                    when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Đã thêm ô \"Nút nổi CTS\" vào Trung tâm điều khiển"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Ô \"Nút nổi CTS\" đã có trong Trung tâm điều khiển"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "Chưa thêm ô"
                        // Error codes (>= 1000): e.g. the ROM's status bar does not support the prompt.
                        else -> MANUAL_HINT
                    }
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "requestAddTileService failed", e)
            onResult(MANUAL_HINT)
        }
    }

    /** The same for the "Dịch màn hình" tile. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun requestAddTranslateTile(context: Context, onResult: (String) -> Unit) {
        val sbm = context.getSystemService(StatusBarManager::class.java) ?: return onResult(TRANSLATE_MANUAL_HINT)
        try {
            sbm.requestAddTileService(
                ComponentName(context, com.ctsfast.translate.TranslateTileService::class.java),
                context.getString(R.string.translate_tile_label),
                Icon.createWithResource(context, R.drawable.ic_translate_tile),
                context.mainExecutor,
            ) { result ->
                onResult(
                    when (result) {
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "Đã thêm ô \"Dịch màn hình\" vào Trung tâm điều khiển"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "Ô \"Dịch màn hình\" đã có trong Trung tâm điều khiển"
                        StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "Chưa thêm ô"
                        else -> TRANSLATE_MANUAL_HINT
                    }
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "requestAddTileService (translate) failed", e)
            onResult(TRANSLATE_MANUAL_HINT)
        }
    }

    private const val TRANSLATE_MANUAL_HINT =
        "Máy không hỗ trợ thêm tự động. Hãy mở Trung tâm điều khiển → bút chỉnh sửa → tìm ô \"Dịch màn hình\""

    private const val MANUAL_HINT =
        "Máy không hỗ trợ thêm tự động. Hãy mở Trung tâm điều khiển → bút chỉnh sửa → tìm ô \"Nút nổi CTS\""
}

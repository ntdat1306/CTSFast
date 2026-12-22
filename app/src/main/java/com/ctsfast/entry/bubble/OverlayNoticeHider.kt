// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig

/**
 * "Ẩn thông báo hiển thị trên ứng dụng khác": Android itself posts "CTS Fast is displaying over other
 * apps" while the floating button is on. It cannot be dismissed, and its channel cannot be turned off,
 * but a notification listener may snooze it. Needs Notification access, granted by the user.
 *
 * It touches that one notification and reads no other: the manifest also turns off the kinds messages
 * and alerts come under (Android 12+). Bound only while the option and the button are both on.
 */
class OverlayNoticeHider : NotificationListenerService() {
    override fun onListenerConnected() {
        connected = this
        if (!wanted(this)) {
            release()
            return
        }
        runCatching { activeNotifications }.getOrNull()?.forEach(::hide)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = hide(sbn)

    override fun onListenerDisconnected() {
        if (connected === this) connected = null
    }

    override fun onDestroy() {
        if (connected === this) connected = null
        super.onDestroy()
    }

    private fun hide(sbn: StatusBarNotification) {
        if (!isOverlayNotice(sbn.packageName, sbn.tag, packageName) || !wanted(this)) return
        runCatching { snoozeNotification(sbn.key, SNOOZE_MS) }
            .onFailure { Log.w(TAG, "cannot snooze the overlay notice", it) }
    }

    private fun release() {
        connected = null
        runCatching { requestUnbind() }
    }

    companion object {
        /** The system's tag for the notice (AlertWindowNotification in the window manager), then the package. */
        private const val NOTICE_TAG = "com.android.server.wm.AlertWindowNotification - "

        /**
         * A day; then the system posts the notice again and [onNotificationPosted] snoozes it anew. Not
         * longer: a listener cannot end a snooze, and it outlasts the button, so this is also how long
         * the notice may stay away after the option is turned off.
         */
        private const val SNOOZE_MS = 24L * 60 * 60 * 1000

        private var connected: OverlayNoticeHider? = null

        fun isOverlayNotice(postedBy: String?, tag: String?, ownPackage: String): Boolean =
            postedBy == "android" && tag == NOTICE_TAG + ownPackage

        fun component(context: Context) = ComponentName(context, OverlayNoticeHider::class.java)

        fun accessGranted(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

        private fun wanted(context: Context): Boolean =
            Bubble.isEnabled(context) && TriggerConfig.prefs(context)
                .getBoolean(BubbleSettings.KEY_HIDE_OVERLAY_NOTICE, BubbleSettings.DEFAULT_HIDE_OVERLAY_NOTICE)

        /** Binds or lets go of the listener, as the option and the button now are. */
        fun sync(context: Context) {
            val listener = connected
            when {
                !wanted(context) -> listener?.release()
                listener != null -> listener.onListenerConnected()
                accessGranted(context) -> runCatching { requestRebind(component(context)) }
            }
        }
    }
}

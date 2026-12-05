// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage

/** Starting a screen translation from anywhere: checks what it needs, or says what is missing. */
object ScreenTranslate {
    /** The user has switched the translation's accessibility service on. */
    fun serviceEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = ComponentName(context, TranslateService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    /** The screen comes from the screen capture permission rather than the accessibility service. */
    fun usesScreenCapture(context: Context): Boolean =
        TranslateSettings.capture(context) == TranslateSettings.CAPTURE_SCREEN

    /**
     * What still stops a translation, or null when it can run. With the screen capture, the
     * permission itself is asked at the first translation of a session, so it is not a problem here;
     * the overlay needs "display over other apps".
     */
    fun problem(context: Context): String? = when {
        usesScreenCapture(context) && !Settings.canDrawOverlays(context) -> "Cần quyền \"Hiển thị trên ứng dụng khác\""
        !usesScreenCapture(context) && TranslateService.instance == null -> "Cần bật dịch vụ trợ năng \"CTS Fast · Dịch màn hình\""
        !TranslateSettings.configured(TranslateSettings.load(context).provider) -> "Chưa cấu hình API cho dịch AI"
        else -> null
    }

    /**
     * Translates the screen now ([fromShade]: after pulling the notification shade up). If something
     * is missing, a toast says what and Settings opens on the "Dịch AI" page.
     */
    fun start(context: Context, fromShade: Boolean = false) {
        val problem = problem(context)
        if (problem == null && usesScreenCapture(context)) {
            startCapture(context)
            return
        }
        val service = TranslateService.instance
        if (problem != null || service == null) {
            Toast.makeText(context, "${problem ?: "Chưa sẵn sàng"}. Xem Cài đặt → Dịch AI.", Toast.LENGTH_LONG).show()
            runCatching { context.startActivity(SettingsActivity.intent(context, SettingsPage.TRANSLATE)) }
            return
        }
        if (fromShade) service.runFromShade() else service.run()
    }

    /** Translates with the running capture session, or asks for one first (it then translates). */
    private fun startCapture(context: Context) {
        val session = ScreenCaptureService.instance
        if (session != null) {
            session.run()
            return
        }
        val ask = Intent(context, ProjectionConsentActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        runCatching { context.startActivity(ask) }.onFailure {
            Toast.makeText(context, "Không mở được hộp thoại xin quyền chụp màn hình", Toast.LENGTH_LONG).show()
        }
    }
}

/**
 * Invisible stop for the Quick Settings tile on Android 11 and older, where the service cannot pull
 * the shade up itself: starting an activity collapses it. Translates once it is out of the way.
 */
class TranslateActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = applicationContext
        finish()
        Handler(Looper.getMainLooper()).postDelayed({ ScreenTranslate.start(app) }, SHADE_CLOSE_MS)
    }

    private companion object {
        const val SHADE_CLOSE_MS = 450L
    }
}

/** "Dịch màn hình" in Quick Settings: one tap translates what is under the shade. */
class TranslateTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        // An action, not a switch: always shown off, ready to tap.
        qsTile?.let {
            it.state = Tile.STATE_INACTIVE
            it.updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val service = TranslateService.instance
        // Android 12+: the service pulls the shade up and translates, nothing else opens.
        if (service != null && !ScreenTranslate.usesScreenCapture(this) && ScreenTranslate.problem(this) == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            service.runFromShade()
            return
        }
        // Otherwise through an activity, which collapses the shade (and shows what is missing, if anything).
        val intent = Intent(this, TranslateActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

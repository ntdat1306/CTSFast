// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.translate

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.ctsfast.R
import com.ctsfast.trigger.TAG

/**
 * Where the screen translation gets the screen: it holds a screen capture session
 * (MediaProjection) the user allowed once ([ProjectionConsentActivity]), kept until they stop it
 * (from its notification, from the system's screen sharing chip) or turn the floating button off.
 *
 * Between translations the capture is paused (its virtual display has no surface, so nothing is
 * composed for it and it costs nothing); a translation gives it a surface for one frame. Only the
 * screenshot is there, so the text is always recognised in it. The overlay is an app overlay (the
 * floating button's permission), focusable so Back closes it.
 *
 * A foreground service of the media projection type, as Android requires for a capture session.
 */
class ScreenCaptureService : Service(), CaptureSource {
    private val main = Handler(Looper.getMainLooper())
    private val translator = ScreenTranslator(this)
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var width = 0
    private var height = 0
    /** The screenshot being waited for: its callback and the timeout that gives up. */
    private var pending: ((Bitmap?) -> Unit)? = null
    private val giveUp = Runnable { finishShot(null) }
    /** A screenshot given back ([giveBack]), filled again by the next one instead of a new 10 MB bitmap a second. */
    private var spare: Bitmap? = null
    /**
     * A 1 px, all but transparent window, changed while a frame is awaited: Android composes the
     * screen for the capture only when something on it changes, and a still screen gives none.
     */
    private var kick: View? = null
    private var kicks = 0
    private val nudge = object : Runnable {
        override fun run() {
            if (pending == null) return
            val v = kick ?: View(this@ScreenCaptureService).also { addKick(it) }
            kicks++
            v.setBackgroundColor(if (kicks % 2 == 0) 0x01000000 else 0x02000000)
            if (kicks < MAX_KICKS) main.postDelayed(this, KICK_EVERY_MS)
        }
    }

    override val windowContext: Context get() = this
    override val overlayType: Int get() = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startInForeground()
        if (projection == null && !begin(intent)) {
            stopSelf()
            return START_NOT_STICKY
        }
        instance = this
        // Allowed just now from a translation request: translate once the consent dialog is gone.
        if (intent?.getBooleanExtra(EXTRA_TRANSLATE, false) == true) main.postDelayed({ translator.run() }, CONSENT_GONE_MS)
        return START_NOT_STICKY
    }

    /** Starts the session from the consent's result in [intent]; false if there is none or it is refused. */
    private fun begin(intent: Intent?): Boolean {
        val code = intent?.getIntExtra(EXTRA_CODE, Activity.RESULT_CANCELED) ?: return false
        val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DATA)
        } ?: return false
        val manager = getSystemService(MediaProjectionManager::class.java)
        val p = runCatching { manager.getMediaProjection(code, data) }.getOrNull() ?: return false
        // Stopped from the system (its screen sharing chip, another app taking over): the session ends.
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)
        projection = p
        val screen = ScreenTranslator.screenBounds(this)
        width = screen.width()
        height = screen.height()
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
        // Created once (Android 14+ allows one per session), with no surface: paused.
        display = p.createVirtualDisplay(
            "CTSFastTranslate", width, height, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, main,
        )
        Log.i(TAG, "translate: screen capture session started ${width}x$height")
        return true
    }

    override fun onDestroy() {
        instance = null
        main.removeCallbacks(giveUp)
        removeKick()
        pending?.invoke(null)
        pending = null
        translator.release()
        spare?.recycle()
        spare = null
        runCatching { display?.release() }
        runCatching { reader?.close() }
        runCatching { projection?.stop() }
        display = null
        reader = null
        projection = null
        Log.i(TAG, "translate: screen capture session ended")
        super.onDestroy()
    }

    fun run() = translator.run()

    /** One frame of the screen: the paused display gets a surface until a frame arrives. */
    override fun screenshot(onDone: (Bitmap?) -> Unit) {
        val d = display
        if (d == null) {
            onDone(null)
            return
        }
        // Turned since the session began: the capture follows the screen's new shape.
        val screen = ScreenTranslator.screenBounds(this)
        if (screen.width() != width || screen.height() != height) {
            width = screen.width()
            height = screen.height()
            runCatching { reader?.close() }
            reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            d.resize(width, height, resources.displayMetrics.densityDpi)
        }
        val r = reader ?: return onDone(null)
        // Frames left from the last shot fill the reader's queue: no new one would come, and an old
        // one is not this screen.
        drain(r)
        pending = onDone
        r.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            val shot = runCatching {
                val plane = image.planes[0]
                val pixelStride = plane.pixelStride
                val padding = plane.rowStride - pixelStride * image.width
                val paddedWidth = image.width + padding / pixelStride
                val kept = spare
                spare = null
                val padded = if (kept != null && !kept.isRecycled && kept.width == paddedWidth && kept.height == image.height) {
                    kept
                } else {
                    kept?.recycle()
                    Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
                }
                padded.copyPixelsFromBuffer(plane.buffer)
                if (padding == 0) padded else Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { spare = padded }
            }.getOrNull()
            image.close()
            finishShot(shot)
        }, main)
        d.surface = r.surface
        kicks = 0
        main.post(nudge)
        main.postDelayed(giveUp, SHOT_TIMEOUT_MS)
    }

    override fun giveBack(bitmap: Bitmap) {
        if (spare == null && !bitmap.isRecycled && bitmap.isMutable && instance === this) spare = bitmap else bitmap.recycle()
    }

    private fun drain(r: ImageReader) {
        while (true) {
            val stale = runCatching { r.acquireNextImage() }.getOrNull() ?: return
            stale.close()
        }
    }

    private fun addKick(v: View) {
        val params = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "CTSFastCaptureKick"
        }
        if (runCatching { getSystemService(WindowManager::class.java).addView(v, params) }.isSuccess) kick = v
    }

    private fun removeKick() {
        main.removeCallbacks(nudge)
        kick?.let { v -> runCatching { getSystemService(WindowManager::class.java).removeView(v) } }
        kick = null
    }

    /** Ends a screenshot: pauses the display again and hands over the frame (null if none came). */
    private fun finishShot(shot: Bitmap?) {
        main.removeCallbacks(giveUp)
        removeKick()
        reader?.setOnImageAvailableListener(null, null)
        display?.surface = null
        reader?.let(::drain)
        val done = pending ?: return
        pending = null
        if (shot == null) Log.w(TAG, "translate: no frame from the screen capture")
        done(shot)
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Dịch màn hình", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Phiên chụp màn hình để dịch bằng AI"
                setShowBadge(false)
            },
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, ScreenCaptureService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_translate_tile)
            .setContentTitle("Dịch màn hình đang sẵn sàng")
            .setContentText("Giữ quyền chụp màn hình để dịch, chỉ chụp khi bạn yêu cầu")
            .setOngoing(true)
            // Nothing private in it: shown in full, also while the screen is shared (Android hides private ones then).
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(Notification.Action.Builder(null, "Dừng", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "translate_capture"
        private const val NOTIFICATION_ID = 2
        private const val ACTION_STOP = "com.ctsfast.action.STOP_CAPTURE"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_TRANSLATE = "translate"
        /** Time for the consent dialog to slide away before the first screenshot. */
        private const val CONSENT_GONE_MS = 700L
        private const val SHOT_TIMEOUT_MS = 1500L
        private const val KICK_EVERY_MS = 120L
        private const val MAX_KICKS = 10

        /** The running session, while there is one. */
        @Volatile
        var instance: ScreenCaptureService? = null
            private set

        /** Ends the session, if any (the floating button was turned off). */
        fun stop(context: Context) {
            if (instance != null) context.stopService(Intent(context, ScreenCaptureService::class.java))
        }
    }
}

/**
 * Asks for the screen capture (Android's own dialog), then starts [ScreenCaptureService] with the
 * answer, which translates right away. Invisible: only the dialog shows.
 */
class ProjectionConsentActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val manager = getSystemService(MediaProjectionManager::class.java)
        // The whole screen, not one app: what is on screen is what gets translated.
        val ask = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        runCatching { startActivityForResult(ask, REQUEST) }.onFailure { finish() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST && resultCode == RESULT_OK && data != null) {
            val start = Intent(this, ScreenCaptureService::class.java)
                .putExtra(ScreenCaptureService.EXTRA_CODE, resultCode)
                .putExtra(ScreenCaptureService.EXTRA_DATA, data)
                .putExtra(ScreenCaptureService.EXTRA_TRANSLATE, true)
            startForegroundService(start)
        } else {
            Toast.makeText(this, "Chưa cho phép chụp màn hình nên chưa dịch được", Toast.LENGTH_SHORT).show()
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private companion object {
        const val REQUEST = 1
    }
}

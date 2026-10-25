// SPDX-License-Identifier: GPL-3.0-or-later
package com.ctsfast.entry.bubble

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.SurfaceControl
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import com.ctsfast.R
import com.ctsfast.diagnostics.ProcessClock
import com.ctsfast.diagnostics.SystemChecks
import com.ctsfast.entry.TriggerRunner
import com.ctsfast.settings.SettingsActivity
import com.ctsfast.settings.SettingsPage
import com.ctsfast.trigger.CtsTrigger
import com.ctsfast.trigger.TAG
import com.ctsfast.trigger.TriggerConfig
import com.ctsfast.trigger.TriggerSource
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Accessibility-free resident trigger: a foreground service that owns a small overlay button on
 * the screen edge. A tap fires CTS straight from this (already warm) process, no activity start.
 *
 * Idle cost: no timers, no polling, no wakelocks; it only keeps the process alive. Stopping the
 * service (Settings switch, notification action, QS tile, launcher shortcut) removes everything.
 */
class FloatingButtonService : Service() {

    private lateinit var wm: WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var view: BubbleView? = null
    /** The X at the bottom of the screen that turns the button off when it is dropped onto it. */
    private var target: DismissTarget? = null
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var settings: BubbleSettings
    private var hidden = false

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in BubbleSettings.LIVE_KEYS) {
            settings = BubbleSettings.load(this)
            applyLayout()
        }
    }

    private val restore = Runnable {
        view?.contentHidden = false
        setHidden(false)
    }

    private val ctsWatcher by lazy { CtsCloseWatcher(this, handler) { restore.run() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        wm = getSystemService(WindowManager::class.java)
        settings = BubbleSettings.load(this)
        ProcessClock.markWarm()
        CtsTrigger.prepareAsync()
        TriggerConfig.prefs(this).registerOnSharedPreferenceChangeListener(prefsListener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            turnOff()
            return START_NOT_STICKY
        }
        startForegroundWithNotification()
        inForeground = true
        if (!Bubble.isEnabled(this)) {
            // Turned off while still starting (see Bubble.stop): stopping is safe now that
            // startForeground() is done. A later start, if any, keeps it running.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (!Bubble.canDrawOverlays(this)) {
            Log.w(TAG, "overlay permission missing, stopping floating button")
            stopSelf()
            return START_NOT_STICKY
        }
        if (view == null) addButton()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        inForeground = false
        handler.removeCallbacksAndMessages(null)
        TriggerConfig.prefs(this).unregisterOnSharedPreferenceChangeListener(prefsListener)
        view?.let {
            it.animate().cancel()
            runCatching { wm.removeView(it) }
        }
        view = null
        target?.detach()
        target = null
        super.onDestroy()
    }

    /** Same as the notification's "Tắt": remembers the user's wish (no restart on boot) and stops. */
    private fun turnOff() {
        TriggerConfig.prefs(this).edit().putBoolean(BubbleSettings.KEY_ENABLED, false).apply()
        stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyLayout()
    }

    // ---- Notification ---------------------------------------------------------------------------

    private fun startForegroundWithNotification() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Nút nổi CTS", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Thông báo bắt buộc để nút nổi được giữ chạy nền"
                setShowBadge(false)
            }
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, FloatingButtonService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val settingsIntent = PendingIntent.getActivity(
            this, 2, SettingsActivity.intent(this, SettingsPage.BUBBLE), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle("Nút nổi CTS đang bật")
            .setContentText("Chạm để mở cài đặt. Tắt khi không dùng để đỡ tốn pin.")
            .setContentIntent(settingsIntent)
            .addAction(
                Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_tile), "Tắt", stopIntent).build()
            )
            .setOngoing(true)
            .setShowWhen(false)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    // ---- Overlay window -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun addButton() {
        settings = BubbleSettings.load(this)
        params = WindowManager.LayoutParams(
            0, 0,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            title = "CTSFastButton"
        }
        val v = BubbleView(this)
        v.setOnTouchListener(TouchHandler())
        view = v
        updateGeometry()
        // Added first so the button's window stacks above it.
        target = DismissTarget(this, wm).also { it.attach() }
        try {
            wm.addView(v, params)
        } catch (e: Exception) {
            Log.e(TAG, "addView failed", e)
            view = null
            stopSelf()
            return
        }
        Log.i(TAG, "floating button shown")
    }

    private fun screenSize(): Point = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        wm.currentWindowMetrics.bounds.let { Point(it.width(), it.height()) }
    } else {
        resources.displayMetrics.let { Point(it.widthPixels, it.heightPixels) }
    }

    /** Recomputes size/position from [settings] into [params] and the view (does not touch WM). */
    private fun updateGeometry() {
        val v = view ?: return
        val d = resources.displayMetrics.density
        val scale = settings.sizePct / 100f
        val screen = screenSize()
        val left = settings.side == BubbleSettings.SIDE_LEFT
        if (settings.style == BubbleSettings.STYLE_CIRCLE) {
            val diameter = BubbleSettings.CIRCLE_DIAMETER_DP * d * scale
            val padding = BubbleSettings.CIRCLE_PADDING_DP * d * scale
            val box = (diameter + 2 * padding).roundToInt()
            params.width = box
            params.height = box
            v.diameter = diameter
            v.cornerRadius = diameter / 2f * settings.cornerPct / 100f
            // Docked against the edge: the shadow padding plus edgeHidePct% of the bubble lie past the
            // screen edge (FLAG_LAYOUT_NO_LIMITS allows it). Mirrored exactly for left and right.
            val shift = (padding + diameter * settings.edgeHidePct / 100f).roundToInt()
            params.x = if (left) -shift else screen.x - box + shift
        } else {
            params.width = (BubbleSettings.EDGE_WINDOW_WIDTH_DP * d * scale).roundToInt()
            params.height = (BubbleSettings.EDGE_WINDOW_HEIGHT_DP * d * scale).roundToInt()
            v.pillWidth = BubbleSettings.PILL_WIDTH_DP * d * scale
            v.pillHeight = BubbleSettings.PILL_HEIGHT_DP * d * scale
            v.invalidate()
            params.x = if (left) 0 else screen.x - params.width
        }
        params.y = (settings.yFraction * (screen.y - params.height)).roundToInt()
        params.alpha = if (hidden) 0f else 1f
        v.style = settings.style
        // Re-resolved on every layout, so "system colour" follows theme changes (onConfigurationChanged).
        v.setColor(BubbleSettings.resolveColor(this, settings.color))
        v.side = settings.side
        v.alpha = settings.idleOpacityPct / 100f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Keep the system back gesture from stealing drags that start on the button.
            v.systemGestureExclusionRects = listOf(Rect(0, 0, params.width, params.height))
        }
    }

    private fun applyLayout() {
        val v = view ?: return
        updateGeometry()
        runCatching { wm.updateViewLayout(v, params) }
    }

    /**
     * Hidden = window alpha 0 and not touchable, so CTS neither captures it nor has touches on that
     * spot swallowed (alpha must also be low for Android 12+ untrusted-touch rules).
     */
    private fun setHidden(hide: Boolean) {
        val v = view ?: return
        hidden = hide
        params.alpha = if (hide) 0f else 1f
        params.flags = if (hide) {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }
        runCatching { wm.updateViewLayout(v, params) }
    }

    // ---- Trigger --------------------------------------------------------------------------------

    private fun onTap() {
        val t0 = SystemClock.uptimeMillis()
        handler.removeCallbacks(restore)
        ctsWatcher.cancel()
        if (!settings.hideFromCapture) {
            fire(t0)
            return
        }
        val v = view ?: return fire(t0)
        var fired = false
        val go = object : Runnable {
            override fun run() {
                if (fired) return
                fired = true
                handler.removeCallbacks(this)
                fire(t0)
            }
        }
        // Window alpha 0 + not touchable: lets touches reach CTS beneath (untrusted-touch rules).
        // It is applied by WindowManager on its own schedule, so it alone does NOT guarantee the
        // button is gone from the next screenshot (verified: CTS still captured it).
        setHidden(true)
        // Deterministic part: draw an empty frame and only fire once SurfaceFlinger reports that
        // frame as committed, i.e. the button is no longer part of what the screen capture sees.
        v.contentHidden = true
        val surface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) v.rootSurfaceControl else null
        if (surface != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val t = SurfaceControl.Transaction()
            t.addTransactionCommittedListener(mainExecutor) { go.run() }
            surface.applyTransactionOnDraw(t)
            // Safety net if no frame gets drawn for some reason.
            handler.postDelayed(go, HIDE_TIMEOUT_MS)
        } else {
            // Android 12 and older: no commit callback, wait a few vsyncs instead.
            val choreographer = Choreographer.getInstance()
            choreographer.postFrameCallback {
                choreographer.postFrameCallback { choreographer.postFrameCallback { go.run() } }
            }
        }
    }

    private fun fire(t0: Long) {
        val config = TriggerConfig.load(this)
        val shot = TriggerRunner.fire(TriggerSource.BUBBLE, config, 0, t0)
        if (settings.hideFromCapture) scheduleRestore(shot.outcome.success)
        TriggerRunner.report(this, shot, config)
    }

    private fun scheduleRestore(triggered: Boolean) {
        when {
            // Nothing will open, so there is nothing to keep the button out of.
            !triggered -> restore.run()
            settings.restoreOnCtsClose && SystemChecks.usageAccessGranted(this) -> ctsWatcher.start()
            else -> handler.postDelayed(restore, settings.restoreMs.toLong())
        }
    }

    private fun openSettings() {
        runCatching {
            startActivity(SettingsActivity.intent(this, SettingsPage.BUBBLE))
        }.onFailure { Log.e(TAG, "cannot open settings from button", it) }
    }

    /**
     * Tap = trigger, long-press = settings, drag = move (snaps to the nearest edge on release).
     * While dragging, an X appears at the bottom (Messenger-style): the button snaps onto it when
     * pulled close, and letting go there turns the floating button off.
     */
    private inner class TouchHandler : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@FloatingButtonService).scaledTouchSlop
        private val density = resources.displayMetrics.density
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        /** Where the finger puts the button; the magnet pulls the actual position towards the target. */
        private var fingerX = 0
        private var fingerY = 0
        /** Window size before the drag ([fingerX]/[fingerY] are its top-left); the drag may enlarge the window around its centre. */
        private var baseW = 0
        private var baseH = 0
        /** Button scale once held on the target, so it fits inside the circle whatever its size setting. */
        private var magnetScale = 1f
        private var dragging = false
        private var longPressed = false
        private var magnetized = false
        /** 0 = button follows the finger, 1 = button sits on the target. Animated between the two. */
        private var magnetProgress = 0f
        private var magnetAnim: ValueAnimator? = null
        /** Dropped or flung onto the target: the button is going away, ignore further touches. */
        private var dismissing = false
        /** Finger velocity in screen coordinates, for flinging the button onto the target. */
        private var velocity: VelocityTracker? = null
        private val longPress = Runnable {
            longPressed = true
            view?.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            openSettings()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            if (dismissing) return true
            trackVelocity(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressed = false
                    v.alpha = 1f
                    handler.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop) && !longPressed) beginDrag()
                    if (dragging) {
                        val screen = screenSize()
                        fingerX = (startX + dx).roundToInt().coerceIn(0, screen.x - baseW)
                        fingerY = (startY + dy).roundToInt().coerceIn(0, screen.y - baseH)
                        updateMagnet()
                        placeButton()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(longPress)
                    when {
                        dragging && magnetized -> {
                            dismiss(v)
                            return true
                        }
                        dragging && isFlungAtTarget() -> {
                            flingToTarget(v)
                            return true
                        }
                        dragging -> {
                            endDrag()
                            snapAndSave()
                        }
                        !longPressed -> {
                            onTap()
                            v.performClick()
                        }
                    }
                    v.alpha = settings.idleOpacityPct / 100f
                }
                MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPress)
                    // Never turns the button off: only a deliberate release on the X does.
                    if (dragging) {
                        endDrag()
                        snapAndSave()
                    } else {
                        applyLayout()
                    }
                }
            }
            return true
        }

        private fun beginDrag() {
            dragging = true
            handler.removeCallbacks(longPress)
            baseW = params.width
            baseH = params.height
            val t = target?.takeIf { it.attached }
            t?.show(screenSize())
            val content = view?.contentHeight ?: 0f
            magnetScale = if (t != null && content > 0f) DismissTarget.HELD_BUTTON_FILL * t.activeDiameter / content else 1f
            // A small button grows on the target: give it room so its own window doesn't clip it.
            val grow = magnetScale.coerceAtLeast(1f)
            params.width = ceil(baseW * grow).toInt()
            params.height = ceil(baseH * grow).toInt()
            // Edge style: keep the pill under the finger (and centred in a possibly bigger window).
            view?.centered = true
        }

        /** Snaps onto / off the target as the button comes within / leaves its radius. */
        private fun updateMagnet() {
            val t = target?.takeIf { it.attached } ?: return
            val dist = hypot(fingerX + baseW / 2f - t.centerX, fingerY + baseH / 2f - t.centerY)
            val radiusDp = if (magnetized) DismissTarget.EXIT_RADIUS_DP else DismissTarget.ENTER_RADIUS_DP
            val wanted = dist < radiusDp * density
            if (wanted == magnetized) return
            magnetized = wanted
            if (wanted) view?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            animateMagnet(if (wanted) 1f else 0f, MAGNET_MS)
        }

        private fun animateMagnet(to: Float, durationMs: Long, onEnd: (() -> Unit)? = null) {
            magnetAnim?.cancel()
            magnetAnim = ValueAnimator.ofFloat(magnetProgress, to).apply {
                duration = durationMs
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    magnetProgress = it.animatedValue as Float
                    target?.magnet = magnetProgress
                    placeButton()
                }
                if (onEnd != null) {
                    addListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) = onEnd()
                    })
                }
                start()
            }
        }

        /** Velocity needs a fixed frame of reference, but the view moves with the finger: use raw coordinates. */
        private fun trackVelocity(e: MotionEvent) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                velocity?.recycle()
                velocity = VelocityTracker.obtain()
            }
            val tracker = velocity ?: return
            val raw = MotionEvent.obtain(e)
            raw.setLocation(e.rawX, e.rawY)
            tracker.addMovement(raw)
            raw.recycle()
            if (e.actionMasked == MotionEvent.ACTION_CANCEL) {
                tracker.recycle()
                velocity = null
            }
        }

        /**
         * Released while moving fast towards the target (Android bubbles' "fling to dismiss"): fast
         * enough downwards, still above the target, and the straight-line path crosses the target's
         * height close to it horizontally. A fast throw anywhere else still just snaps to an edge.
         */
        private fun isFlungAtTarget(): Boolean {
            val tracker = velocity ?: return false
            tracker.computeCurrentVelocity(1000)
            val vx = tracker.xVelocity
            val vy = tracker.yVelocity
            tracker.recycle()
            velocity = null
            val t = target?.takeIf { it.attached } ?: return false
            if (vy < DismissTarget.FLING_MIN_VELOCITY_DP * density) return false
            val cx = fingerX + baseW / 2f
            val cy = fingerY + baseH / 2f
            if (cy >= t.centerY) return false
            val xAtTarget = cx + vx * (t.centerY - cy) / vy
            return abs(xAtTarget - t.centerX) < DismissTarget.FLING_HALF_WIDTH_DP * density
        }

        /** Flung at the target: let the button fly into it, then turn off as if dropped there. */
        private fun flingToTarget(v: View) {
            dismissing = true
            magnetized = true
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            animateMagnet(1f, FLING_MS) { dismiss(v) }
        }

        /**
         * Centres the window on the finger position, pulled towards the target by [magnetProgress],
         * and scales / fades the button towards its held-on-target look by the same amount.
         */
        private fun placeButton() {
            val v = view ?: return
            val p = magnetProgress
            var cx = fingerX + baseW / 2f
            var cy = fingerY + baseH / 2f
            val t = target
            if (t != null && p > 0f) {
                cx += (t.centerX - cx) * p
                cy += (t.centerY - cy) * p
            }
            params.x = (cx - params.width / 2f).roundToInt()
            params.y = (cy - params.height / 2f).roundToInt()
            val scale = 1f + (magnetScale - 1f) * p
            v.scaleX = scale
            v.scaleY = scale
            v.alpha = 1f - (1f - DismissTarget.HELD_BUTTON_ALPHA) * p
            runCatching { wm.updateViewLayout(v, params) }
        }

        /** Drag over without turning off: drop the magnet and the target, leave the button at the finger. */
        private fun endDrag() {
            magnetAnim?.cancel()
            magnetAnim = null
            magnetized = false
            magnetProgress = 0f
            view?.let {
                it.centered = false
                it.scaleX = 1f
                it.scaleY = 1f
            }
            target?.magnet = 0f
            target?.hide()
            params.width = baseW
            params.height = baseH
            params.x = fingerX
            params.y = fingerY
        }

        /**
         * Released on the X: shrink the button into it, then turn the floating button off. The saved
         * side/height are left untouched, so it comes back where it was when turned on again.
         */
        private fun dismiss(v: View) {
            dismissing = true
            magnetAnim?.cancel()
            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            target?.hide()
            v.animate()
                .scaleX(0f).scaleY(0f).alpha(0f)
                .setDuration(DISMISS_MS)
                .withEndAction {
                    Toast.makeText(this@FloatingButtonService, "Đã tắt nút nổi", Toast.LENGTH_SHORT).show()
                    turnOff()
                }
                .start()
        }

        private fun snapAndSave() {
            val screen = screenSize()
            val side = if (params.x + params.width / 2 < screen.x / 2) BubbleSettings.SIDE_LEFT else BubbleSettings.SIDE_RIGHT
            val yFraction = params.y.toFloat() / (screen.y - params.height).coerceAtLeast(1)
            // Snap right away: if side and height are unchanged (a purely horizontal drag), the prefs
            // write below is a no-op and the change listener would never fire to re-lay out.
            settings = settings.copy(side = side, yFraction = yFraction)
            applyLayout()
            TriggerConfig.prefs(this@FloatingButtonService).edit()
                .putInt(BubbleSettings.KEY_SIDE, side)
                .putFloat(BubbleSettings.KEY_Y, yFraction)
                .apply()
        }
    }

    companion object {
        const val ACTION_STOP = "com.ctsfast.action.STOP_BUBBLE"
        private const val CHANNEL_ID = "bubble"
        private const val NOTIFICATION_ID = 1
        private const val HIDE_TIMEOUT_MS = 200L
        private const val MAGNET_MS = 140L
        private const val FLING_MS = 200L
        private const val DISMISS_MS = 160L

        @Volatile
        var running = false
            private set

        /** startForeground() has been called: from here on stopService() cannot crash the app. */
        @Volatile
        var inForeground = false
            private set
    }
}
